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
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(
        name = "evidence_items",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_evidence_job_eid",
                columnNames = {"analysis_job_id", "evidence_id"}
        ),
        indexes = {
                @Index(name = "idx_evidence_job", columnList = "analysis_job_id"),
                @Index(name = "idx_evidence_component", columnList = "component_db_id"),
                @Index(name = "idx_evidence_source", columnList = "source")
        }
)
@Getter
@Setter
public class EvidenceRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "evidence_id", nullable = false, length = 64)
    private String evidenceId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_job_id", nullable = false)
    private AnalysisJob analysisJob;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "component_db_id", nullable = false)
    private SoftwareComponent component;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private EvidenceSource source;

    @Column(name = "evidence_type", nullable = false, length = 100)
    private String evidenceType;

    @Column(name = "value_text", length = 512)
    private String valueText;

    @Column(name = "numeric_value")
    private Double numericValue;

    @Column(length = 64)
    private String unit;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private EvidenceStatus availability;

    @Column(name = "as_of", nullable = false)
    private Instant asOf;

    @Column(name = "window_start")
    private Instant windowStart;

    @Column(name = "window_end")
    private Instant windowEnd;

    @Column(name = "provenance_json", columnDefinition = "TEXT")
    private String provenanceJson;

    @Column(name = "extraction_method", nullable = false, length = 128)
    private String extractionMethod;

    @Column(length = 255)
    private String title;

    @Column(length = 1000)
    private String summary;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private RiskLevel severity;
}
