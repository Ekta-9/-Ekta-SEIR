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
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(
        name = "components",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_component_job_key",
                columnNames = {"analysis_job_id", "component_key"}
        ),
        indexes = {
                @Index(name = "idx_components_repo", columnList = "repository_id"),
                @Index(name = "idx_components_job", columnList = "analysis_job_id")
        }
)
@Getter
@Setter
public class SoftwareComponent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_job_id", nullable = false)
    private AnalysisJob analysisJob;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "repository_id", nullable = false)
    private Repository repository;

    @Column(name = "component_key", nullable = false, length = 512)
    private String componentKey;

    @Column(name = "simple_name", nullable = false, length = 255)
    private String simpleName;

    @Column(name = "package_name", nullable = false, length = 512)
    private String packageName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ComponentKind kind = ComponentKind.CLASS;

    @Enumerated(EnumType.STRING)
    @Column(name = "component_type", nullable = false, length = 32)
    private ComponentType componentType = ComponentType.COMPONENT;

    @Column(name = "file_path", nullable = false, length = 1024)
    private String filePath;

    @Column(name = "module_name", length = 255)
    private String moduleName;

    @Column(name = "is_test", nullable = false)
    private boolean test = false;

    private Integer loc;

    @Column(name = "method_count")
    private Integer methodCount;

    @Column(name = "annotations_json", columnDefinition = "TEXT")
    private String annotationsJson;

    @Column(name = "external_references_json", columnDefinition = "TEXT")
    private String externalReferencesJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "baseline_risk_level", nullable = false, length = 16)
    private RiskLevel baselineRiskLevel = RiskLevel.UNKNOWN;

    @Column(name = "dependency_count", nullable = false)
    private int dependencyCount = 0;

    @Column(name = "dependent_count", nullable = false)
    private int dependentCount = 0;

    @PrePersist
    void prePersist() {
        if (kind == null) {
            kind = ComponentKind.CLASS;
        }
        if (componentType == null) {
            componentType = ComponentType.COMPONENT;
        }
        if (baselineRiskLevel == null) {
            baselineRiskLevel = RiskLevel.UNKNOWN;
        }
        if (packageName == null) {
            packageName = "";
        }
    }
}
