package com.seir.integration.contract;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ContractRiskAssessmentDto(
        @JsonProperty("repo_id") @JsonAlias("repoId") String repoId,
        @NotBlank @JsonProperty("component_id") @JsonAlias("componentId") String componentId,
        @NotBlank String action,
        @NotBlank @JsonProperty("risk_class") @JsonAlias("riskClass") String riskClass,
        @NotNull @JsonProperty("class_scores") @JsonAlias("classScores") Map<String, Double> classScores,
        @JsonProperty("is_calibrated") @JsonAlias("isCalibrated") boolean isCalibrated,
        @JsonProperty("top_features") @JsonAlias("topFeatures") List<FeatureContributionDto> topFeatures,
        @NotBlank @JsonProperty("model_version") @JsonAlias("modelVersion") String modelVersion,
        @JsonProperty("feature_spec_version") @JsonAlias("featureSpecVersion") String featureSpecVersion
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FeatureContributionDto(
            String feature,
            Object value,
            double contribution
    ) {
    }
}
