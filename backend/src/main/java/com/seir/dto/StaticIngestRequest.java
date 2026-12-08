package com.seir.dto;

import com.seir.integration.contract.ContractComponentDto;
import com.seir.integration.contract.ContractDependencyEdgeDto;
import com.seir.integration.contract.SeirAnalysisComponentMetric;
import com.seir.integration.contract.SeirAnalysisScanPayload;
import jakarta.validation.Valid;
import java.util.List;

public record StaticIngestRequest(
        @Valid SeirAnalysisScanPayload scan,
        @Valid List<SeirAnalysisComponentMetric> metrics,
        @Valid List<ContractComponentDto> components,
        @Valid List<ContractDependencyEdgeDto> edges,
        String snapshotSha
) {
}
