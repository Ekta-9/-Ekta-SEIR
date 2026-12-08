package com.seir.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.seir.dto.ComponentCreateRequest;
import com.seir.dto.ComponentDto;
import com.seir.dto.DependencyCreateRequest;
import com.seir.dto.DependencyDto;
import com.seir.dto.StaticIngestRequest;
import com.seir.exception.DuplicateResourceException;
import com.seir.exception.InvalidRequestException;
import com.seir.exception.ResourceNotFoundException;
import com.seir.integration.contract.ContractComponentDto;
import com.seir.integration.contract.ContractDependencyEdgeDto;
import com.seir.integration.contract.ContractEvidenceItemDto;
import com.seir.integration.contract.SeirAnalysisComponentMetric;
import com.seir.integration.contract.SeirAnalysisScanPayload;
import com.seir.model.AnalysisJob;
import com.seir.model.AnalysisStageRecord;
import com.seir.model.AnalysisStageStatus;
import com.seir.model.ComponentDependency;
import com.seir.model.ComponentKind;
import com.seir.model.ComponentType;
import com.seir.model.EdgeType;
import com.seir.model.EvidenceSource;
import com.seir.model.RiskLevel;
import com.seir.model.SoftwareComponent;
import com.seir.repository.AnalysisJobRepository;
import com.seir.repository.AnalysisStageRepository;
import com.seir.repository.ComponentDependencyRepository;
import com.seir.repository.SoftwareComponentRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ComponentDependencyService {

    private final SoftwareComponentRepository componentRepository;
    private final ComponentDependencyRepository dependencyRepository;
    private final AnalysisJobRepository analysisJobRepository;
    private final AnalysisStageRepository analysisStageRepository;
    private final RepositoryService repositoryService;
    private final EvidenceService evidenceService;
    private final JsonCodec jsonCodec;

    @Transactional(readOnly = true)
    public List<ComponentDto> listComponentsForRepository(
            String repositoryIdentifier,
            String typeFilter,
            String riskLevelFilter,
            String search,
            boolean includeTests
    ) {
        Optional<AnalysisJob> jobOpt = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier);
        if (jobOpt.isEmpty()) {
            return List.of();
        }
        return listComponentsForAnalysis(jobOpt.get().getId(), typeFilter, riskLevelFilter, search, includeTests);
    }

    @Transactional(readOnly = true)
    public ComponentDto getComponentDetails(String repositoryIdentifier, String componentId) {
        Optional<AnalysisJob> jobOpt = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier);
        if (jobOpt.isEmpty()) {
            throw new ResourceNotFoundException("No completed analysis found for repository: " + repositoryIdentifier);
        }
        SoftwareComponent component = resolveComponent(jobOpt.get().getId(), componentId);
        return toComponentDto(component);
    }

    @Transactional(readOnly = true)
    public List<ComponentDto> listComponentsForAnalysis(
            Long analysisJobId,
            String typeFilter,
            String riskLevelFilter,
            String search,
            boolean includeTests
    ) {
        if (!analysisJobRepository.existsById(analysisJobId)) {
            throw new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId);
        }
        String normalizedSearch = search != null ? search.trim().toLowerCase(Locale.ROOT) : "";
        return componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(analysisJobId).stream()
                .filter(c -> includeTests || !c.isTest())
                .filter(c -> typeFilter == null || typeFilter.isBlank()
                        || c.getComponentType().toFrontendType().equalsIgnoreCase(typeFilter.trim())
                        || c.getComponentType().name().equalsIgnoreCase(typeFilter.trim()))
                .filter(c -> riskLevelFilter == null || riskLevelFilter.isBlank()
                        || c.getBaselineRiskLevel().name().equalsIgnoreCase(riskLevelFilter.trim()))
                .filter(c -> normalizedSearch.isEmpty()
                        || c.getComponentKey().toLowerCase(Locale.ROOT).contains(normalizedSearch)
                        || c.getSimpleName().toLowerCase(Locale.ROOT).contains(normalizedSearch)
                        || c.getPackageName().toLowerCase(Locale.ROOT).contains(normalizedSearch))
                .map(this::toComponentDto)
                .toList();
    }

    @Transactional
    public ComponentDto addComponent(Long analysisJobId, ComponentCreateRequest request) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId));
        String key = request.componentId().trim();
        if (componentRepository.findByAnalysisJobIdAndComponentKey(analysisJobId, key).isPresent()) {
            throw new DuplicateResourceException("Component already exists in analysis " + analysisJobId + ": " + key);
        }

        String simpleName = (request.simpleName() != null && !request.simpleName().isBlank())
                ? request.simpleName().trim()
                : extractSimpleName(key);
        String pkg = request.packageName() != null ? request.packageName().trim() : extractPackage(key);
        List<String> annotations = request.annotations() != null ? request.annotations() : List.of();

        SoftwareComponent component = new SoftwareComponent();
        component.setAnalysisJob(job);
        component.setRepository(job.getRepository());
        component.setComponentKey(key);
        component.setSimpleName(simpleName);
        component.setPackageName(pkg);
        component.setKind(ComponentKind.fromString(request.kind()));
        component.setComponentType(request.componentType() != null && !request.componentType().isBlank()
                ? ComponentType.valueOf(request.componentType().trim().toUpperCase(Locale.ROOT))
                : ComponentType.infer(simpleName, pkg, annotations));
        component.setFilePath(request.filePath().trim().replace("\\", "/"));
        component.setModuleName(request.moduleName());
        component.setTest(Boolean.TRUE.equals(request.isTest()));
        component.setLoc(request.loc());
        component.setMethodCount(request.methodCount());
        component.setAnnotationsJson(jsonCodec.toJson(annotations));
        component.setExternalReferencesJson(jsonCodec.toJson(
                request.externalReferences() != null ? request.externalReferences() : List.of()));
        component.setBaselineRiskLevel(RiskLevel.UNKNOWN);

        return toComponentDto(componentRepository.save(component));
    }

    @Transactional(readOnly = true)
    public List<DependencyDto> listDependenciesForRepository(String repositoryIdentifier) {
        Optional<AnalysisJob> jobOpt = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier);
        if (jobOpt.isEmpty()) {
            return List.of();
        }
        return listDependenciesForAnalysis(jobOpt.get().getId());
    }

    @Transactional(readOnly = true)
    public List<DependencyDto> listDependenciesForAnalysis(Long analysisJobId) {
        if (!analysisJobRepository.existsById(analysisJobId)) {
            throw new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId);
        }
        return dependencyRepository.findByAnalysisJobIdWithComponents(analysisJobId).stream()
                .map(this::toDependencyDto)
                .toList();
    }

    @Transactional
    public DependencyDto addDependency(Long analysisJobId, DependencyCreateRequest request) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId));

        SoftwareComponent source = componentRepository
                .findByAnalysisJobIdAndComponentKey(analysisJobId, request.sourceId().trim())
                .orElseThrow(() -> new ResourceNotFoundException("Source component not found: " + request.sourceId()));
        SoftwareComponent target = componentRepository
                .findByAnalysisJobIdAndComponentKey(analysisJobId, request.targetId().trim())
                .orElseThrow(() -> new ResourceNotFoundException("Target component not found: " + request.targetId()));

        if (source.getId().equals(target.getId())) {
            throw new InvalidRequestException("Self-dependency is not allowed: " + source.getComponentKey());
        }

        EdgeType edgeType = EdgeType.fromString(request.edgeType());
        if (dependencyRepository.findByAnalysisJobIdAndSourceComponentIdAndTargetComponentIdAndEdgeType(
                analysisJobId, source.getId(), target.getId(), edgeType).isPresent()) {
            throw new DuplicateResourceException(
                    "Duplicate dependency already exists: " + source.getComponentKey()
                            + " -> " + target.getComponentKey() + " (" + edgeType + ")"
            );
        }

        ComponentDependency dependency = new ComponentDependency();
        dependency.setAnalysisJob(job);
        dependency.setSourceComponent(source);
        dependency.setTargetComponent(target);
        dependency.setEdgeType(edgeType);
        dependency.setWeight(request.weight() != null ? request.weight() : 1);
        dependency.setRelationshipKindsJson(jsonCodec.toJson(
                request.relationshipKinds() != null ? request.relationshipKinds() : Map.of()));
        dependency.setEvidenceIdsJson(jsonCodec.toJson(
                request.evidenceIds() != null ? request.evidenceIds() : List.of()));

        ComponentDependency saved = dependencyRepository.save(dependency);
        recomputeDependencyCounts(analysisJobId);
        return toDependencyDto(saved);
    }

    @Transactional
    public void ingestStaticAnalysis(Long analysisJobId, StaticIngestRequest request) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId));

        if (request.snapshotSha() != null && !request.snapshotSha().isBlank()) {
            job.setSnapshotSha(request.snapshotSha().trim());
        }

        Map<String, SoftwareComponent> componentsByKey = new HashMap<>();
        for (SoftwareComponent existing : componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(analysisJobId)) {
            componentsByKey.put(existing.getComponentKey(), existing);
        }

        if (request.scan() != null && request.scan().graph() != null) {
            ingestScanGraph(job, request.scan(), request.metrics(), componentsByKey);
        }
        if (request.components() != null) {
            for (ContractComponentDto dto : request.components()) {
                SoftwareComponent c = componentsByKey.computeIfAbsent(dto.componentId(), k -> {
                    SoftwareComponent created = new SoftwareComponent();
                    created.setAnalysisJob(job);
                    created.setRepository(job.getRepository());
                    created.setComponentKey(dto.componentId());
                    return created;
                });
                c.setSimpleName(dto.simpleName() != null ? dto.simpleName() : extractSimpleName(dto.componentId()));
                c.setPackageName(dto.packageName() != null ? dto.packageName() : extractPackage(dto.componentId()));
                c.setKind(ComponentKind.fromString(dto.kind()));
                c.setComponentType(ComponentType.infer(c.getSimpleName(), c.getPackageName(), List.of()));
                c.setFilePath(dto.filePath().replace("\\", "/"));
                c.setModuleName(dto.module());
                c.setTest(Boolean.TRUE.equals(dto.isTest()));
                if (dto.loc() != null) {
                    c.setLoc(dto.loc());
                }
                componentsByKey.put(dto.componentId(), componentRepository.save(c));
            }
        }
        if (request.edges() != null) {
            for (ContractDependencyEdgeDto edgeDto : request.edges()) {
                SoftwareComponent src = componentsByKey.get(edgeDto.sourceId());
                SoftwareComponent tgt = componentsByKey.get(edgeDto.targetId());
                if (src == null || tgt == null) {
                    throw new InvalidRequestException(
                            "Edge references missing component(s): " + edgeDto.sourceId() + " -> " + edgeDto.targetId()
                    );
                }
                if (src.getId().equals(tgt.getId())) {
                    continue;
                }
                EdgeType edgeType = EdgeType.fromString(edgeDto.edgeType());
                ComponentDependency dep = dependencyRepository
                        .findByAnalysisJobIdAndSourceComponentIdAndTargetComponentIdAndEdgeType(
                                analysisJobId, src.getId(), tgt.getId(), edgeType
                        ).orElseGet(ComponentDependency::new);
                dep.setAnalysisJob(job);
                dep.setSourceComponent(src);
                dep.setTargetComponent(tgt);
                dep.setEdgeType(edgeType);
                dep.setWeight(edgeDto.count() != null ? edgeDto.count() : 1);
                dep.setEvidenceIdsJson(jsonCodec.toJson(edgeDto.evidenceIds() != null ? edgeDto.evidenceIds() : List.of()));
                dependencyRepository.save(dep);
            }
        }

        recomputeDependencyCounts(analysisJobId);
        markStaticStageCompleted(job, componentsByKey.size());
    }

    @Transactional
    public void persistScanBundle(
            AnalysisJob job,
            SeirAnalysisScanPayload scan,
            List<SeirAnalysisComponentMetric> metrics
    ) {
        Map<String, SoftwareComponent> componentsByKey = new HashMap<>();
        for (SoftwareComponent existing : componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(job.getId())) {
            componentsByKey.put(existing.getComponentKey(), existing);
        }
        ingestScanGraph(job, scan, metrics, componentsByKey);
        recomputeDependencyCounts(job.getId());
    }

    private void ingestScanGraph(
            AnalysisJob job,
            SeirAnalysisScanPayload scan,
            List<SeirAnalysisComponentMetric> metrics,
            Map<String, SoftwareComponent> componentsByKey
    ) {
        Map<String, SeirAnalysisComponentMetric> metricByKey = new HashMap<>();
        if (metrics != null) {
            for (SeirAnalysisComponentMetric m : metrics) {
                metricByKey.put(m.component(), m);
            }
        }

        if (scan.graph() != null && scan.graph().nodes() != null) {
            for (SeirAnalysisScanPayload.GraphNode node : scan.graph().nodes()) {
                SoftwareComponent c = componentsByKey.computeIfAbsent(node.id(), k -> {
                    SoftwareComponent created = new SoftwareComponent();
                    created.setAnalysisJob(job);
                    created.setRepository(job.getRepository());
                    created.setComponentKey(node.id());
                    return created;
                });
                String simpleName = node.label() != null ? node.label() : extractSimpleName(node.id());
                String pkg = node.packageName() != null ? node.packageName() : extractPackage(node.id());
                List<String> annotations = node.annotations() != null ? node.annotations() : List.of();
                SeirAnalysisComponentMetric metric = metricByKey.get(node.id());

                c.setSimpleName(simpleName);
                c.setPackageName(pkg);
                c.setKind(ComponentKind.fromString(node.kind()));
                c.setComponentType(ComponentType.infer(simpleName, pkg, annotations));
                c.setFilePath(node.file() != null ? node.file().replace("\\", "/") : simpleName + ".java");
                c.setTest(Boolean.TRUE.equals(node.isTest()));
                c.setAnnotationsJson(jsonCodec.toJson(annotations));
                if (metric != null) {
                    c.setLoc(metric.loc());
                }
                componentsByKey.put(node.id(), componentRepository.save(c));
            }
        }

        if (scan.graph() != null && scan.graph().edges() != null) {
            for (SeirAnalysisScanPayload.GraphEdge edge : scan.graph().edges()) {
                SoftwareComponent src = componentsByKey.get(edge.source());
                SoftwareComponent tgt = componentsByKey.get(edge.target());
                if (src == null || tgt == null || src.getId().equals(tgt.getId())) {
                    continue;
                }
                EdgeType edgeType = dominantEdgeType(edge.kinds());
                ComponentDependency dep = dependencyRepository
                        .findByAnalysisJobIdAndSourceComponentIdAndTargetComponentIdAndEdgeType(
                                job.getId(), src.getId(), tgt.getId(), edgeType
                        ).orElseGet(ComponentDependency::new);
                dep.setAnalysisJob(job);
                dep.setSourceComponent(src);
                dep.setTargetComponent(tgt);
                dep.setEdgeType(edgeType);
                dep.setWeight(edge.weight() != null && edge.weight() > 0 ? edge.weight() : 1);
                dep.setRelationshipKindsJson(jsonCodec.toJson(edge.kinds() != null ? edge.kinds() : Map.of()));
                dependencyRepository.save(dep);
            }
        }

        // Persist static metrics as EvidenceItems adhering to contracts/CONVENTIONS.md
        Instant asOf = job.getAsOf() != null ? job.getAsOf() : Instant.now();
        String repoKey = job.getRepository().getRepoKey() != null ? job.getRepository().getRepoKey() : "unknown/repo";
        String snapshot = job.getSnapshotSha() != null ? job.getSnapshotSha() : "0".repeat(40);
        for (SeirAnalysisComponentMetric m : metricByKey.values()) {
            SoftwareComponent comp = componentsByKey.get(m.component());
            if (comp == null) {
                continue;
            }
            var provenance = new ContractEvidenceItemDto.ProvenanceDto(
                    List.of(),
                    m.file() != null ? List.of(new ContractEvidenceItemDto.FileLocationDto(m.file().replace("\\", "/"), 1)) : List.of(),
                    List.of(),
                    "Measured by seir-analysis AST parser"
            );
            saveStaticEvidence(job, comp, repoKey, snapshot, asOf, "dependency_count", m.fanOut(), "components", provenance);
            saveStaticEvidence(job, comp, repoKey, snapshot, asOf, "dependent_count", m.fanIn(), "components", provenance);
            saveStaticEvidence(job, comp, repoKey, snapshot, asOf, "transitive_dependent_count",
                    m.transitiveDependents(), "components", provenance);
            saveStaticEvidence(job, comp, repoKey, snapshot, asOf, "loc", m.loc(), "lines", provenance);
        }
    }

    private void saveStaticEvidence(
            AnalysisJob job,
            SoftwareComponent component,
            String repoKey,
            String snapshot,
            Instant asOf,
            String evidenceType,
            Integer value,
            String unit,
            ContractEvidenceItemDto.ProvenanceDto provenance
    ) {
        if (value == null) {
            return;
        }
        ContractEvidenceItemDto dto = new ContractEvidenceItemDto(
                null, "1.2.0", repoKey, snapshot, component.getComponentKey(),
                EvidenceSource.STATIC.name(), evidenceType, value, unit,
                "AVAILABLE", asOf, null, provenance, "seir_analysis@0.1.0"
        );
        evidenceService.saveValidatedRecord(job, component, dto);
    }

    @Transactional
    public void recomputeDependencyCounts(Long analysisJobId) {
        List<SoftwareComponent> components = componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(analysisJobId);
        List<ComponentDependency> dependencies = dependencyRepository.findByAnalysisJobIdWithComponents(analysisJobId);

        Map<Long, Set<Long>> outgoing = new HashMap<>();
        Map<Long, Set<Long>> incoming = new HashMap<>();
        for (ComponentDependency dep : dependencies) {
            if (dep.getEdgeType() == EdgeType.CO_CHANGE) {
                continue;
            }
            outgoing.computeIfAbsent(dep.getSourceComponent().getId(), k -> new HashSet<>())
                    .add(dep.getTargetComponent().getId());
            incoming.computeIfAbsent(dep.getTargetComponent().getId(), k -> new HashSet<>())
                    .add(dep.getSourceComponent().getId());
        }

        for (SoftwareComponent c : components) {
            c.setDependencyCount(outgoing.getOrDefault(c.getId(), Set.of()).size());
            c.setDependentCount(incoming.getOrDefault(c.getId(), Set.of()).size());
        }
        componentRepository.saveAll(components);
    }

    public SoftwareComponent resolveComponent(Long analysisJobId, String componentQuery) {
        String query = componentQuery.trim();
        Optional<SoftwareComponent> exact = componentRepository.findByAnalysisJobIdAndComponentKey(analysisJobId, query);
        if (exact.isPresent()) {
            return exact.get();
        }
        List<SoftwareComponent> all = componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(analysisJobId);
        List<SoftwareComponent> bySimple = all.stream()
                .filter(c -> c.getSimpleName().equalsIgnoreCase(query))
                .toList();
        if (bySimple.size() == 1) {
            return bySimple.get(0);
        }
        if (bySimple.size() > 1) {
            throw new InvalidRequestException(
                    "Component query '" + query + "' is ambiguous across " + bySimple.size() + " components; use FQCN."
            );
        }
        throw new ResourceNotFoundException("Component not found: " + componentQuery);
    }

    public ComponentDto toComponentDto(SoftwareComponent c) {
        List<String> annotations = jsonCodec.fromJson(c.getAnnotationsJson(), new TypeReference<>() {}, List.of());
        List<String> externals = jsonCodec.fromJson(c.getExternalReferencesJson(), new TypeReference<>() {}, List.of());
        return new ComponentDto(
                c.getComponentKey(),
                c.getSimpleName(),
                c.getFilePath(),
                c.getComponentType().toFrontendType(),
                c.getKind(),
                c.getPackageName(),
                c.getModuleName(),
                c.isTest(),
                c.getLoc(),
                c.getMethodCount(),
                c.getBaselineRiskLevel(),
                c.getDependencyCount(),
                c.getDependentCount(),
                annotations,
                externals
        );
    }

    public DependencyDto toDependencyDto(ComponentDependency dep) {
        Map<String, Integer> kinds = jsonCodec.fromJson(dep.getRelationshipKindsJson(), new TypeReference<>() {}, Map.of());
        List<String> evidenceIds = jsonCodec.fromJson(dep.getEvidenceIdsJson(), new TypeReference<>() {}, List.of());
        String id = dep.getSourceComponent().getComponentKey() + "->"
                + dep.getTargetComponent().getComponentKey() + ":" + dep.getEdgeType().name();
        return new DependencyDto(
                id,
                dep.getSourceComponent().getComponentKey(),
                dep.getTargetComponent().getComponentKey(),
                dep.getEdgeType().toFrontendKind(),
                dep.getEdgeType(),
                dep.getWeight(),
                kinds,
                evidenceIds
        );
    }

    private EdgeType dominantEdgeType(Map<String, Integer> kinds) {
        if (kinds == null || kinds.isEmpty()) {
            return EdgeType.CALLS;
        }
        String[] priority = {
                "extends", "implements", "field", "instantiation", "method_call",
                "static_call", "static_reference", "parameter", "return_type", "annotation", "import", "enclosed_by"
        };
        for (String p : priority) {
            if (kinds.containsKey(p)) {
                return EdgeType.fromString(p);
            }
        }
        return EdgeType.fromString(kinds.keySet().iterator().next());
    }

    private void markStaticStageCompleted(AnalysisJob job, int componentCount) {
        AnalysisStageRecord stage = analysisStageRepository.findByAnalysisJobIdAndStageKey(job.getId(), "STATIC")
                .orElseGet(() -> {
                    AnalysisStageRecord s = new AnalysisStageRecord();
                    s.setAnalysisJob(job);
                    s.setStageKey("STATIC");
                    s.setLabel("Static analysis");
                    return s;
                });
        stage.setStatus(AnalysisStageStatus.COMPLETED);
        stage.setDetail("Ingested static analysis output for " + componentCount + " components.");
        analysisStageRepository.save(stage);
    }

    private String extractSimpleName(String fqn) {
        int idx = fqn.lastIndexOf('.');
        return idx >= 0 ? fqn.substring(idx + 1) : fqn;
    }

    private String extractPackage(String fqn) {
        int idx = fqn.lastIndexOf('.');
        return idx > 0 ? fqn.substring(0, idx) : "";
    }
}
