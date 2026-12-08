package com.seir.dto;

import com.seir.integration.contract.ContractDependencyEdgeDto;
import com.seir.integration.contract.ContractEvidenceItemDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;

public record EvidenceIngestRequest(
        @NotNull(message = "Evidence items list is required")
        @Valid
        List<ContractEvidenceItemDto> evidence,
        @Valid
        List<ContractDependencyEdgeDto> edges,
        String snapshotSha
) {
}
