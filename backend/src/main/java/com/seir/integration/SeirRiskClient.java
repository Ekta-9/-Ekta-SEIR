package com.seir.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seir.config.SeirProperties;
import com.seir.integration.contract.ContractEvidenceItemDto;
import com.seir.integration.contract.ContractRiskAssessmentDto;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class SeirRiskClient {

    private final SeirProperties seirProperties;
    private final ProcessRunner processRunner;
    private final ObjectMapper objectMapper;

    private static final String PREDICT_SCRIPT = """
            import json, sys
            from pathlib import Path
            from risk.predictor import RiskPredictor

            model_dir = Path(sys.argv[1])
            evidence_file = Path(sys.argv[2])
            repo_id = sys.argv[3]
            component_id = sys.argv[4]
            action = sys.argv[5]

            evidence = json.loads(evidence_file.read_text(encoding="utf-8"))
            predictor = RiskPredictor.load(model_dir)
            assessment = predictor.predict_from_evidence(evidence, repo_id=repo_id, component_id=component_id, action=action)
            print(assessment.model_dump_json())
            """;

    public boolean isModelAvailable() {
        SeirProperties.RiskModuleProperties cfg = seirProperties.getIntegration().getRisk();
        if (!cfg.isEnabled() || cfg.getModelDir() == null || cfg.getModelDir().isBlank()) {
            return false;
        }
        Path modelDir = Paths.get(cfg.getModelDir()).toAbsolutePath().normalize();
        return Files.isRegularFile(modelDir.resolve("model.joblib"))
                && Files.isRegularFile(modelDir.resolve("model_manifest.json"));
    }

    public ModuleExecutionResult<ContractRiskAssessmentDto> predict(
            String repoId,
            String componentId,
            String contractAction,
            List<ContractEvidenceItemDto> componentEvidence
    ) {
        SeirProperties.RiskModuleProperties cfg = seirProperties.getIntegration().getRisk();
        if (!cfg.isEnabled()) {
            return ModuleExecutionResult.notConfigured("seir-risk integration is disabled.");
        }

        Path riskDir = Paths.get(cfg.getDir()).toAbsolutePath().normalize();
        Path evidenceDir = Paths.get(seirProperties.getIntegration().getEvidence().getDir()).toAbsolutePath().normalize();
        Path modelDir = Paths.get(cfg.getModelDir()).toAbsolutePath().normalize();

        if (!Files.isDirectory(riskDir)) {
            return ModuleExecutionResult.unavailable("seir-risk directory not found: " + riskDir);
        }
        if (!Files.isRegularFile(modelDir.resolve("model.joblib"))
                || !Files.isRegularFile(modelDir.resolve("model_manifest.json"))) {
            return ModuleExecutionResult.unavailable(
                    "Trained seir-risk model artifact not found at " + modelDir
                            + " (models are generated via seir-risk scripts.train)."
            );
        }

        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("seir-risk-ev-", ".json");
            objectMapper.writeValue(tempFile.toFile(), componentEvidence);

            String pythonPath = riskDir + File.pathSeparator + evidenceDir;
            ProcessRunner.ProcessResult res = processRunner.run(
                    riskDir,
                    Map.of("PYTHONPATH", pythonPath),
                    seirProperties.getIntegration().getTimeoutSeconds(),
                    seirProperties.getIntegration().getPythonExecutable(),
                    "-c", PREDICT_SCRIPT,
                    modelDir.toString(), tempFile.toString(), repoId, componentId, contractAction
            );
            if (!res.isSuccess()) {
                String err = res.stderr().isBlank() ? res.stdout() : res.stderr();
                log.warn("seir-risk prediction failed for {}: {}", componentId, err);
                return ModuleExecutionResult.unavailable("seir-risk model execution failed: " + summarizeError(err));
            }

            ContractRiskAssessmentDto dto = objectMapper.readValue(res.stdout(), ContractRiskAssessmentDto.class);
            return ModuleExecutionResult.completed(dto, "Predicted risk via seir-risk model " + dto.modelVersion());
        } catch (IOException e) {
            return ModuleExecutionResult.failed("Failed to invoke seir-risk: " + e.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private String summarizeError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "process exited with non-zero status";
        }
        String[] lines = raw.strip().split("\\R");
        return lines[lines.length - 1];
    }
}
