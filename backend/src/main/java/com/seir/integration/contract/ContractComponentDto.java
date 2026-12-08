package com.seir.integration.contract;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ContractComponentDto(
        @NotBlank @JsonProperty("component_id") @JsonAlias("componentId") String componentId,
        @JsonProperty("repo_id") @JsonAlias("repoId") String repoId,
        String snapshot,
        @JsonProperty("simple_name") @JsonAlias("simpleName") String simpleName,
        @JsonProperty("package") String packageName,
        String kind,
        @NotBlank @JsonProperty("file_path") @JsonAlias("filePath") String filePath,
        String module,
        @JsonProperty("is_test") @JsonAlias("isTest") Boolean isTest,
        Integer loc
) {
}
