package com.seir.dto;

import com.seir.model.Repository;
import java.time.Instant;
import java.util.List;

public record RepositoryResponse(
        Long id,
        String repoKey,
        String name,
        String url,
        String branch,
        String localPath,
        Instant lastAnalyzedAt,
        int commitCount,
        int contributorCount,
        List<EvidenceCoverageDto> evidenceCoverage,
        Instant createdAt,
        Instant updatedAt
) {

    public RepositoryResponse(Long id, String url, Instant createdAt) {
        this(id, null, null, url, "main", null, null, 0, 0, List.of(), createdAt, createdAt);
    }

    public static RepositoryResponse from(Repository repository, List<EvidenceCoverageDto> coverage) {
        return new RepositoryResponse(
                repository.getId(),
                repository.getRepoKey(),
                repository.getName(),
                repository.getUrl(),
                repository.getDefaultBranch(),
                repository.getLocalPath(),
                repository.getLastAnalyzedAt(),
                repository.getCommitCount() != null ? repository.getCommitCount() : 0,
                repository.getContributorCount() != null ? repository.getContributorCount() : 0,
                coverage != null ? coverage : List.of(),
                repository.getCreatedAt(),
                repository.getUpdatedAt()
        );
    }

    public static RepositoryResponse from(Repository repository) {
        return from(repository, List.of());
    }
}
