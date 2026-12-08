package com.seir.dto;

import jakarta.validation.constraints.NotBlank;

public record RiskAssessmentRequest(
        @NotBlank(message = "Component ID is required")
        String componentId,
        String changeType
) {
}
