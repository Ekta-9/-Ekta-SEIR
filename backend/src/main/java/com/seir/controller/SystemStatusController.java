package com.seir.controller;

import com.seir.config.SeirProperties;
import com.seir.integration.SeirRiskClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/integrations")
@RequiredArgsConstructor
@Tag(name = "System Integrations", description = "Status of external SEIR analysis, evidence, and risk model integrations")
public class SystemStatusController {

    private final SeirProperties seirProperties;
    private final SeirRiskClient seirRiskClient;

    @GetMapping("/status")
    @Operation(summary = "Inspect configured status of teammate module integrations")
    public Map<String, Object> getIntegrationStatus() {
        return Map.of(
                "staticAnalysisEnabled", seirProperties.getIntegration().getAnalysis().isEnabled(),
                "evidenceCollectorEnabled", seirProperties.getIntegration().getEvidence().isEnabled(),
                "riskModuleEnabled", seirProperties.getIntegration().getRisk().isEnabled(),
                "riskModelArtifactAvailable", seirRiskClient.isModelAvailable()
        );
    }
}
