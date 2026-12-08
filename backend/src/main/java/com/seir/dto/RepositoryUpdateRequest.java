package com.seir.dto;

import jakarta.validation.constraints.Size;

public record RepositoryUpdateRequest(
        @Size(max = 255, message = "Repository name must be at most 255 characters")
        String name,
        @Size(max = 128, message = "Branch must be at most 128 characters")
        String branch,
        @Size(max = 2048, message = "Local path must be at most 2048 characters")
        String localPath
) {
}
