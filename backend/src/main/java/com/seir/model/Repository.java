package com.seir.model;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(
        name = "repositories",
        indexes = {
                @Index(name = "idx_repositories_url", columnList = "url", unique = true),
                @Index(name = "idx_repositories_repo_key", columnList = "repo_key", unique = true)
        }
)
@Getter
@Setter
public class Repository {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 2048, unique = true)
    private String url;

    @Column(name = "repo_key", length = 255, unique = true)
    private String repoKey;

    @Column(length = 255)
    private String name;

    @Column(name = "default_branch", length = 128)
    private String defaultBranch = "main";

    @Column(name = "local_path", length = 2048)
    private String localPath;

    @Column(name = "last_analyzed_at")
    private Instant lastAnalyzedAt;

    @Column(name = "commit_count", nullable = false)
    private Integer commitCount = 0;

    @Column(name = "contributor_count", nullable = false)
    private Integer contributorCount = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "repository")
    private List<AnalysisJob> analysisJobs = new ArrayList<>();

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
        if (defaultBranch == null || defaultBranch.isBlank()) {
            defaultBranch = "main";
        }
        if (commitCount == null) {
            commitCount = 0;
        }
        if (contributorCount == null) {
            contributorCount = 0;
        }
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }
}
