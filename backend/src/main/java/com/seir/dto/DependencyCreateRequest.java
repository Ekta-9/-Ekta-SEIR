package com.seir.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;

public record DependencyCreateRequest(
        @NotBlank(message = "Source component ID is required")
        String sourceId,
        @NotBlank(message = "Target component ID is required")
        String targetId,
        @NotBlank(message = "Dependency kind/edgeType is required")
        String edgeType,
        @Min(1)
        Integer weight,
        Map<String, Integer> relationshipKinds,
        List<String> evidenceIds
) {
}
