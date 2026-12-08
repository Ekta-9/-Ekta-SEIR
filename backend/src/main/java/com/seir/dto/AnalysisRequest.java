package com.seir.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record AnalysisRequest(
        @NotNull(message = "Repository ID is required")
        @Positive(message = "Repository ID must be positive")
        Long repositoryId,
        @Size(max = 128, message = "Branch must be at most 128 characters")
        String branch,
        @Size(max = 64, message = "Snapshot SHA must be at most 64 characters")
        String snapshotSha,
        Boolean execute
) {
    public AnalysisRequest(Long repositoryId) {
        this(repositoryId, null, null, false);
    }
}
