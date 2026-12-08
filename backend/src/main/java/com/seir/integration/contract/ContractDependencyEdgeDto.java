package com.seir.integration.contract;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ContractDependencyEdgeDto(
        @JsonProperty("repo_id") @JsonAlias("repoId") String repoId,
        String snapshot,
        @NotBlank @JsonProperty("source_id") @JsonAlias("sourceId") String sourceId,
        @NotBlank @JsonProperty("target_id") @JsonAlias("targetId") String targetId,
        @NotBlank @JsonProperty("edge_type") @JsonAlias({"edgeType", "kind"}) String edgeType,
        @Min(1) Integer count,
        @JsonProperty("evidence_ids") @JsonAlias("evidenceIds") List<String> evidenceIds
) {
}
