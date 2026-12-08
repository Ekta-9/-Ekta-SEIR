package com.seir.integration.contract;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ContractExplanationDto(
        @NotBlank @JsonProperty("component_id") @JsonAlias("componentId") String componentId,
        @NotBlank String action,
        @NotBlank String summary,
        List<GroundedClaimDto> claims,
        List<GroundedClaimDto> uncertainties,
        @NotBlank String recommendation,
        List<String> checklist,
        String generator,
        boolean validated
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GroundedClaimDto(
            String text,
            @JsonProperty("evidence_ids") @JsonAlias("evidenceIds") List<String> evidenceIds
    ) {
    }
}
