package com.seir.controller;

import com.seir.dto.ComponentCreateRequest;
import com.seir.dto.ComponentDto;
import com.seir.dto.DependencyCreateRequest;
import com.seir.dto.DependencyDto;
import com.seir.dto.DependencyGraphDto;
import com.seir.dto.EvidenceDto;
import com.seir.dto.EvidenceIngestRequest;
import com.seir.dto.ImpactAnalysisDto;
import com.seir.dto.ImpactAnalysisRequest;
import com.seir.dto.RiskAssessmentDto;
import com.seir.dto.RiskAssessmentRequest;
import com.seir.dto.RiskAssessmentSummaryDto;
import com.seir.dto.RiskIngestRequest;
import com.seir.dto.StaticIngestRequest;
import com.seir.model.ChangeType;
import com.seir.service.ComponentDependencyService;
import com.seir.service.EvidenceService;
import com.seir.service.GraphImpactService;
import com.seir.service.RiskAssessmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/analyses/{analysisId}")
@RequiredArgsConstructor
@Tag(name = "Analysis Artifacts & Ingestion", description = "Per-analysis components, dependencies, evidence, impact, risk, and module ingestion endpoints")
public class AnalysisArtifactsController {

    private final ComponentDependencyService componentDependencyService;
    private final GraphImpactService graphImpactService;
    private final EvidenceService evidenceService;
    private final RiskAssessmentService riskAssessmentService;

    @GetMapping("/components")
    @Operation(summary = "List components belonging to an analysis job")
    public List<ComponentDto> listComponents(
            @PathVariable Long analysisId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String riskLevel,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "true") boolean includeTests
    ) {
        return componentDependencyService.listComponentsForAnalysis(analysisId, type, riskLevel, search, includeTests);
    }

    @PostMapping("/components")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register a component in an analysis job")
    public ComponentDto addComponent(
            @PathVariable Long analysisId,
            @Valid @RequestBody ComponentCreateRequest request
    ) {
        return componentDependencyService.addComponent(analysisId, request);
    }

    @GetMapping("/dependencies")
    @Operation(summary = "List dependencies belonging to an analysis job")
    public List<DependencyDto> listDependencies(@PathVariable Long analysisId) {
        return componentDependencyService.listDependenciesForAnalysis(analysisId);
    }

    @PostMapping("/dependencies")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a validated dependency relationship to an analysis job")
    public DependencyDto addDependency(
            @PathVariable Long analysisId,
            @Valid @RequestBody DependencyCreateRequest request
    ) {
        return componentDependencyService.addDependency(analysisId, request);
    }

    @GetMapping("/graph")
    @Operation(summary = "Get the dependency graph for a specific analysis job")
    public DependencyGraphDto getGraph(@PathVariable Long analysisId) {
        return graphImpactService.getDependencyGraphForAnalysis(analysisId);
    }

    @GetMapping("/evidence")
    @Operation(summary = "List evidence items for a specific analysis job")
    public List<EvidenceDto> listEvidence(
            @PathVariable Long analysisId,
            @RequestParam(required = false) String componentId,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String status
    ) {
        return evidenceService.listEvidenceForAnalysis(analysisId, componentId, source, status);
    }

    @GetMapping("/impact")
    @Operation(summary = "Run impact analysis on a component within an analysis job")
    public ImpactAnalysisDto getImpact(
            @PathVariable Long analysisId,
            @RequestParam String componentId,
            @RequestParam(defaultValue = "MODIFY") String changeType,
            @RequestParam(required = false) Integer maxDepth
    ) {
        return graphImpactService.analyzeImpactForAnalysis(
                analysisId, componentId, ChangeType.fromString(changeType), maxDepth
        );
    }

    @PostMapping("/impact")
    @Operation(summary = "Run impact analysis on a component within an analysis job")
    public ImpactAnalysisDto postImpact(
            @PathVariable Long analysisId,
            @Valid @RequestBody ImpactAnalysisRequest request
    ) {
        return graphImpactService.analyzeImpactForAnalysis(
                analysisId, request.componentId(), ChangeType.fromString(request.changeType()), request.maxDepth()
        );
    }

    @GetMapping("/risk-assessments")
    @Operation(summary = "List risk assessments for an analysis job")
    public List<RiskAssessmentSummaryDto> listRiskAssessments(
            @PathVariable Long analysisId,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return riskAssessmentService.listAssessmentsForAnalysis(analysisId, limit);
    }

    @PostMapping("/risk-assessments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Compute and persist a risk assessment within an analysis job")
    public RiskAssessmentDto assessRisk(
            @PathVariable Long analysisId,
            @Valid @RequestBody RiskAssessmentRequest request
    ) {
        return riskAssessmentService.assessComponentRisk(
                analysisId, request.componentId(), ChangeType.fromString(request.changeType())
        );
    }

    @PostMapping("/ingest/static")
    @Operation(summary = "Ingest static analysis output from seir-analysis or contracts format")
    public Map<String, Object> ingestStatic(
            @PathVariable Long analysisId,
            @Valid @RequestBody StaticIngestRequest request
    ) {
        componentDependencyService.ingestStaticAnalysis(analysisId, request);
        return Map.of("status", "INGESTED", "analysisId", analysisId);
    }

    @PostMapping("/ingest/evidence")
    @Operation(summary = "Ingest evidence items and edges from seir-evidence or runtime collectors")
    public List<EvidenceDto> ingestEvidence(
            @PathVariable Long analysisId,
            @Valid @RequestBody EvidenceIngestRequest request
    ) {
        return evidenceService.ingestEvidence(analysisId, request);
    }

    @PostMapping("/ingest/risk-assessments")
    @Operation(summary = "Ingest risk assessments and explanations from seir-risk")
    public List<RiskAssessmentDto> ingestRiskAssessments(
            @PathVariable Long analysisId,
            @Valid @RequestBody RiskIngestRequest request
    ) {
        return riskAssessmentService.ingestRiskAssessments(analysisId, request);
    }
}
