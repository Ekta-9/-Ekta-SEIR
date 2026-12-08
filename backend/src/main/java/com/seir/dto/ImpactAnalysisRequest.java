package com.seir.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record ImpactAnalysisRequest(
        @NotBlank(message = "Component ID is required")
        String componentId,
        String changeType,
        @Min(1)
        Integer maxDepth
) {
}
