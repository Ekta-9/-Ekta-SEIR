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
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(
        name = "dependencies",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_dependency_job_src_tgt_type",
                columnNames = {"analysis_job_id", "source_component_id", "target_component_id", "edge_type"}
        ),
        indexes = {
                @Index(name = "idx_dependencies_job", columnList = "analysis_job_id"),
                @Index(name = "idx_dependencies_source", columnList = "source_component_id"),
                @Index(name = "idx_dependencies_target", columnList = "target_component_id")
        }
)
@Getter
@Setter
public class ComponentDependency {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_job_id", nullable = false)
    private AnalysisJob analysisJob;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_component_id", nullable = false)
    private SoftwareComponent sourceComponent;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "target_component_id", nullable = false)
    private SoftwareComponent targetComponent;

    @Enumerated(EnumType.STRING)
    @Column(name = "edge_type", nullable = false, length = 32)
    private EdgeType edgeType;

    @Column(nullable = false)
    private int weight = 1;

    @Column(name = "relationship_kinds_json", columnDefinition = "TEXT")
    private String relationshipKindsJson;

    @Column(name = "evidence_ids_json", columnDefinition = "TEXT")
    private String evidenceIdsJson;

    @Column(name = "call_sites_json", columnDefinition = "TEXT")
    private String callSitesJson;
}
