package com.seir.dto;

import com.seir.model.EvidenceStatus;
import java.time.Instant;

public record EvidenceCoverageDto(
        String source,
        EvidenceStatus status,
        String detail
) {
}
