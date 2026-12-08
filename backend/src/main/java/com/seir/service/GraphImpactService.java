package com.seir.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.seir.dto.DependencyGraphDto;
import com.seir.dto.ImpactAnalysisDto;
import com.seir.exception.ResourceNotFoundException;
import com.seir.model.AnalysisJob;
import com.seir.model.ChangeType;
import com.seir.model.ComponentDependency;
import com.seir.model.EdgeType;
import com.seir.model.EvidenceRecord;
import com.seir.model.EvidenceSource;
import com.seir.model.EvidenceStatus;
import com.seir.model.ImpactRelationship;
import com.seir.model.RiskLevel;
import com.seir.model.SoftwareComponent;
import com.seir.repository.AnalysisJobRepository;
import com.seir.repository.ComponentDependencyRepository;
import com.seir.repository.EvidenceRecordRepository;
import com.seir.repository.SoftwareComponentRepository;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GraphImpactService {

    private final RepositoryService repositoryService;
    private final AnalysisJobRepository analysisJobRepository;
    private final SoftwareComponentRepository componentRepository;
    private final ComponentDependencyRepository dependencyRepository;
    private final EvidenceRecordRepository evidenceRecordRepository;
    private final ComponentDependencyService componentDependencyService;
    private final JsonCodec jsonCodec;

    @Transactional(readOnly = true)
    public DependencyGraphDto getDependencyGraphForRepository(String repositoryIdentifier) {
        var repository = repositoryService.findRepositoryEntity(repositoryIdentifier);
        Optional<AnalysisJob> jobOpt = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier);
        if (jobOpt.isEmpty()) {
            return new DependencyGraphDto(
                    null,
                    repository.getId(),
                    List.of(),
                    List.of(),
                    List.of(),
                    new DependencyGraphDto.GraphMetricsDto(0, 0, 0, 0)
            );
        }
        return getDependencyGraphForAnalysis(jobOpt.get().getId());
    }

    @Transactional(readOnly = true)
    public DependencyGraphDto getDependencyGraphForAnalysis(Long analysisJobId) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId));
        List<SoftwareComponent> components = componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(analysisJobId);
        List<ComponentDependency> dependencies = dependencyRepository.findByAnalysisJobIdWithComponents(analysisJobId);
        return buildGraphDto(job.getId(), job.getRepository().getId(), components, dependencies, null);
    }

    @Transactional(readOnly = true)
    public ImpactAnalysisDto analyzeImpactForRepository(
            String repositoryIdentifier,
            String componentId,
            ChangeType changeType,
            Integer maxDepth
    ) {
        AnalysisJob job = repositoryService.findLatestCompletedAnalysis(repositoryIdentifier)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No completed analysis found for repository: " + repositoryIdentifier));
        return analyzeImpactForAnalysis(job.getId(), componentId, changeType, maxDepth);
    }

    @Transactional(readOnly = true)
    public ImpactAnalysisDto analyzeImpactForAnalysis(
            Long analysisJobId,
            String componentId,
            ChangeType changeType,
            Integer maxDepth
    ) {
        AnalysisJob job = analysisJobRepository.findById(analysisJobId)
                .orElseThrow(() -> new ResourceNotFoundException("Analysis job not found with id: " + analysisJobId));

        SoftwareComponent target = componentDependencyService.resolveComponent(analysisJobId, componentId);
        List<SoftwareComponent> components = componentRepository.findByAnalysisJobIdOrderByComponentKeyAsc(analysisJobId);
        List<ComponentDependency> dependencies = dependencyRepository.findByAnalysisJobIdWithComponents(analysisJobId);
        List<EvidenceRecord> targetEvidence = evidenceRecordRepository
                .findByAnalysisJobIdAndComponentKey(analysisJobId, target.getComponentKey());

        Map<String, SoftwareComponent> componentByKey = new HashMap<>();
        for (SoftwareComponent c : components) {
            componentByKey.put(c.getComponentKey(), c);
        }

        // Build reverse adjacency list: target -> list of incoming dependencies (source depends on target)
        Map<String, List<ComponentDependency>> incomingByTarget = new HashMap<>();
        for (ComponentDependency dep : dependencies) {
            if (dep.getEdgeType() == EdgeType.CO_CHANGE) {
                continue;
            }
            incomingByTarget.computeIfAbsent(dep.getTargetComponent().getComponentKey(), k -> new ArrayList<>())
                    .add(dep);
        }

        // Reverse BFS from target, cycle-safe via `depth` map
        String targetKey = target.getComponentKey();
        Map<String, Integer> depth = new HashMap<>();
        Map<String, String> nextHopToTarget = new HashMap<>();
        Map<String, List<ComponentDependency>> directEdgesByDependent = new HashMap<>();
        depth.put(targetKey, 0);

        Deque<String> queue = new ArrayDeque<>();
        queue.add(targetKey);

        while (!queue.isEmpty()) {
            String current = queue.poll();
            int currentDepth = depth.get(current);
            if (maxDepth != null && currentDepth >= maxDepth) {
                continue;
            }
            List<ComponentDependency> incoming = new ArrayList<>(incomingByTarget.getOrDefault(current, List.of()));
            incoming.sort(Comparator.comparing(d -> d.getSourceComponent().getComponentKey()));

            for (ComponentDependency dep : incoming) {
                String dependentKey = dep.getSourceComponent().getComponentKey();
                if (current.equals(targetKey)) {
                    directEdgesByDependent.computeIfAbsent(dependentKey, k -> new ArrayList<>()).add(dep);
                }
                if (!depth.containsKey(dependentKey)) {
                    depth.put(dependentKey, currentDepth + 1);
                    nextHopToTarget.put(dependentKey, current);
                    queue.add(dependentKey);
                }
            }
        }

        Map<String, List<String>> dependentsByDepth = new TreeMap<>();
        Map<String, List<String>> impactPaths = new TreeMap<>();
        List<ImpactAnalysisDto.AffectedComponentDto> affected = new ArrayList<>();

        int directCount = 0;
        int indirectCount = 0;
        int configRefEdgeCount = 0;

        List<String> affectedKeys = depth.keySet().stream()
                .filter(k -> !k.equals(targetKey))
                .sorted()
                .toList();

        for (String key : affectedKeys) {
            int d = depth.get(key);
            dependentsByDepth.computeIfAbsent(String.valueOf(d), k -> new ArrayList<>()).add(key);

            List<String> path = new ArrayList<>();
            String cursor = key;
            path.add(cursor);
            while (!cursor.equals(targetKey) && nextHopToTarget.containsKey(cursor)) {
                cursor = nextHopToTarget.get(cursor);
                path.add(cursor);
            }
            impactPaths.put(key, path);

            SoftwareComponent comp = componentByKey.get(key);
            List<ComponentDependency> directEdges = directEdgesByDependent.getOrDefault(key, List.of());
            boolean isConfigRef = d == 1 && !directEdges.isEmpty()
                    && directEdges.stream().allMatch(e -> e.getEdgeType() == EdgeType.CONFIG_REF);
            boolean hasConfigRef = d == 1 && directEdges.stream().anyMatch(e -> e.getEdgeType() == EdgeType.CONFIG_REF);

            ImpactRelationship relationship;
            if (isConfigRef) {
                relationship = ImpactRelationship.CONFIGURATION_REFERENCE;
            } else if (d == 1) {
                relationship = ImpactRelationship.DIRECT_DEPENDENCY;
                directCount++;
            } else {
                relationship = ImpactRelationship.INDIRECT_DEPENDENCY;
                indirectCount++;
            }
            if (hasConfigRef) {
                configRefEdgeCount++;
            }

            List<String> evidenceIds = new ArrayList<>();
            for (ComponentDependency dep : directEdges) {
                evidenceIds.addAll(jsonCodec.fromJson(dep.getEvidenceIdsJson(), new TypeReference<>() {}, List.of()));
            }

            RiskLevel impactLevel = computeAffectedImpactLevel(d, relationship, changeType);
            affected.add(new ImpactAnalysisDto.AffectedComponentDto(
                    key,
                    comp != null ? comp.getSimpleName() : key,
                    relationship,
                    d,
                    impactLevel,
                    path,
                    evidenceIds.stream().distinct().toList()
            ));
        }

        // Include configuration evidence items for the target (e.g., config_reference items from seir-evidence)
        int configEvidenceCount = (int) targetEvidence.stream()
                .filter(e -> e.getSource() == EvidenceSource.CONFIG
                        && "config_reference".equals(e.getEvidenceType())
                        && e.getAvailability() == EvidenceStatus.AVAILABLE)
                .count();
        int totalConfigRefs = Math.max(configRefEdgeCount, configEvidenceCount);

        List<String> extRefs = jsonCodec.fromJson(target.getExternalReferencesJson(), new TypeReference<>() {}, List.of());
        int externalEvidenceCount = (int) targetEvidence.stream()
                .filter(e -> e.getSource() == EvidenceSource.EXTERNAL && e.getAvailability() == EvidenceStatus.AVAILABLE)
                .count();
        int totalExternalRefs = Math.max(extRefs.size(), externalEvidenceCount);

        List<List<String>> allCycles = detectCycles(components, dependencies);
        List<String> targetCycle = allCycles.stream()
                .filter(cycle -> cycle.contains(targetKey))
                .findFirst()
                .orElse(List.of());

        int maxObservedDepth = depth.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        Set<String> subgraphNodes = new HashSet<>(depth.keySet());
        DependencyGraphDto subgraph = buildGraphDto(
                job.getId(), job.getRepository().getId(), components, dependencies, subgraphNodes
        );

        affected.sort(Comparator
                .comparingInt(ImpactAnalysisDto.AffectedComponentDto::depth)
                .thenComparing(ImpactAnalysisDto.AffectedComponentDto::componentId));

        return new ImpactAnalysisDto(
                targetKey,
                target.getSimpleName(),
                changeType,
                directCount,
                indirectCount,
                totalConfigRefs,
                totalExternalRefs,
                maxObservedDepth,
                !targetCycle.isEmpty(),
                targetCycle,
                dependentsByDepth,
                impactPaths,
                affected,
                subgraph
        );
    }

    private RiskLevel computeAffectedImpactLevel(int depth, ImpactRelationship relationship, ChangeType changeType) {
        if (relationship == ImpactRelationship.CONFIGURATION_REFERENCE) {
            return changeType == ChangeType.REMOVE ? RiskLevel.HIGH : RiskLevel.MEDIUM;
        }
        if (depth == 1) {
            return (changeType == ChangeType.REMOVE || changeType == ChangeType.API_CHANGE)
                    ? RiskLevel.HIGH
                    : RiskLevel.MEDIUM;
        }
        if (depth == 2) {
            return RiskLevel.MEDIUM;
        }
        return RiskLevel.LOW;
    }

    private DependencyGraphDto buildGraphDto(
            Long analysisJobId,
            Long repositoryId,
            List<SoftwareComponent> components,
            List<ComponentDependency> dependencies,
            Set<String> keepKeys
    ) {
        List<SoftwareComponent> filteredComponents = components.stream()
                .filter(c -> keepKeys == null || keepKeys.contains(c.getComponentKey()))
                .toList();

        List<ComponentDependency> filteredDependencies = dependencies.stream()
                .filter(d -> keepKeys == null
                        || (keepKeys.contains(d.getSourceComponent().getComponentKey())
                        && keepKeys.contains(d.getTargetComponent().getComponentKey())))
                .toList();

        List<DependencyGraphDto.GraphNodeDto> nodes = filteredComponents.stream()
                .map(c -> new DependencyGraphDto.GraphNodeDto(
                        c.getComponentKey(),
                        c.getSimpleName(),
                        c.getComponentType().toFrontendType(),
                        c.getKind().name(),
                        c.getPackageName(),
                        c.getFilePath(),
                        c.isTest(),
                        c.getBaselineRiskLevel(),
                        c.getDependencyCount(),
                        c.getDependentCount(),
                        jsonCodec.fromJson(c.getAnnotationsJson(), new TypeReference<>() {}, List.of())
                ))
                .toList();

        List<DependencyGraphDto.GraphEdgeDto> edges = filteredDependencies.stream()
                .map(d -> new DependencyGraphDto.GraphEdgeDto(
                        d.getSourceComponent().getComponentKey() + "->"
                                + d.getTargetComponent().getComponentKey() + ":" + d.getEdgeType().name(),
                        d.getSourceComponent().getComponentKey(),
                        d.getTargetComponent().getComponentKey(),
                        d.getEdgeType().toFrontendKind(),
                        d.getEdgeType(),
                        d.getWeight(),
                        jsonCodec.fromJson(d.getRelationshipKindsJson(), new TypeReference<>() {}, Map.of()),
                        jsonCodec.fromJson(d.getEvidenceIdsJson(), new TypeReference<>() {}, List.of())
                ))
                .toList();

        List<List<String>> cycles = detectCycles(filteredComponents, filteredDependencies);
        int configRefCount = (int) edges.stream().filter(e -> e.edgeType() == EdgeType.CONFIG_REF).count();

        return new DependencyGraphDto(
                analysisJobId,
                repositoryId,
                nodes,
                edges,
                cycles,
                new DependencyGraphDto.GraphMetricsDto(nodes.size(), edges.size(), configRefCount, cycles.size())
        );
    }

    /** Tarjan's SCC algorithm to detect mutual dependency cycles of size >= 2. */
    public List<List<String>> detectCycles(
            List<SoftwareComponent> components,
            List<ComponentDependency> dependencies
    ) {
        Map<String, List<String>> adj = new LinkedHashMap<>();
        for (SoftwareComponent c : components) {
            adj.put(c.getComponentKey(), new ArrayList<>());
        }
        for (ComponentDependency d : dependencies) {
            if (d.getEdgeType() == EdgeType.ENCLOSED_BY || d.getEdgeType() == EdgeType.CO_CHANGE) {
                continue;
            }
            String src = d.getSourceComponent().getComponentKey();
            String tgt = d.getTargetComponent().getComponentKey();
            if (adj.containsKey(src) && adj.containsKey(tgt)) {
                adj.get(src).add(tgt);
            }
        }

        Map<String, Integer> index = new HashMap<>();
        Map<String, Integer> lowlink = new HashMap<>();
        Set<String> onStack = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        List<List<String>> sccs = new ArrayList<>();
        int[] currentIndex = {0};

        for (String v : adj.keySet()) {
            if (!index.containsKey(v)) {
                strongConnect(v, adj, index, lowlink, onStack, stack, sccs, currentIndex);
            }
        }

        sccs.sort(Comparator.<List<String>>comparingInt(List::size).reversed()
                .thenComparing(c -> c.get(0)));
        return sccs;
    }

    private void strongConnect(
            String v,
            Map<String, List<String>> adj,
            Map<String, Integer> index,
            Map<String, Integer> lowlink,
            Set<String> onStack,
            Deque<String> stack,
            List<List<String>> sccs,
            int[] currentIndex
    ) {
        index.put(v, currentIndex[0]);
        lowlink.put(v, currentIndex[0]);
        currentIndex[0]++;
        stack.push(v);
        onStack.add(v);

        for (String w : adj.getOrDefault(v, List.of())) {
            if (!index.containsKey(w)) {
                strongConnect(w, adj, index, lowlink, onStack, stack, sccs, currentIndex);
                lowlink.put(v, Math.min(lowlink.get(v), lowlink.get(w)));
            } else if (onStack.contains(w)) {
                lowlink.put(v, Math.min(lowlink.get(v), index.get(w)));
            }
        }

        if (lowlink.get(v).equals(index.get(v))) {
            List<String> component = new ArrayList<>();
            String w;
            do {
                w = stack.pop();
                onStack.remove(w);
                component.add(w);
            } while (!w.equals(v));

            if (component.size() > 1) {
                Collections.sort(component);
                sccs.add(component);
            }
        }
    }
}
