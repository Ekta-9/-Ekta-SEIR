package com.seir.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.seir.dto.EvidenceCoverageDto;
import com.seir.dto.EvidenceDto;
import com.seir.dto.EvidenceIngestRequest;
import com.seir.exception.InvalidRequestException;
import com.seir.exception.ResourceNotFoundException;
import com.seir.integration.contract.ContractDependencyEdgeDto;
import com.seir.integration.contract.ContractEvidenceItemDto;
import com.seir.model.AnalysisJob;
import com.seir.model.AnalysisStageRecord;
import com.seir.model.AnalysisStageStatus;
import com.seir.model.ComponentDependency;
import com.seir.model.EdgeType;
import com.seir.model.EvidenceRecord;
import com.seir.model.EvidenceSource;
import com.seir.model.EvidenceStatus;
import com.seir.model.RiskLevel;
import com.seir.model.SoftwareComponent;
import com.seir.repository.AnalysisJobRepository;
import com.seir.repository.AnalysisStageRepository;
import com.seir.repository.ComponentDependencyRepository;
import com.seir.repository.EvidenceRecordRepository;
import com.seir.repository.SoftwareComponentRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EvidenceService {

    /** Controlled evidence-type registry matching contracts/CONVENTIONS.md v1.2.0. */
    public static final Map<EvidenceSource, Set<String>> EVIDENCE_TYPES = Map.of(
            EvidenceSource.STATIC, Set.of(
                    "dependency_count", "dependent_count", "transitive_dependent_count",
                    "graph_depth", "loc", "cyclomatic_complexity"
            ),
            EvidenceSource.GIT, Set.of(
                    "recent_commit_count", "historical_commit_count", "days_since_last_change",
                    "unique_contributors", "lines_added", "lines_deleted",
                    "total_churn", "churn_ratio", "co_change_count"
            ),
            EvidenceSource.CONFIG, Set.of("config_reference", "config_reference_count"),
            EvidenceSource.RUNTIME, Set.of(
                    "observed_use", "execution_count", "days_since_last_observed", "runtime_coverage"
            ),
            EvidenceSource.EXTERNAL, Set.of("possible_external_reference", "public_endpoint_count")
    );

    private static final Set<String> MULTI_VALUED_TYPES = Set.of("config_reference");

    private final EvidenceRecordRepository evidenceRecordRepository;
    private final AnalysisJobRepository analysisJobRepository;
    private final AnalysisStageRepository analysisStageRepository;
    private final SoftwareComponentRepository componentRepository;
    private final ComponentDependencyRepository dependencyRepository;
    private final RepositoryService repositoryService;
    private final JsonCodec jsonCodec;

    @Transactional(readOnly = true)
    public List<EvidenceDto> listEvidenceForRepository(
            String repositoryIdentifier,
            String componentId,
            String sourceFilter,
            String statusFilter
    ) {
        Optional<AnalysisJob> jobOpt = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier);
        if (jobOpt.isEmpty()) {
            return List.of();
        }
        return listEvidenceForAnalysis(jobOpt.get().getId(), componentId, sourceFilter, statusFilter);
    }

    @Transactional(readOnly = true)
    public List<EvidenceDto> listEvidenceForAnalysis(
            Long analysisJobId,
            String componentId,
            String sourceFilter,
            String statusFilter
    ) {
        if (!analysisJobRepository.existsById(analysisJobId)) {
            throw new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId);
        }
        List<EvidenceRecord> records = (componentId != null && !componentId.isBlank())
                ? evidenceRecordRepository.findByAnalysisJobIdAndComponentKey(analysisJobId, componentId.trim())
                : evidenceRecordRepository.findByAnalysisJobIdWithComponent(analysisJobId);

        EvidenceSource expectedSource = (sourceFilter != null && !sourceFilter.isBlank())
                ? EvidenceSource.fromString(sourceFilter)
                : null;
        EvidenceStatus expectedStatus = (statusFilter != null && !statusFilter.isBlank())
                ? EvidenceStatus.valueOf(statusFilter.trim().toUpperCase())
                : null;

        return records.stream()
                .filter(r -> expectedSource == null || r.getSource() == expectedSource)
                .filter(r -> expectedStatus == null || r.getAvailability() == expectedStatus)
                .map(this::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<EvidenceCoverageDto> getEvidenceCoverage(String repositoryIdentifier) {
        var repo = repositoryService.findRepositoryEntity(repositoryIdentifier);
        return repositoryService.buildCoverageForRepository(repo.getId());
    }

    @Transactional
    public List<EvidenceDto> ingestEvidence(Long analysisJobId, EvidenceIngestRequest request) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId));

        if (request.snapshotSha() != null && !request.snapshotSha().isBlank()) {
            job.setSnapshotSha(request.snapshotSha().trim());
        }

        List<SoftwareComponent> components = componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(analysisJobId);
        Map<String, SoftwareComponent> componentsByKey = new HashMap<>();
        for (SoftwareComponent c : components) {
            componentsByKey.put(c.getComponentKey(), c);
        }

        Set<EvidenceSource> ingestedSources = EnumSet.noneOf(EvidenceSource.class);
        List<EvidenceRecord> saved = new ArrayList<>();
        String defaultRepoKey = job.getRepository().getRepoKey();
        String defaultSnapshot = job.getSnapshotSha() != null ? job.getSnapshotSha() : "0".repeat(40);

        for (ContractEvidenceItemDto item : request.evidence()) {
            SoftwareComponent component = componentsByKey.get(item.componentId());
            if (component == null) {
                throw new InvalidRequestException(
                        "Evidence references unknown component in analysis " + analysisJobId + ": " + item.componentId()
                );
            }
            EvidenceRecord record = validateAndBuildRecord(job, component, item, defaultRepoKey, defaultSnapshot);
            EvidenceRecord persisted = upsertEvidenceRecord(record);
            saved.add(persisted);
            ingestedSources.add(persisted.getSource());
        }

        if (request.edges() != null) {
            ingestEdges(job, componentsByKey, request.edges());
        }

        for (EvidenceSource source : ingestedSources) {
            updateStageStatus(job, source.name(), AnalysisStageStatus.COMPLETED,
                    "Ingested " + source.name() + " evidence items.");
        }
        analysisJobRepository.save(job);
        return saved.stream().map(this::toDto).toList();
    }

    @Transactional
    public EvidenceRecord saveValidatedRecord(
            AnalysisJob job,
            SoftwareComponent component,
            ContractEvidenceItemDto item
    ) {
        String defaultRepoKey = job.getRepository().getRepoKey();
        String defaultSnapshot = job.getSnapshotSha() != null ? job.getSnapshotSha() : "0".repeat(40);
        EvidenceRecord record = validateAndBuildRecord(job, component, item, defaultRepoKey, defaultSnapshot);
        return upsertEvidenceRecord(record);
    }

    public List<ContractEvidenceItemDto> toContractItems(List<EvidenceRecord> records, AnalysisJob job) {
        String repoKey = job.getRepository().getRepoKey() != null ? job.getRepository().getRepoKey() : "unknown/repo";
        String snapshot = job.getSnapshotSha() != null ? job.getSnapshotSha() : "0".repeat(40);
        return records.stream().map(r -> new ContractEvidenceItemDto(
                r.getEvidenceId(),
                "1.2.0",
                repoKey,
                snapshot,
                r.getComponent().getComponentKey(),
                r.getSource().name(),
                r.getEvidenceType(),
                parseTypedValue(r),
                r.getUnit(),
                r.getAvailability().name(),
                r.getAsOf(),
                (r.getWindowStart() != null && r.getWindowEnd() != null)
                        ? new ContractEvidenceItemDto.TimeWindowDto(r.getWindowStart(), r.getWindowEnd())
                        : null,
                jsonCodec.fromJson(r.getProvenanceJson(), ContractEvidenceItemDto.ProvenanceDto.class, null),
                r.getExtractionMethod()
        )).toList();
    }

    public EvidenceDto toDto(EvidenceRecord record) {
        Object provenance = jsonCodec.fromJson(record.getProvenanceJson(), Object.class, null);
        return new EvidenceDto(
                record.getEvidenceId(),
                record.getEvidenceId(),
                record.getComponent().getComponentKey(),
                record.getSource().toFrontendName(),
                record.getSource().name(),
                record.getEvidenceType(),
                parseTypedValue(record),
                record.getUnit(),
                record.getAvailability(),
                record.getTitle(),
                record.getSummary(),
                record.getSeverity(),
                record.getAsOf(),
                record.getAsOf(),
                record.getWindowStart(),
                record.getWindowEnd(),
                record.getExtractionMethod(),
                provenance
        );
    }

    private EvidenceRecord validateAndBuildRecord(
            AnalysisJob job,
            SoftwareComponent component,
            ContractEvidenceItemDto item,
            String defaultRepoKey,
            String defaultSnapshot
    ) {
        EvidenceSource source = EvidenceSource.fromString(item.source());
        Set<String> allowedTypes = EVIDENCE_TYPES.getOrDefault(source, Set.of());
        if (!allowedTypes.contains(item.evidenceType())) {
            throw new InvalidRequestException(
                    "evidence_type '" + item.evidenceType() + "' is not registered for source " + source
            );
        }

        EvidenceStatus availability;
        try {
            availability = EvidenceStatus.valueOf(item.availability().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("Invalid evidence availability: " + item.availability());
        }

        boolean hasProvenance = hasNonEmptyProvenance(item.provenance());
        boolean hasWindow = item.window() != null && item.window().start() != null && item.window().end() != null;
        if (hasWindow && item.window().start().isAfter(item.window().end())) {
            throw new InvalidRequestException("Evidence window.start must not be after window.end");
        }

        // Contract rule: Unknown is not zero.
        if (availability == EvidenceStatus.AVAILABLE) {
            if (item.value() == null) {
                throw new InvalidRequestException(
                        "AVAILABLE evidence '" + item.evidenceType() + "' must carry a non-null value"
                );
            }
            if (!hasProvenance && !hasWindow) {
                throw new InvalidRequestException(
                        "AVAILABLE evidence '" + item.evidenceType() + "' needs provenance or an observation window"
                );
            }
        } else if (item.value() != null) {
            throw new InvalidRequestException(
                    availability + " evidence '" + item.evidenceType() + "' must have null value (unknown is not zero)"
            );
        }

        String repoId = (item.repoId() != null && !item.repoId().isBlank()) ? item.repoId() : defaultRepoKey;
        String snapshot = (item.snapshot() != null && !item.snapshot().isBlank()) ? item.snapshot() : defaultSnapshot;
        String evidenceId = (item.evidenceId() != null && !item.evidenceId().isBlank())
                ? item.evidenceId().trim()
                : computeDeterministicEvidenceId(repoId, snapshot, item, source);

        EvidenceRecord record = new EvidenceRecord();
        record.setEvidenceId(evidenceId);
        record.setAnalysisJob(job);
        record.setComponent(component);
        record.setSource(source);
        record.setEvidenceType(item.evidenceType());
        if (item.value() != null) {
            record.setValueText(String.valueOf(item.value()));
            if (item.value() instanceof Number number) {
                record.setNumericValue(number.doubleValue());
            } else if (item.value() instanceof Boolean bool) {
                record.setNumericValue(bool ? 1.0 : 0.0);
            }
        }
        record.setUnit(item.unit());
        record.setAvailability(availability);
        record.setAsOf(item.asOf());
        if (hasWindow) {
            record.setWindowStart(item.window().start());
            record.setWindowEnd(item.window().end());
        }
        record.setProvenanceJson(jsonCodec.toJson(item.provenance()));
        record.setExtractionMethod(item.extractionMethod());
        record.setTitle(buildTitle(source, item.evidenceType()));
        record.setSummary(buildSummary(item, availability));
        record.setSeverity(inferSeverity(source, item.evidenceType(), availability, record.getNumericValue()));
        return record;
    }

    private EvidenceRecord upsertEvidenceRecord(EvidenceRecord candidate) {
        return evidenceRecordRepository.findByAnalysisJobIdAndEvidenceId(
                candidate.getAnalysisJob().getId(),
                candidate.getEvidenceId()
        ).map(existing -> {
            existing.setValueText(candidate.getValueText());
            existing.setNumericValue(candidate.getNumericValue());
            existing.setUnit(candidate.getUnit());
            existing.setAvailability(candidate.getAvailability());
            existing.setAsOf(candidate.getAsOf());
            existing.setWindowStart(candidate.getWindowStart());
            existing.setWindowEnd(candidate.getWindowEnd());
            existing.setProvenanceJson(candidate.getProvenanceJson());
            existing.setExtractionMethod(candidate.getExtractionMethod());
            existing.setTitle(candidate.getTitle());
            existing.setSummary(candidate.getSummary());
            existing.setSeverity(candidate.getSeverity());
            return evidenceRecordRepository.save(existing);
        }).orElseGet(() -> evidenceRecordRepository.save(candidate));
    }

    private void ingestEdges(
            AnalysisJob job,
            Map<String, SoftwareComponent> componentsByKey,
            List<ContractDependencyEdgeDto> edges
    ) {
        for (ContractDependencyEdgeDto edgeDto : edges) {
            SoftwareComponent src = componentsByKey.get(edgeDto.sourceId());
            SoftwareComponent tgt = componentsByKey.get(edgeDto.targetId());
            if (src == null || tgt == null) {
                throw new InvalidRequestException(
                        "Dependency edge references missing component(s): "
                                + edgeDto.sourceId() + " -> " + edgeDto.targetId()
                );
            }
            EdgeType edgeType = EdgeType.fromString(edgeDto.edgeType());
            int count = edgeDto.count() != null ? edgeDto.count() : 1;
            ComponentDependency dep = dependencyRepository
                    .findByAnalysisJobIdAndSourceComponentIdAndTargetComponentIdAndEdgeType(
                            job.getId(), src.getId(), tgt.getId(), edgeType
                    ).orElseGet(ComponentDependency::new);
            dep.setAnalysisJob(job);
            dep.setSourceComponent(src);
            dep.setTargetComponent(tgt);
            dep.setEdgeType(edgeType);
            dep.setWeight(count);
            dep.setEvidenceIdsJson(jsonCodec.toJson(edgeDto.evidenceIds() != null ? edgeDto.evidenceIds() : List.of()));
            dependencyRepository.save(dep);
        }
    }

    private void updateStageStatus(AnalysisJob job, String stageKey, AnalysisStageStatus status, String detail) {
        AnalysisStageRecord stage = analysisStageRepository.findByAnalysisJobIdAndStageKey(job.getId(), stageKey)
                .orElseGet(() -> {
                    AnalysisStageRecord created = new AnalysisStageRecord();
                    created.setAnalysisJob(job);
                    created.setStageKey(stageKey);
                    created.setLabel(stageKey);
                    return created;
                });
        stage.setStatus(status);
        stage.setDetail(detail);
        analysisStageRepository.save(stage);
    }

    private boolean hasNonEmptyProvenance(ContractEvidenceItemDto.ProvenanceDto p) {
        if (p == null) {
            return false;
        }
        return (p.commits() != null && !p.commits().isEmpty())
                || (p.files() != null && !p.files().isEmpty())
                || (p.traceIds() != null && !p.traceIds().isEmpty())
                || (p.note() != null && !p.note().isBlank());
    }

    private String computeDeterministicEvidenceId(
            String repoId,
            String snapshot,
            ContractEvidenceItemDto item,
            EvidenceSource source
    ) {
        List<String> parts = new ArrayList<>();
        parts.add(repoId);
        parts.add(snapshot);
        parts.add(item.componentId());
        parts.add(source.name());
        parts.add(item.evidenceType());
        parts.add(item.asOf() != null ? item.asOf().toString() : "");
        parts.add(item.window() != null && item.window().start() != null ? item.window().start().toString() : "");
        parts.add(item.window() != null && item.window().end() != null ? item.window().end().toString() : "");
        if (MULTI_VALUED_TYPES.contains(item.evidenceType()) && item.provenance() != null && item.provenance().files() != null) {
            String locations = item.provenance().files().stream()
                    .map(f -> (f.path() == null ? "" : f.path()) + ":" + (f.line() == null ? "" : f.line()))
                    .sorted()
                    .reduce((a, b) -> a + "," + b)
                    .orElse("");
            parts.add(locations);
        }
        String joined = String.join("|", parts);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(joined.getBytes(StandardCharsets.UTF_8));
            return "ev_" + HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
    }

    private Object parseTypedValue(EvidenceRecord record) {
        if (record.getAvailability() != EvidenceStatus.AVAILABLE || record.getValueText() == null) {
            return null;
        }
        if (record.getNumericValue() != null) {
            String txt = record.getValueText();
            if ("true".equalsIgnoreCase(txt) || "false".equalsIgnoreCase(txt)) {
                return Boolean.parseBoolean(txt);
            }
            if (!txt.contains(".")) {
                try {
                    return Long.parseLong(txt);
                } catch (NumberFormatException ignored) {
                }
            }
            return record.getNumericValue();
        }
        return record.getValueText();
    }

    private String buildTitle(EvidenceSource source, String evidenceType) {
        return switch (evidenceType) {
            case "recent_commit_count" -> "Recent commits (90d)";
            case "historical_commit_count" -> "Historical commits";
            case "days_since_last_change" -> "Days since last change";
            case "unique_contributors" -> "Unique contributors";
            case "co_change_count" -> "Co-change partners";
            case "config_reference" -> "Configuration reference";
            case "config_reference_count" -> "Runtime configuration references";
            case "dependent_count" -> "Direct dependents";
            case "dependency_count" -> "Direct dependencies";
            case "transitive_dependent_count" -> "Transitive dependents";
            case "observed_use" -> "Runtime observed use";
            default -> source.toFrontendName() + ": " + evidenceType.replace('_', ' ');
        };
    }

    private String buildSummary(ContractEvidenceItemDto item, EvidenceStatus availability) {
        if (availability != EvidenceStatus.AVAILABLE) {
            String note = item.provenance() != null && item.provenance().note() != null
                    ? item.provenance().note()
                    : "No measurement available for " + item.evidenceType();
            return note;
        }
        String unit = item.unit() != null && !item.unit().isBlank() ? " " + item.unit() : "";
        String note = item.provenance() != null && item.provenance().note() != null
                ? " (" + item.provenance().note() + ")"
                : "";
        return item.evidenceType().replace('_', ' ') + ": " + item.value() + unit + note;
    }

    private RiskLevel inferSeverity(
            EvidenceSource source,
            String evidenceType,
            EvidenceStatus availability,
            Double numericValue
    ) {
        if (availability != EvidenceStatus.AVAILABLE) {
            return null;
        }
        if (numericValue == null) {
            return source == EvidenceSource.CONFIG ? RiskLevel.MEDIUM : RiskLevel.LOW;
        }
        if ("co_change_count".equals(evidenceType) || "transitive_dependent_count".equals(evidenceType)) {
            if (numericValue >= 5) {
                return RiskLevel.HIGH;
            }
            if (numericValue >= 2) {
                return RiskLevel.MEDIUM;
            }
        }
        if ("config_reference_count".equals(evidenceType) && numericValue > 0) {
            return numericValue >= 2 ? RiskLevel.HIGH : RiskLevel.MEDIUM;
        }
        return RiskLevel.LOW;
    }
}
