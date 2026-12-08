package com.seir.controller;

import com.seir.dto.RepositoryRequest;
import com.seir.dto.RepositoryResponse;
import com.seir.dto.RepositoryUpdateRequest;
import com.seir.service.RepositoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/repositories")
@RequiredArgsConstructor
@Tag(name = "Repositories", description = "Repository registration, metadata, and lifecycle management")
public class RepositoryController {

    private final RepositoryService repositoryService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register a repository")
    public RepositoryResponse registerRepository(@Valid @RequestBody RepositoryRequest request) {
        return repositoryService.registerRepository(request);
    }

    @GetMapping
    @Operation(summary = "List all registered repositories")
    public List<RepositoryResponse> listRepositories() {
        return repositoryService.listRepositories();
    }

    @GetMapping("/{repositoryId}")
    @Operation(summary = "Get repository details by numeric ID, repoKey, or name")
    public RepositoryResponse getRepository(@PathVariable String repositoryId) {
        return repositoryService.getRepository(repositoryId);
    }

    @PutMapping("/{repositoryId}")
    @Operation(summary = "Update repository metadata")
    public RepositoryResponse updateRepository(
            @PathVariable String repositoryId,
            @Valid @RequestBody RepositoryUpdateRequest request
    ) {
        return repositoryService.updateRepository(repositoryId, request);
    }

    @DeleteMapping("/{repositoryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a repository and all associated analysis data")
    public void deleteRepository(@PathVariable String repositoryId) {
        repositoryService.deleteRepository(repositoryId);
    }
}
