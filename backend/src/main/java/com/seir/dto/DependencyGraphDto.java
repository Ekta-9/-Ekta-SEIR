package com.seir.dto;

import com.seir.model.EdgeType;
import com.seir.model.RiskLevel;
import java.util.List;
import java.util.Map;

public record DependencyGraphDto(
        Long analysisId,
        Long repositoryId,
        List<GraphNodeDto> nodes,
        List<GraphEdgeDto> edges,
        List<List<String>> cycles,
        GraphMetricsDto metrics
) {
    public record GraphNodeDto(
            String id,
            String label,
            String type,
            String kind,
            String packageName,
            String filePath,
            boolean isTest,
            RiskLevel riskLevel,
            int dependencyCount,
            int dependentCount,
            List<String> annotations
    ) {
    }

    public record GraphEdgeDto(
            String id,
            String source,
            String target,
            String kind,
            EdgeType edgeType,
            int weight,
            Map<String, Integer> relationshipKinds,
            List<String> evidenceIds
    ) {
    }

    public record GraphMetricsDto(
            int nodeCount,
            int edgeCount,
            int configReferenceCount,
            int cycleCount
    ) {
    }
}
