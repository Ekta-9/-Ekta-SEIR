package com.seir.dto;

import com.seir.model.EvidenceStatus;
import com.seir.model.RiskLevel;
import java.time.Instant;

public record EvidenceDto(
        String id,
        String evidenceId,
        String componentId,
        String source,
        String contractSource,
        String evidenceType,
        Object value,
        String unit,
        EvidenceStatus status,
        String title,
        String summary,
        RiskLevel severity,
        Instant timestamp,
        Instant asOf,
        Instant windowStart,
        Instant windowEnd,
        String extractionMethod,
        Object provenance
) {
}
