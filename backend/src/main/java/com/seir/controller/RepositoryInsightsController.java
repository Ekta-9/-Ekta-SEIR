package com.seir.controller;

import com.seir.dto.AnalysisResponse;
import com.seir.dto.ComponentDto;
import com.seir.dto.DependencyDto;
import com.seir.dto.DependencyGraphDto;
import com.seir.dto.EvidenceCoverageDto;
import com.seir.dto.EvidenceDto;
import com.seir.dto.ImpactAnalysisDto;
import com.seir.dto.ImpactAnalysisRequest;
import com.seir.dto.RiskAssessmentDto;
import com.seir.dto.RiskAssessmentRequest;
import com.seir.dto.RiskAssessmentSummaryDto;
import com.seir.model.ChangeType;
import com.seir.service.AnalysisService;
import com.seir.service.ComponentDependencyService;
import com.seir.service.EvidenceService;
import com.seir.service.GraphImpactService;
import com.seir.service.RiskAssessmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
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
@RequestMapping("/api/repositories/{repositoryId}")
@RequiredArgsConstructor
@Tag(name = "Repository Analysis Results", description = "Components, dependencies, graph, evidence, impact, and risk APIs for a repository")
public class RepositoryInsightsController {

    private final AnalysisService analysisService;
    private final ComponentDependencyService componentDependencyService;
    private final GraphImpactService graphImpactService;
    private final EvidenceService evidenceService;
    private final RiskAssessmentService riskAssessmentService;

    @GetMapping("/analyses")
    @Operation(summary = "List analysis jobs for a repository")
    public List<AnalysisResponse> listRepositoryAnalyses(@PathVariable String repositoryId) {
        return analysisService.listAnalyses(repositoryId);
    }

    @GetMapping("/components")
    @Operation(summary = "List software components from the latest completed analysis")
    public List<ComponentDto> listComponents(
            @PathVariable String repositoryId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String riskLevel,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean includeTests
    ) {
        return componentDependencyService.listComponentsForRepository(
                repositoryId, type, riskLevel, search, includeTests
        );
    }

    @GetMapping("/components/{componentId}")
    @Operation(summary = "Get details for a single component")
    public ComponentDto getComponent(
            @PathVariable String repositoryId,
            @PathVariable String componentId
    ) {
        return componentDependencyService.getComponentDetails(repositoryId, componentId);
    }

    @GetMapping("/components/{componentId}/evidence")
    @Operation(summary = "List evidence items for a specific component")
    public List<EvidenceDto> listComponentEvidence(
            @PathVariable String repositoryId,
            @PathVariable String componentId,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String status
    ) {
        return evidenceService.listEvidenceForRepository(repositoryId, componentId, source, status);
    }

    @GetMapping("/components/{componentId}/risk-assessments")
    @Operation(summary = "List full risk assessments for a specific component")
    public List<RiskAssessmentDto> listComponentRiskAssessments(
            @PathVariable String repositoryId,
            @PathVariable String componentId
    ) {
        return riskAssessmentService.listAssessmentsForComponent(repositoryId, componentId);
    }

    @GetMapping("/dependencies")
    @Operation(summary = "List dependency relationships from the latest completed analysis")
    public List<DependencyDto> listDependencies(@PathVariable String repositoryId) {
        return componentDependencyService.listDependenciesForRepository(repositoryId);
    }

    @GetMapping("/graph")
    @Operation(summary = "Get the full dependency graph (nodes, edges, cycles, metrics)")
    public DependencyGraphDto getGraph(@PathVariable String repositoryId) {
        return graphImpactService.getDependencyGraphForRepository(repositoryId);
    }

    @GetMapping("/evidence")
    @Operation(summary = "List evidence items for the latest completed analysis")
    public List<EvidenceDto> listEvidence(
            @PathVariable String repositoryId,
            @RequestParam(required = false) String componentId,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String status
    ) {
        return evidenceService.listEvidenceForRepository(repositoryId, componentId, source, status);
    }

    @GetMapping("/evidence/coverage")
    @Operation(summary = "Get evidence source coverage for a repository")
    public List<EvidenceCoverageDto> getEvidenceCoverage(@PathVariable String repositoryId) {
        return evidenceService.getEvidenceCoverage(repositoryId);
    }

    @GetMapping("/impact")
    @Operation(summary = "Run change-impact analysis on a component")
    public ImpactAnalysisDto getImpact(
            @PathVariable String repositoryId,
            @RequestParam String componentId,
            @RequestParam(defaultValue = "MODIFY") String changeType,
            @RequestParam(required = false) Integer maxDepth
    ) {
        return graphImpactService.analyzeImpactForRepository(
                repositoryId, componentId, ChangeType.fromString(changeType), maxDepth
        );
    }

    @PostMapping("/impact")
    @Operation(summary = "Run change-impact analysis on a component")
    public ImpactAnalysisDto postImpact(
            @PathVariable String repositoryId,
            @Valid @RequestBody ImpactAnalysisRequest request
    ) {
        return graphImpactService.analyzeImpactForRepository(
                repositoryId,
                request.componentId(),
                ChangeType.fromString(request.changeType()),
                request.maxDepth()
        );
    }

    @GetMapping("/risk-assessments")
    @Operation(summary = "List recent risk assessments for a repository")
    public List<RiskAssessmentSummaryDto> listRiskAssessments(
            @PathVariable String repositoryId,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String componentId,
            @RequestParam(required = false) String changeType
    ) {
        return riskAssessmentService.listRecentAssessmentsForRepository(repositoryId, limit, componentId, changeType);
    }

    @GetMapping("/risk-assessments/{assessmentId}")
    @Operation(summary = "Get full details of a risk assessment")
    public RiskAssessmentDto getRiskAssessment(
            @PathVariable String repositoryId,
            @PathVariable String assessmentId
    ) {
        return riskAssessmentService.getAssessmentDetails(repositoryId, assessmentId);
    }

    @PostMapping("/risk-assessments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Compute and persist a risk assessment for a component and change type")
    public RiskAssessmentDto assessComponentRisk(
            @PathVariable String repositoryId,
            @Valid @RequestBody RiskAssessmentRequest request
    ) {
        return riskAssessmentService.assessComponentRiskForRepository(
                repositoryId,
                request.componentId(),
                ChangeType.fromString(request.changeType())
        );
    }
}
