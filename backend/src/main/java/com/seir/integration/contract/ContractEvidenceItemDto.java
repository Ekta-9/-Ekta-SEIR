package com.seir.integration.contract;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ContractEvidenceItemDto(
        @JsonProperty("evidence_id") @JsonAlias("evidenceId") String evidenceId,
        @JsonProperty("schema_version") @JsonAlias("schemaVersion") String schemaVersion,
        @JsonProperty("repo_id") @JsonAlias("repoId") String repoId,
        String snapshot,
        @NotBlank @JsonProperty("component_id") @JsonAlias("componentId") String componentId,
        @NotBlank String source,
        @NotBlank @JsonProperty("evidence_type") @JsonAlias("evidenceType") String evidenceType,
        Object value,
        String unit,
        @NotBlank String availability,
        @NotNull @JsonProperty("as_of") @JsonAlias("asOf") Instant asOf,
        TimeWindowDto window,
        ProvenanceDto provenance,
        @NotBlank @JsonProperty("extraction_method") @JsonAlias("extractionMethod") String extractionMethod
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TimeWindowDto(
            Instant start,
            Instant end
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FileLocationDto(
            String path,
            Integer line
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProvenanceDto(
            List<String> commits,
            List<FileLocationDto> files,
            @JsonProperty("trace_ids") @JsonAlias("traceIds") List<String> traceIds,
            String note
    ) {
    }
}
