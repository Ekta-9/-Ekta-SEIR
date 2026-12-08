package com.seir.dto;

import com.seir.model.ChangeType;
import com.seir.model.RiskLevel;
import java.time.Instant;

public record RiskAssessmentSummaryDto(
        String id,
        String componentId,
        ChangeType changeType,
        RiskLevel level,
        double confidence,
        Instant assessedAt,
        String modelVersion
) {
}
