package com.seir.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.seir.dto.ImpactAnalysisDto;
import com.seir.dto.RiskAssessmentDto;
import com.seir.dto.RiskAssessmentSummaryDto;
import com.seir.dto.RiskIngestRequest;
import com.seir.exception.InvalidRequestException;
import com.seir.exception.ResourceNotFoundException;
import com.seir.integration.ModuleExecutionResult;
import com.seir.integration.SeirRiskClient;
import com.seir.integration.contract.ContractEvidenceItemDto;
import com.seir.integration.contract.ContractExplanationDto;
import com.seir.integration.contract.ContractRiskAssessmentDto;
import com.seir.model.AnalysisJob;
import com.seir.model.ChangeType;
import com.seir.model.EvidenceRecord;
import com.seir.model.EvidenceSource;
import com.seir.model.EvidenceStatus;
import com.seir.model.RiskAssessmentRecord;
import com.seir.model.RiskFactorKind;
import com.seir.model.RiskLevel;
import com.seir.model.SoftwareComponent;
import com.seir.repository.AnalysisJobRepository;
import com.seir.repository.EvidenceRecordRepository;
import com.seir.repository.RiskAssessmentRepository;
import com.seir.repository.SoftwareComponentRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RiskAssessmentService {

    public static final String BASELINE_MODEL_VERSION = "evidence-baseline@1.0.0";
    public static final String BASELINE_FEATURE_SPEC = "features@1.0";

    private final RiskAssessmentRepository riskAssessmentRepository;
    private final AnalysisJobRepository analysisJobRepository;
    private final SoftwareComponentRepository componentRepository;
    private final EvidenceRecordRepository evidenceRecordRepository;
    private final RepositoryService repositoryService;
    private final ComponentDependencyService componentDependencyService;
    private final GraphImpactService graphImpactService;
    private final EvidenceService evidenceService;
    private final SeirRiskClient seirRiskClient;
    private final JsonCodec jsonCodec;

    @Transactional(readOnly = true)
    public List<RiskAssessmentSummaryDto> listRecentAssessmentsForRepository(
            String repositoryIdentifier,
            int limit,
            String componentId,
            String changeType
    ) {
        Optional<AnalysisJob> jobOpt = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier);
        if (jobOpt.isEmpty()) {
            return List.of();
        }
        int safeLimit = Math.max(1, Math.min(limit, 200));
        List<RiskAssessmentRecord> records = (componentId != null && !componentId.isBlank())
                ? riskAssessmentRepository.findByAnalysisJobIdAndComponentKey(jobOpt.get().getId(), componentId.trim())
                : riskAssessmentRepository.findByAnalysisJobIdOrderByAssessedAtDesc(
                        jobOpt.get().getId(), PageRequest.of(0, safeLimit));

        ChangeType expectedType = (changeType != null && !changeType.isBlank())
                ? ChangeType.fromString(changeType)
                : null;

        return records.stream()
                .filter(r -> expectedType == null || r.getChangeType() == expectedType)
                .limit(safeLimit)
                .map(this::toSummaryDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public RiskAssessmentDto getAssessmentDetails(String repositoryIdentifier, String assessmentId) {
        // Ensure repository exists
        repositoryService.findRepositoryEntity(repositoryIdentifier);
        RiskAssessmentRecord record = findByIdOrKey(assessmentId);
        return toFullDto(record);
    }

    @Transactional(readOnly = true)
    public List<RiskAssessmentDto> listAssessmentsForComponent(String repositoryIdentifier, String componentId) {
        Optional<AnalysisJob> jobOpt = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier);
        if (jobOpt.isEmpty()) {
            return List.of();
        }
        SoftwareComponent comp = componentDependencyService.resolveComponent(jobOpt.get().getId(), componentId);
        return riskAssessmentRepository.findByAnalysisJobIdAndComponentKey(jobOpt.get().getId(), comp.getComponentKey())
                .stream()
                .map(this::toFullDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<RiskAssessmentSummaryDto> listAssessmentsForAnalysis(Long analysisJobId, int limit) {
        if (!analysisJobRepository.existsById(analysisJobId)) {
            throw new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId);
        }
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return riskAssessmentRepository.findByAnalysisJobIdOrderByAssessedAtDesc(analysisJobId, PageRequest.of(0, safeLimit))
                .stream()
                .map(this::toSummaryDto)
                .toList();
    }

    @Transactional
    public RiskAssessmentDto assessComponentRiskForRepository(
            String repositoryIdentifier,
            String componentId,
            ChangeType changeType
    ) {
        AnalysisJob job = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No completed analysis found for repository: " + repositoryIdentifier));
        return assessComponentRisk(job.getId(), componentId, changeType);
    }

    @Transactional
    public RiskAssessmentDto assessComponentRisk(Long analysisJobId, String componentId, ChangeType changeType) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId));
        SoftwareComponent component = componentDependencyService.resolveComponent(analysisJobId, componentId);
        List<EvidenceRecord> evidence = evidenceRecordRepository.findByAnalysisJobIdAndComponentKey(
                analysisJobId, component.getComponentKey());
        ImpactAnalysisDto impact = graphImpactService.analyzeImpactForAnalysis(
                analysisJobId, component.getComponentKey(), changeType, null);

        RiskAssessmentRecord saved;
        if (seirRiskClient.isModelAvailable()) {
            List<ContractEvidenceItemDto> contractEvidence = evidenceService.toContractItems(evidence, job);
            String repoId = job.getRepository().getRepoKey() != null ? job.getRepository().getRepoKey() : "unknown/repo";
            ModuleExecutionResult<ContractRiskAssessmentDto> mlResult = seirRiskClient.predict(
                    repoId, component.getComponentKey(), changeType.toContractAction(), contractEvidence);
            if (mlResult.isSuccess()) {
                saved = persistMlAssessment(job, component, changeType, mlResult.payload(), evidence, impact, null);
                updateBaselineRiskIfApplicable(component, changeType, saved.getRiskLevel());
                return toFullDto(saved);
            }
        }

        // Honest, transparent evidence-backed baseline when trained XGBoost model artifact is unavailable
        saved = persistBaselineAssessment(job, component, changeType, evidence, impact);
        updateBaselineRiskIfApplicable(component, changeType, saved.getRiskLevel());
        return toFullDto(saved);
    }

    @Transactional
    public List<RiskAssessmentDto> ingestRiskAssessments(Long analysisJobId, RiskIngestRequest request) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId));

        Map<String, ContractExplanationDto> explanationByKey = new HashMap<>();
        if (request.explanations() != null) {
            for (ContractExplanationDto exp : request.explanations()) {
                explanationByKey.put(exp.componentId() + "|" + ChangeType.fromString(exp.action()).name(), exp);
            }
        }

        List<RiskAssessmentDto> results = new ArrayList<>();
        for (ContractRiskAssessmentDto dto : request.assessments()) {
            validateContractRiskScores(dto);
            SoftwareComponent component = componentRepository
                    .findByAnalysisJobIdAndComponentKey(analysisJobId, dto.componentId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Component not found in analysis " + analysisJobId + ": " + dto.componentId()));

            ChangeType changeType = ChangeType.fromString(dto.action());
            List<EvidenceRecord> evidence = evidenceRecordRepository.findByAnalysisJobIdAndComponentKey(
                    analysisJobId, component.getComponentKey());
            ImpactAnalysisDto impact = graphImpactService.analyzeImpactForAnalysis(
                    analysisJobId, component.getComponentKey(), changeType, null);
            ContractExplanationDto explanation = explanationByKey.get(component.getComponentKey() + "|" + changeType.name());

            RiskAssessmentRecord saved = persistMlAssessment(job, component, changeType, dto, evidence, impact, explanation);
            updateBaselineRiskIfApplicable(component, changeType, saved.getRiskLevel());
            results.add(toFullDto(saved));
        }
        return results;
    }

    private void validateContractRiskScores(ContractRiskAssessmentDto dto) {
        if (dto.classScores() == null || dto.classScores().isEmpty()) {
            throw new InvalidRequestException("class_scores is required");
        }
        double sum = 0.0;
        for (Double val : dto.classScores().values()) {
            if (val == null || val < 0.0 || val > 1.0) {
                throw new InvalidRequestException("class_scores values must lie in [0, 1]");
            }
            sum += val;
        }
        if (Math.abs(sum - 1.0) > 0.005) {
            throw new InvalidRequestException("class_scores must sum to 1.0 (got " + sum + ")");
        }
    }

    private RiskAssessmentRecord persistMlAssessment(
            AnalysisJob job,
            SoftwareComponent component,
            ChangeType changeType,
            ContractRiskAssessmentDto ml,
            List<EvidenceRecord> evidence,
            ImpactAnalysisDto impact,
            ContractExplanationDto explanation
    ) {
        RiskLevel level = RiskLevel.valueOf(ml.riskClass().trim().toUpperCase());
        List<RiskAssessmentDto.TopFeatureDto> topFeatures = ml.topFeatures() == null
                ? List.of()
                : ml.topFeatures().stream()
                        .map(tf -> new RiskAssessmentDto.TopFeatureDto(tf.feature(), tf.value(), tf.contribution()))
                        .toList();

        List<RiskAssessmentDto.RiskFactorDto> factors = buildEvidenceFactors(component, evidence, impact);
        double evidenceStrength = computeEvidenceStrength(evidence);
        RiskAssessmentDto.RecommendationDto recommendation = explanation != null
                ? new RiskAssessmentDto.RecommendationDto(
                        explanation.summary(),
                        explanation.recommendation(),
                        explanation.uncertainties().isEmpty()
                                ? "Evaluated by " + ml.modelVersion()
                                : explanation.uncertainties().get(0).text(),
                        explanation.checklist() != null ? explanation.checklist() : List.of())
                : buildRecommendation(component, changeType, level, impact, evidence, ml.modelVersion(), true);

        return upsertAssessment(
                job, component, changeType, level,
                ml.isCalibrated() ? ml.classScores().getOrDefault(level.name(), evidenceStrength) : evidenceStrength,
                ml.classScores(), ml.isCalibrated(), topFeatures, factors, recommendation,
                ml.modelVersion(), ml.featureSpecVersion()
        );
    }

    private RiskAssessmentRecord persistBaselineAssessment(
            AnalysisJob job,
            SoftwareComponent component,
            ChangeType changeType,
            List<EvidenceRecord> evidence,
            ImpactAnalysisDto impact
    ) {
        List<RiskAssessmentDto.RiskFactorDto> factors = buildEvidenceFactors(component, evidence, impact);
        double evidenceStrength = computeEvidenceStrength(evidence);

        boolean hasAnyEvidence = evidence.stream().anyMatch(e -> e.getAvailability() == EvidenceStatus.AVAILABLE)
                || impact.directlyAffected() > 0 || impact.indirectlyAffected() > 0 || impact.configurationReferences() > 0;

        RiskLevel level;
        Map<String, Double> classScores = new LinkedHashMap<>();
        if (!hasAnyEvidence) {
            level = RiskLevel.UNKNOWN;
            classScores.put("LOW", 0.34);
            classScores.put("MEDIUM", 0.33);
            classScores.put("HIGH", 0.33);
        } else {
            double score = computeBaselineScore(changeType, evidence, impact);
            if (score >= 4.0) {
                level = RiskLevel.HIGH;
                classScores.put("LOW", 0.10);
                classScores.put("MEDIUM", 0.25);
                classScores.put("HIGH", 0.65);
            } else if (score >= 1.5) {
                level = RiskLevel.MEDIUM;
                classScores.put("LOW", 0.20);
                classScores.put("MEDIUM", 0.55);
                classScores.put("HIGH", 0.25);
            } else {
                level = RiskLevel.LOW;
                classScores.put("LOW", 0.65);
                classScores.put("MEDIUM", 0.25);
                classScores.put("HIGH", 0.10);
            }
        }

        List<RiskAssessmentDto.TopFeatureDto> topFeatures = buildBaselineTopFeatures(changeType, evidence, impact);
        RiskAssessmentDto.RecommendationDto recommendation = buildRecommendation(
                component, changeType, level, impact, evidence, BASELINE_MODEL_VERSION, false
        );

        return upsertAssessment(
                job, component, changeType, level, evidenceStrength,
                classScores, false, topFeatures, factors, recommendation,
                BASELINE_MODEL_VERSION, BASELINE_FEATURE_SPEC
        );
    }

    private RiskAssessmentRecord upsertAssessment(
            AnalysisJob job,
            SoftwareComponent component,
            ChangeType changeType,
            RiskLevel level,
            double confidence,
            Map<String, Double> classScores,
            boolean calibrated,
            List<RiskAssessmentDto.TopFeatureDto> topFeatures,
            List<RiskAssessmentDto.RiskFactorDto> factors,
            RiskAssessmentDto.RecommendationDto recommendation,
            String modelVersion,
            String featureSpecVersion
    ) {
        String key = buildAssessmentKey(job.getId(), component.getComponentKey(), changeType);
        RiskAssessmentRecord record = riskAssessmentRepository
                .findByAnalysisJobIdAndComponentIdAndChangeType(job.getId(), component.getId(), changeType)
                .orElseGet(RiskAssessmentRecord::new);

        record.setAssessmentKey(key);
        record.setAnalysisJob(job);
        record.setComponent(component);
        record.setChangeType(changeType);
        record.setRiskLevel(level);
        record.setConfidence(Math.round(confidence * 100.0) / 100.0);
        record.setClassScoresJson(jsonCodec.toJson(classScores));
        record.setCalibrated(calibrated);
        record.setTopFeaturesJson(jsonCodec.toJson(topFeatures));
        record.setFactorsJson(jsonCodec.toJson(factors));
        record.setRecommendationJson(jsonCodec.toJson(recommendation));
        record.setModelVersion(modelVersion);
        record.setFeatureSpecVersion(featureSpecVersion);
        record.setAssessedAt(Instant.now());
        return riskAssessmentRepository.save(record);
    }

    private double computeBaselineScore(ChangeType changeType, List<EvidenceRecord> evidence, ImpactAnalysisDto impact) {
        double score = 0.0;
        if (changeType == ChangeType.REMOVE) {
            score += 1.5;
        } else if (changeType == ChangeType.API_CHANGE) {
            score += 1.0;
        } else if (changeType == ChangeType.REFACTOR) {
            score += 0.5;
        }

        int totalDependents = impact.directlyAffected() + impact.indirectlyAffected();
        if (totalDependents >= 4) {
            score += 2.0;
        } else if (totalDependents >= 1) {
            score += 1.0;
        }
        if (impact.inCycle()) {
            score += 1.0;
        }
        if (impact.configurationReferences() > 0) {
            score += 1.25;
        }

        for (EvidenceRecord ev : evidence) {
            if (ev.getAvailability() != EvidenceStatus.AVAILABLE || ev.getNumericValue() == null) {
                continue;
            }
            double val = ev.getNumericValue();
            switch (ev.getEvidenceType()) {
                case "co_change_count" -> score += Math.min(2.0, val * 0.4);
                case "recent_commit_count" -> score += val >= 3 ? 0.8 : 0.0;
                case "churn_ratio" -> score += val >= 0.4 ? 0.5 : 0.0;
                case "config_reference_count" -> score += val > 0 ? 0.75 : 0.0;
                default -> { }
            }
        }
        return score;
    }

    private double computeEvidenceStrength(List<EvidenceRecord> evidence) {
        int availableSources = 0;
        for (EvidenceSource source : List.of(
                EvidenceSource.STATIC, EvidenceSource.GIT, EvidenceSource.CONFIG, EvidenceSource.RUNTIME)) {
            boolean hasAvail = evidence.stream()
                    .anyMatch(e -> e.getSource() == source && e.getAvailability() == EvidenceStatus.AVAILABLE);
            if (hasAvail) {
                availableSources++;
            }
        }
        return availableSources / 4.0;
    }

    private List<RiskAssessmentDto.RiskFactorDto> buildEvidenceFactors(
            SoftwareComponent component,
            List<EvidenceRecord> evidence,
            ImpactAnalysisDto impact
    ) {
        List<RiskAssessmentDto.RiskFactorDto> factors = new ArrayList<>();

        List<String> staticIds = evidenceIdsFor(evidence, EvidenceSource.STATIC);
        int blast = impact.directlyAffected() + impact.indirectlyAffected();
        RiskLevel depLevel = blast >= 4 || impact.inCycle() ? RiskLevel.HIGH
                : (blast >= 1 ? RiskLevel.MEDIUM : RiskLevel.LOW);
        factors.add(new RiskAssessmentDto.RiskFactorDto(
                "factor-dependency",
                RiskFactorKind.DEPENDENCY_IMPACT,
                depLevel,
                blast + " affected dependent(s) (" + impact.directlyAffected() + " direct, "
                        + impact.indirectlyAffected() + " indirect)"
                        + (impact.inCycle() ? "; component participates in a dependency cycle." : "."),
                staticIds
        ));

        List<String> gitIds = evidenceIdsFor(evidence, EvidenceSource.GIT);
        if (!gitIds.isEmpty()) {
            double coChange = findNumeric(evidence, "co_change_count").orElse(0.0);
            double recentCommits = findNumeric(evidence, "recent_commit_count").orElse(0.0);
            RiskLevel gitLevel = coChange >= 3 || recentCommits >= 5 ? RiskLevel.HIGH
                    : (coChange >= 1 || recentCommits >= 2 ? RiskLevel.MEDIUM : RiskLevel.LOW);
            factors.add(new RiskAssessmentDto.RiskFactorDto(
                    "factor-git",
                    RiskFactorKind.GIT_ACTIVITY,
                    gitLevel,
                    "Git history shows " + (long) recentCommits + " recent commit(s) and "
                            + (long) coChange + " co-change partner(s).",
                    gitIds
            ));
        }

        List<String> configIds = evidenceIdsFor(evidence, EvidenceSource.CONFIG);
        if (impact.configurationReferences() > 0 || !configIds.isEmpty()) {
            RiskLevel cfgLevel = impact.configurationReferences() >= 2 ? RiskLevel.HIGH
                    : (impact.configurationReferences() == 1 ? RiskLevel.MEDIUM : RiskLevel.LOW);
            factors.add(new RiskAssessmentDto.RiskFactorDto(
                    "factor-config",
                    RiskFactorKind.CONFIGURATION,
                    cfgLevel,
                    impact.configurationReferences() + " runtime configuration reference(s) detected.",
                    configIds
            ));
        }

        List<String> runtimeIds = evidenceIdsFor(evidence, EvidenceSource.RUNTIME);
        boolean runtimeAvailable = evidence.stream()
                .anyMatch(e -> e.getSource() == EvidenceSource.RUNTIME && e.getAvailability() == EvidenceStatus.AVAILABLE);
        factors.add(new RiskAssessmentDto.RiskFactorDto(
                "factor-runtime",
                RiskFactorKind.RUNTIME_USAGE,
                runtimeAvailable ? RiskLevel.MEDIUM : RiskLevel.UNKNOWN,
                runtimeAvailable
                        ? "Runtime execution telemetry recorded for " + component.getSimpleName() + "."
                        : "Runtime telemetry is unavailable; production invocation frequency is unknown.",
                runtimeIds
        ));

        return factors;
    }

    private List<RiskAssessmentDto.TopFeatureDto> buildBaselineTopFeatures(
            ChangeType changeType,
            List<EvidenceRecord> evidence,
            ImpactAnalysisDto impact
    ) {
        List<RiskAssessmentDto.TopFeatureDto> features = new ArrayList<>();
        features.add(new RiskAssessmentDto.TopFeatureDto(
                "action_is_delete", changeType == ChangeType.REMOVE ? 1 : 0, changeType == ChangeType.REMOVE ? 1.5 : 0.0));
        findNumeric(evidence, "co_change_count").ifPresent(v ->
                features.add(new RiskAssessmentDto.TopFeatureDto("git_co_change_count", v, Math.min(2.0, v * 0.4))));
        findNumeric(evidence, "recent_commit_count").ifPresent(v ->
                features.add(new RiskAssessmentDto.TopFeatureDto("git_recent_commit_count", v, v >= 3 ? 0.8 : 0.0)));
        features.add(new RiskAssessmentDto.TopFeatureDto(
                "config_config_reference_count", impact.configurationReferences(),
                impact.configurationReferences() > 0 ? 1.25 : 0.0));
        return features;
    }

    private RiskAssessmentDto.RecommendationDto buildRecommendation(
            SoftwareComponent component,
            ChangeType changeType,
            RiskLevel level,
            ImpactAnalysisDto impact,
            List<EvidenceRecord> evidence,
            String modelVersion,
            boolean mlModelUsed
    ) {
        String summary = component.getSimpleName() + " (" + changeType + ") assessed as " + level
                + " risk with " + impact.directlyAffected() + " direct and "
                + impact.indirectlyAffected() + " indirect dependent(s).";

        String reasoning = "Assessment combines structural graph blast radius ("
                + (impact.directlyAffected() + impact.indirectlyAffected()) + " impacted components), "
                + impact.configurationReferences() + " configuration reference(s), and stored repository evidence via "
                + modelVersion + ".";

        List<String> gaps = new ArrayList<>();
        if (!mlModelUsed) {
            gaps.add("Trained ML model (seir-risk xgb-risk@0.2.0) was not loaded; deterministic evidence-baseline@1.0.0 was used.");
        }
        boolean hasGit = evidence.stream()
                .anyMatch(e -> e.getSource() == EvidenceSource.GIT && e.getAvailability() == EvidenceStatus.AVAILABLE);
        if (!hasGit) {
            gaps.add("Git evolution evidence is unavailable for this component.");
        }
        boolean hasRuntime = evidence.stream()
                .anyMatch(e -> e.getSource() == EvidenceSource.RUNTIME && e.getAvailability() == EvidenceStatus.AVAILABLE);
        if (!hasRuntime) {
            gaps.add("No runtime telemetry is available; live execution paths could not be verified.");
        }
        String uncertainty = gaps.isEmpty()
                ? "All primary evidence sources contributed to this assessment."
                : String.join(" ", gaps);

        List<String> checklist = new ArrayList<>();
        if (impact.directlyAffected() > 0) {
            checklist.add("Review all " + impact.directlyAffected() + " directly dependent component(s) before applying " + changeType + ".");
        }
        if (impact.configurationReferences() > 0) {
            checklist.add("Inspect configuration files referencing " + component.getComponentKey() + ".");
        }
        if (impact.inCycle()) {
            checklist.add("Break or validate the dependency cycle involving: " + String.join(", ", impact.cycleMembers()) + ".");
        }
        if (checklist.isEmpty()) {
            checklist.add("Verify test coverage and external callers for " + component.getComponentKey() + ".");
        }

        return new RiskAssessmentDto.RecommendationDto(summary, reasoning, uncertainty, checklist);
    }

    private void updateBaselineRiskIfApplicable(SoftwareComponent component, ChangeType changeType, RiskLevel level) {
        if (level == RiskLevel.UNKNOWN) {
            return;
        }
        if (changeType == ChangeType.MODIFY || component.getBaselineRiskLevel() == RiskLevel.UNKNOWN) {
            component.setBaselineRiskLevel(level);
            componentRepository.save(component);
        } else if (level.ordinal() > component.getBaselineRiskLevel().ordinal()
                && component.getBaselineRiskLevel() != RiskLevel.UNKNOWN) {
            component.setBaselineRiskLevel(level);
            componentRepository.save(component);
        }
    }

    private RiskAssessmentRecord findByIdOrKey(String assessmentId) {
        try {
            long id = Long.parseLong(assessmentId.trim());
            return riskAssessmentRepository.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Risk assessment not found: " + assessmentId));
        } catch (NumberFormatException ignored) {
            return riskAssessmentRepository.findByAssessmentKey(assessmentId.trim())
                    .orElseThrow(() -> new ResourceNotFoundException("Risk assessment not found: " + assessmentId));
        }
    }

    private List<String> evidenceIdsFor(List<EvidenceRecord> evidence, EvidenceSource source) {
        return evidence.stream()
                .filter(e -> e.getSource() == source)
                .map(EvidenceRecord::getEvidenceId)
                .toList();
    }

    private Optional<Double> findNumeric(List<EvidenceRecord> evidence, String evidenceType) {
        return evidence.stream()
                .filter(e -> evidenceType.equals(e.getEvidenceType())
                        && e.getAvailability() == EvidenceStatus.AVAILABLE
                        && e.getNumericValue() != null)
                .map(EvidenceRecord::getNumericValue)
                .findFirst();
    }

    private String buildAssessmentKey(Long jobId, String componentKey, ChangeType changeType) {
        String raw = jobId + "|" + componentKey + "|" + changeType.name();
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return "ra_" + HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
    }

    private RiskAssessmentSummaryDto toSummaryDto(RiskAssessmentRecord r) {
        return new RiskAssessmentSummaryDto(
                r.getAssessmentKey(),
                r.getComponent().getComponentKey(),
                r.getChangeType(),
                r.getRiskLevel(),
                r.getConfidence(),
                r.getAssessedAt(),
                r.getModelVersion()
        );
    }

    private RiskAssessmentDto toFullDto(RiskAssessmentRecord r) {
        Map<String, Double> classScores = jsonCodec.fromJson(
                r.getClassScoresJson(), new TypeReference<>() {}, Map.of());
        List<RiskAssessmentDto.TopFeatureDto> topFeatures = jsonCodec.fromJson(
                r.getTopFeaturesJson(), new TypeReference<>() {}, List.of());
        List<RiskAssessmentDto.RiskFactorDto> factors = jsonCodec.fromJson(
                r.getFactorsJson(), new TypeReference<>() {}, List.of());
        RiskAssessmentDto.RecommendationDto recommendation = jsonCodec.fromJson(
                r.getRecommendationJson(), RiskAssessmentDto.RecommendationDto.class, null);

        return new RiskAssessmentDto(
                r.getAssessmentKey(),
                r.getComponent().getComponentKey(),
                r.getChangeType(),
                r.getRiskLevel(),
                r.getConfidence(),
                r.getAssessedAt(),
                classScores,
                r.isCalibrated(),
                topFeatures,
                factors,
                recommendation,
                r.getModelVersion(),
                r.getFeatureSpecVersion()
        );
    }
}
