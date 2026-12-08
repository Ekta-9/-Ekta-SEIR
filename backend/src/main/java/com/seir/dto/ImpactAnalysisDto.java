package com.seir.dto;

import com.seir.model.ChangeType;
import com.seir.model.ImpactRelationship;
import com.seir.model.RiskLevel;
import java.util.List;
import java.util.Map;

public record ImpactAnalysisDto(
        String componentId,
        String componentName,
        ChangeType changeType,
        int directlyAffected,
        int indirectlyAffected,
        int configurationReferences,
        int externalReferences,
        int maxDependencyDepth,
        boolean inCycle,
        List<String> cycleMembers,
        Map<String, List<String>> dependentsByDepth,
        Map<String, List<String>> impactPaths,
        List<AffectedComponentDto> affected,
        DependencyGraphDto subgraph
) {
    public record AffectedComponentDto(
            String componentId,
            String componentName,
            ImpactRelationship relationship,
            int depth,
            RiskLevel impactLevel,
            List<String> path,
            List<String> evidenceIds
    ) {
    }
}
