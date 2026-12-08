package com.seir.service;

import com.seir.dto.AnalysisRequest;
import com.seir.dto.AnalysisResponse;
import com.seir.exception.InvalidRequestException;
import com.seir.exception.ResourceNotFoundException;
import com.seir.model.AnalysisJob;
import com.seir.model.AnalysisStageRecord;
import com.seir.model.AnalysisStageStatus;
import com.seir.model.AnalysisStatus;
import com.seir.model.Repository;
import com.seir.repository.AnalysisJobRepository;
import com.seir.repository.AnalysisStageRepository;
import com.seir.repository.ComponentDependencyRepository;
import com.seir.repository.EvidenceRecordRepository;
import com.seir.repository.RepositoryEntityRepository;
import com.seir.repository.RiskAssessmentRepository;
import com.seir.repository.SoftwareComponentRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AnalysisService {

    private static final List<Map.Entry<String, String>> DEFAULT_STAGES = List.of(
            Map.entry("STATIC", "Static analysis"),
            Map.entry("GIT", "Git history"),
            Map.entry("CONFIG", "Configuration"),
            Map.entry("RUNTIME", "Runtime evidence"),
            Map.entry("EXTERNAL", "External references"),
            Map.entry("RISK", "Risk assessment")
    );

    private final AnalysisJobRepository analysisJobRepository;
    private final RepositoryEntityRepository repositoryEntityRepository;
    private final AnalysisStageRepository analysisStageRepository;
    private final SoftwareComponentRepository componentRepository;
    private final ComponentDependencyRepository dependencyRepository;
    private final EvidenceRecordRepository evidenceRecordRepository;
    private final RiskAssessmentRepository riskAssessmentRepository;
    private final RepositoryService repositoryService;
    private final AnalysisExecutionService analysisExecutionService;

    @Transactional
    public AnalysisResponse createAnalysis(AnalysisRequest request) {
        Repository repository = repositoryEntityRepository.findById(request.repositoryId())
                .orElseThrow(() -> new ResourceNotFoundException("Repository not found with id: " + request.repositoryId()));

        AnalysisJob analysisJob = new AnalysisJob();
        analysisJob.setRepository(repository);
        analysisJob.setStatus(AnalysisStatus.QUEUED);
        analysisJob.setBranch(request.branch() != null && !request.branch().isBlank()
                ? request.branch().trim()
                : repository.getDefaultBranch());
        if (request.snapshotSha() != null && !request.snapshotSha().isBlank()) {
            analysisJob.setSnapshotSha(request.snapshotSha().trim());
        }

        AnalysisJob savedAnalysisJob = analysisJobRepository.save(analysisJob);

        if (analysisStageRepository != null) {
            for (Map.Entry<String, String> entry : DEFAULT_STAGES) {
                AnalysisStageRecord stage = new AnalysisStageRecord();
                stage.setAnalysisJob(savedAnalysisJob);
                stage.setStageKey(entry.getKey());
                stage.setLabel(entry.getValue());
                stage.setStatus(AnalysisStageStatus.PENDING);
                stage.setDetail("Waiting to start.");
                analysisStageRepository.save(stage);
                savedAnalysisJob.getStages().add(stage);
            }
        }

        if (Boolean.TRUE.equals(request.execute()) && analysisExecutionService != null) {
            savedAnalysisJob = analysisExecutionService.executeSync(savedAnalysisJob.getId());
        }

        return AnalysisResponse.from(savedAnalysisJob);
    }

    @Transactional(readOnly = true)
    public AnalysisResponse getAnalysis(Long id) {
        AnalysisJob analysisJob = analysisJobRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + id));
        return AnalysisResponse.from(analysisJob);
    }

    @Transactional(readOnly = true)
    public List<AnalysisResponse> listAnalyses(String repositoryIdentifier) {
        if (repositoryIdentifier != null && !repositoryIdentifier.isBlank()) {
            Repository repo = repositoryService.findRepositoryEntity(repositoryIdentifier);
            return analysisJobRepository.findByRepositoryIdOrderByCreatedAtDescIdDesc(repo.getId())
                    .stream()
                    .map(AnalysisResponse::from)
                    .toList();
        }
        return analysisJobRepository.findAllByOrderByCreatedAtDescIdDesc()
                .stream()
                .map(AnalysisResponse::from)
                .toList();
    }

    @Transactional
    public AnalysisResponse startAnalysis(Long id, boolean async) {
        AnalysisJob job = analysisJobRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + id));
        if (job.getStatus() == AnalysisStatus.RUNNING) {
            throw new InvalidRequestException("Analysis job " + id + " is already running");
        }
        if (async) {
            job.setStatus(AnalysisStatus.RUNNING);
            job.setStartedAt(Instant.now());
            AnalysisJob saved = analysisJobRepository.save(job);
            analysisExecutionService.executeAsync(saved.getId());
            return AnalysisResponse.from(saved);
        }
        return AnalysisResponse.from(analysisExecutionService.executeSync(id));
    }

    @Transactional
    public AnalysisResponse completeManualAnalysis(Long id) {
        AnalysisJob job = analysisJobRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + id));
        Instant now = Instant.now();
        if (job.getStartedAt() == null) {
            job.setStartedAt(now);
        }
        if (job.getAsOf() == null) {
            job.setAsOf(now);
        }
        job.setStatus(AnalysisStatus.COMPLETED);
        job.setCompletedAt(now);
        Repository repo = job.getRepository();
        repo.setLastAnalyzedAt(now);
        repositoryEntityRepository.save(repo);
        return AnalysisResponse.from(analysisJobRepository.save(job));
    }

    @Transactional
    public void deleteAnalysis(Long id) {
        AnalysisJob job = analysisJobRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + id));
        riskAssessmentRepository.deleteByAnalysisJobId(id);
        evidenceRecordRepository.deleteByAnalysisJobId(id);
        dependencyRepository.deleteByAnalysisJobId(id);
        componentRepository.deleteByAnalysisJobId(id);
        analysisJobRepository.delete(job);
    }
}
