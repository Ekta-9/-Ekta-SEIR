package com.seir.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RepositoryRequest(
        @NotBlank(message = "Repository URL is required")
        @Size(max = 2048, message = "Repository URL must be at most 2048 characters")
        @Pattern(regexp = "^https?://.+", message = "Repository URL must start with http:// or https://")
        String url,
        @Size(max = 255, message = "Repository name must be at most 255 characters")
        String name,
        @Size(max = 128, message = "Branch must be at most 128 characters")
        String branch,
        @Size(max = 255, message = "Repository key must be at most 255 characters")
        String repoKey,
        @Size(max = 2048, message = "Local path must be at most 2048 characters")
        String localPath
) {
    public RepositoryRequest(String url) {
        this(url, null, null, null, null);
    }
}
