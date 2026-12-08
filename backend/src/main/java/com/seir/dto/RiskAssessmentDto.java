package com.seir.dto;

import com.seir.model.ChangeType;
import com.seir.model.RiskFactorKind;
import com.seir.model.RiskLevel;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record RiskAssessmentDto(
        String id,
        String componentId,
        ChangeType changeType,
        RiskLevel level,
        double confidence,
        Instant assessedAt,
        Map<String, Double> classScores,
        boolean isCalibrated,
        List<TopFeatureDto> topFeatures,
        List<RiskFactorDto> factors,
        RecommendationDto recommendation,
        String modelVersion,
        String featureSpecVersion
) {
    public record TopFeatureDto(
            String feature,
            Object value,
            double contribution
    ) {
    }

    public record RiskFactorDto(
            String id,
            RiskFactorKind kind,
            RiskLevel level,
            String summary,
            List<String> evidenceIds
    ) {
    }

    public record RecommendationDto(
            String summary,
            String reasoning,
            String uncertainty,
            List<String> suggestedInvestigation
    ) {
    }
}
