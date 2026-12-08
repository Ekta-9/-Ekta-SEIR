package com.seir.controller;

import com.seir.dto.AnalysisRequest;
import com.seir.dto.AnalysisResponse;
import com.seir.service.AnalysisService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/analyses")
@RequiredArgsConstructor
@Tag(name = "Analyses", description = "Analysis job lifecycle management")
public class AnalysisController {

    private final AnalysisService analysisService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an analysis job (optionally executing immediately when execute=true)")
    public AnalysisResponse createAnalysis(@Valid @RequestBody AnalysisRequest request) {
        return analysisService.createAnalysis(request);
    }

    @GetMapping
    @Operation(summary = "List analysis jobs, optionally filtered by repositoryId")
    public List<AnalysisResponse> listAnalyses(@RequestParam(required = false) String repositoryId) {
        return analysisService.listAnalyses(repositoryId);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get analysis job status and stage details")
    public AnalysisResponse getAnalysis(@PathVariable Long id) {
        return analysisService.getAnalysis(id);
    }

    @PostMapping("/{id}/start")
    @Operation(summary = "Start or retry an analysis job")
    public AnalysisResponse startAnalysis(
            @PathVariable Long id,
            @RequestParam(defaultValue = "false") boolean async
    ) {
        return analysisService.startAnalysis(id, async);
    }

    @PostMapping("/{id}/complete")
    @Operation(summary = "Mark a manually ingested analysis job as COMPLETED")
    public AnalysisResponse completeAnalysis(@PathVariable Long id) {
        return analysisService.completeManualAnalysis(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete an analysis job")
    public void deleteAnalysis(@PathVariable Long id) {
        analysisService.deleteAnalysis(id);
    }
}
