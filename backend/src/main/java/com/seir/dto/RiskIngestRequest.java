package com.seir.dto;

import com.seir.integration.contract.ContractExplanationDto;
import com.seir.integration.contract.ContractRiskAssessmentDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;

public record RiskIngestRequest(
        @NotEmpty(message = "At least one risk assessment is required")
        @Valid
        List<ContractRiskAssessmentDto> assessments,
        @Valid
        List<ContractExplanationDto> explanations
) {
}
