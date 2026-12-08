package com.seir.service;

import com.seir.integration.GitWorkspaceService;
import com.seir.integration.ModuleExecutionResult;
import com.seir.integration.SeirAnalysisClient;
import com.seir.integration.SeirEvidenceClient;
import com.seir.integration.SeirRiskClient;
import com.seir.integration.contract.ContractComponentDto;
import com.seir.integration.contract.ContractDependencyEdgeDto;
import com.seir.integration.contract.ContractEvidenceItemDto;
import com.seir.model.AnalysisJob;
import com.seir.model.AnalysisStageRecord;
import com.seir.model.AnalysisStageStatus;
import com.seir.model.AnalysisStatus;
import com.seir.model.ChangeType;
import com.seir.model.ComponentDependency;
import com.seir.model.ComponentKind;
import com.seir.model.ComponentType;
import com.seir.model.EdgeType;
import com.seir.model.EvidenceSource;
import com.seir.model.Repository;
import com.seir.model.SoftwareComponent;
import com.seir.repository.AnalysisJobRepository;
import com.seir.repository.AnalysisStageRepository;
import com.seir.repository.ComponentDependencyRepository;
import com.seir.repository.EvidenceRecordRepository;
import com.seir.repository.RepositoryEntityRepository;
import com.seir.repository.SoftwareComponentRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class AnalysisExecutionService {

    private final AnalysisJobRepository analysisJobRepository;
    private final AnalysisStageRepository analysisStageRepository;
    private final RepositoryEntityRepository repositoryEntityRepository;
    private final SoftwareComponentRepository componentRepository;
    private final ComponentDependencyRepository dependencyRepository;
    private final EvidenceRecordRepository evidenceRecordRepository;
    private final GitWorkspaceService gitWorkspaceService;
    private final SeirAnalysisClient seirAnalysisClient;
    private final SeirEvidenceClient seirEvidenceClient;
    private final SeirRiskClient seirRiskClient;
    private final ComponentDependencyService componentDependencyService;
    private final EvidenceService evidenceService;
    private final RiskAssessmentService riskAssessmentService;
    private final JsonCodec jsonCodec;

    @Async("seirAnalysisExecutor")
    public void executeAsync(Long analysisJobId) {
        executeSync(analysisJobId);
    }

    @Transactional
    public AnalysisJob executeSync(Long analysisJobId) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new IllegalArgumentException("Analysis job not found with id: " + analysisJobId));
        Repository repository = job.getRepository();

        job.setStatus(AnalysisStatus.RUNNING);
        if (job.getStartedAt() == null) {
            job.setStartedAt(Instant.now());
        }
        job.setErrorMessage(null);
        analysisJobRepository.save(job);

        try {
            GitWorkspaceService.WorkspaceCheckout checkout = gitWorkspaceService.prepareCheckout(
                    repository, job.getBranch(), job.getSnapshotSha()
            );
            job.setBranch(checkout.branch());
            job.setSnapshotSha(checkout.snapshotSha());
            if (job.getAsOf() == null) {
                job.setAsOf(Instant.now());
            }

            repository.setCommitCount(checkout.commitCount());
            repository.setContributorCount(checkout.contributorCount());
            repositoryEntityRepository.save(repository);

            // 1. Static Analysis (seir-analysis)
            updateStage(job, "STATIC", "Static analysis", AnalysisStageStatus.RUNNING, "Running seir-analysis...");
            ModuleExecutionResult<SeirAnalysisClient.StaticAnalysisBundle> staticResult =
                    seirAnalysisClient.runAnalysis(checkout.repoPath());
            if (staticResult.isSuccess()) {
                componentDependencyService.persistScanBundle(
                        job, staticResult.payload().scan(), staticResult.payload().metrics()
                );
                updateStage(job, "STATIC", "Static analysis", AnalysisStageStatus.COMPLETED, staticResult.detail());
                updateStage(job, "EXTERNAL", "External references", AnalysisStageStatus.COMPLETED,
                        "External library references resolved during static AST scan.");
            } else {
                updateStage(job, "STATIC", "Static analysis", staticResult.status(), staticResult.detail());
                updateStage(job, "EXTERNAL", "External references", AnalysisStageStatus.UNAVAILABLE,
                        "External reference scan requires static analysis.");
            }

            // 2. Git & Configuration Evidence (seir-evidence)
            updateStage(job, "GIT", "Git history", AnalysisStageStatus.RUNNING, "Running seir-evidence...");
            updateStage(job, "CONFIG", "Configuration", AnalysisStageStatus.RUNNING, "Scanning configuration files...");
            ModuleExecutionResult<SeirEvidenceClient.EvidenceBundle> evidenceResult =
                    seirEvidenceClient.collectEvidence(
                            checkout.repoPath(), checkout.repoId(), checkout.snapshotSha(), job.getId()
                    );
            if (evidenceResult.isSuccess()) {
                persistEvidenceBundle(job, evidenceResult.payload());
                updateStage(job, "GIT", "Git history", AnalysisStageStatus.COMPLETED,
                        "Commit history analyzed for branch " + checkout.branch() + ".");
                updateStage(job, "CONFIG", "Configuration", AnalysisStageStatus.COMPLETED,
                        "Configuration files scanned for component references.");
            } else {
                updateStage(job, "GIT", "Git history", evidenceResult.status(), evidenceResult.detail());
                updateStage(job, "CONFIG", "Configuration", evidenceResult.status(), evidenceResult.detail());
            }

            // 3. Runtime stage (honestly reported as UNAVAILABLE unless runtime evidence was ingested)
            boolean hasRuntime = !evidenceRecordRepository
                    .findByAnalysisJobIdAndSource(job.getId(), EvidenceSource.RUNTIME)
                    .isEmpty();
            if (hasRuntime) {
                updateStage(job, "RUNTIME", "Runtime evidence", AnalysisStageStatus.COMPLETED,
                        "Runtime telemetry ingested for analysis.");
            } else {
                updateStage(job, "RUNTIME", "Runtime evidence", AnalysisStageStatus.UNAVAILABLE,
                        "No runtime telemetry supplied for this repository.");
            }

            // 4. Risk Assessment (seir-risk ML model if present, else documented evidence-baseline@1.0.0)
            updateStage(job, "RISK", "Risk assessment", AnalysisStageStatus.RUNNING, "Computing component risk...");
            List<SoftwareComponent> components = componentRepository
                    .findByAnalysisJobIdOrderByComponentKeyAsc(job.getId());
            int assessedCount = 0;
            for (SoftwareComponent comp : components) {
                if (!comp.isTest()) {
                    riskAssessmentService.assessComponentRisk(job.getId(), comp.getComponentKey(), ChangeType.MODIFY);
                    assessedCount++;
                }
            }
            String riskDetail = seirRiskClient.isModelAvailable()
                    ? "Assessed " + assessedCount + " components using trained seir-risk model."
                    : "Assessed " + assessedCount + " components using deterministic "
                            + RiskAssessmentService.BASELINE_MODEL_VERSION
                            + " (trained ML model artifact not present).";
            updateStage(job, "RISK", "Risk assessment", AnalysisStageStatus.COMPLETED, riskDetail);

            Instant completed = Instant.now();
            job.setStatus(AnalysisStatus.COMPLETED);
            job.setCompletedAt(completed);
            repository.setLastAnalyzedAt(completed);
            repositoryEntityRepository.save(repository);
            return analysisJobRepository.save(job);
        } catch (Exception ex) {
            log.error("Analysis job {} failed: {}", analysisJobId, ex.getMessage(), ex);
            job.setStatus(AnalysisStatus.FAILED);
            job.setErrorMessage(ex.getMessage());
            job.setCompletedAt(Instant.now());
            return analysisJobRepository.save(job);
        }
    }

    private void persistEvidenceBundle(AnalysisJob job, SeirEvidenceClient.EvidenceBundle bundle) {
        Map<String, SoftwareComponent> componentsByKey = new HashMap<>();
        for (SoftwareComponent existing : componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(job.getId())) {
            componentsByKey.put(existing.getComponentKey(), existing);
        }

        for (ContractComponentDto cDto : bundle.components()) {
            componentsByKey.computeIfAbsent(cDto.componentId(), key -> {
                SoftwareComponent created = new SoftwareComponent();
                created.setAnalysisJob(job);
                created.setRepository(job.getRepository());
                created.setComponentKey(key);
                created.setSimpleName(cDto.simpleName());
                created.setPackageName(cDto.packageName() != null ? cDto.packageName() : "");
                created.setKind(ComponentKind.fromString(cDto.kind()));
                created.setComponentType(ComponentType.infer(cDto.simpleName(), cDto.packageName(), List.of()));
                created.setFilePath(cDto.filePath());
                created.setModuleName(cDto.module());
                created.setTest(Boolean.TRUE.equals(cDto.isTest()));
                created.setLoc(cDto.loc());
                return componentRepository.save(created);
            });
        }

        for (ContractEvidenceItemDto item : bundle.evidence()) {
            SoftwareComponent comp = componentsByKey.get(item.componentId());
            if (comp != null) {
                evidenceService.saveValidatedRecord(job, comp, item);
            }
        }

        for (ContractDependencyEdgeDto edgeDto : bundle.edges()) {
            SoftwareComponent src = componentsByKey.get(edgeDto.sourceId());
            SoftwareComponent tgt = componentsByKey.get(edgeDto.targetId());
            if (src == null || tgt == null || src.getId().equals(tgt.getId())) {
                continue;
            }
            EdgeType edgeType = EdgeType.fromString(edgeDto.edgeType());
            ComponentDependency dep = dependencyRepository
                    .findByAnalysisJobIdAndSourceComponentIdAndTargetComponentIdAndEdgeType(
                            job.getId(), src.getId(), tgt.getId(), edgeType
                    ).orElseGet(ComponentDependency::new);
            dep.setAnalysisJob(job);
            dep.setSourceComponent(src);
            dep.setTargetComponent(tgt);
            dep.setEdgeType(edgeType);
            dep.setWeight(edgeDto.count() != null ? edgeDto.count() : 1);
            dep.setEvidenceIdsJson(jsonCodec.toJson(edgeDto.evidenceIds() != null ? edgeDto.evidenceIds() : List.of()));
            dependencyRepository.save(dep);
        }
        componentDependencyService.recomputeDependencyCounts(job.getId());
    }

    private void updateStage(
            AnalysisJob job,
            String stageKey,
            String label,
            AnalysisStageStatus status,
            String detail
    ) {
        AnalysisStageRecord stage = analysisStageRepository.findByAnalysisJobIdAndStageKey(job.getId(), stageKey)
                .orElseGet(() -> {
                    AnalysisStageRecord created = new AnalysisStageRecord();
                    created.setAnalysisJob(job);
                    created.setStageKey(stageKey);
                    created.setLabel(label);
                    return created;
                });
        stage.setLabel(label);
        stage.setStatus(status);
        stage.setDetail(detail);
        analysisStageRepository.save(stage);
    }
}
