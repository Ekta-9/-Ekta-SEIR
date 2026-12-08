package com.seir.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(
        name = "risk_assessments",
        indexes = {
                @Index(name = "idx_risk_job_component", columnList = "analysis_job_id,component_db_id"),
                @Index(name = "idx_risk_assessed_at", columnList = "assessed_at")
        }
)
@Getter
@Setter
public class RiskAssessmentRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "assessment_key", nullable = false, length = 128, unique = true)
    private String assessmentKey;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_job_id", nullable = false)
    private AnalysisJob analysisJob;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "component_db_id", nullable = false)
    private SoftwareComponent component;

    @Enumerated(EnumType.STRING)
    @Column(name = "change_type", nullable = false, length = 32)
    private ChangeType changeType;

    @Enumerated(EnumType.STRING)
    @Column(name = "risk_level", nullable = false, length = 16)
    private RiskLevel riskLevel;

    @Column(nullable = false)
    private double confidence;

    @Column(name = "class_scores_json", columnDefinition = "TEXT")
    private String classScoresJson;

    @Column(name = "is_calibrated", nullable = false)
    private boolean calibrated = false;

    @Column(name = "top_features_json", columnDefinition = "TEXT")
    private String topFeaturesJson;

    @Column(name = "factors_json", columnDefinition = "TEXT")
    private String factorsJson;

    @Column(name = "recommendation_json", columnDefinition = "TEXT")
    private String recommendationJson;

    @Column(name = "model_version", nullable = false, length = 128)
    private String modelVersion;

    @Column(name = "feature_spec_version", length = 64)
    private String featureSpecVersion;

    @Column(name = "assessed_at", nullable = false)
    private Instant assessedAt;

    @PrePersist
    void prePersist() {
        if (assessedAt == null) {
            assessedAt = Instant.now();
        }
    }
}
