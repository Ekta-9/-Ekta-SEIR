package com.seir.dto;

import com.seir.model.EdgeType;
import java.util.List;
import java.util.Map;

public record DependencyDto(
        String id,
        String sourceId,
        String targetId,
        String kind,
        EdgeType edgeType,
        int weight,
        Map<String, Integer> relationshipKinds,
        List<String> evidenceIds
) {
}
