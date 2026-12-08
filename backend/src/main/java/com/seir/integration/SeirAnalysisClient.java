package com.seir.integration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seir.config.SeirProperties;
import com.seir.integration.contract.SeirAnalysisComponentMetric;
import com.seir.integration.contract.SeirAnalysisScanPayload;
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
public class SeirAnalysisClient {

    private final SeirProperties seirProperties;
    private final ProcessRunner processRunner;
    private final ObjectMapper objectMapper;

    public record StaticAnalysisBundle(
            SeirAnalysisScanPayload scan,
            List<SeirAnalysisComponentMetric> metrics
    ) {
    }

    public ModuleExecutionResult<StaticAnalysisBundle> runAnalysis(Path repoPath) {
        SeirProperties.ModuleProperties cfg = seirProperties.getIntegration().getAnalysis();
        if (!cfg.isEnabled()) {
            return ModuleExecutionResult.notConfigured("seir-analysis integration is disabled.");
        }

        Path moduleDir = Paths.get(cfg.getDir()).toAbsolutePath().normalize();
        if (!Files.isDirectory(moduleDir)) {
            return ModuleExecutionResult.unavailable("seir-analysis directory not found: " + moduleDir);
        }

        String python = seirProperties.getIntegration().getPythonExecutable();
        int timeout = seirProperties.getIntegration().getTimeoutSeconds();
        Map<String, String> env = Map.of("PYTHONPATH", moduleDir.toString());

        ProcessRunner.ProcessResult scanResult = processRunner.run(
                moduleDir, env, timeout,
                python, "-m", "seir_analysis", "scan", repoPath.toString(), "--include-tests", "--graph"
        );
        if (!scanResult.isSuccess()) {
            String err = scanResult.stderr().isBlank() ? scanResult.stdout() : scanResult.stderr();
            log.warn("seir-analysis scan failed: {}", err);
            return ModuleExecutionResult.unavailable("seir-analysis unavailable: " + summarizeError(err));
        }

        ProcessRunner.ProcessResult listResult = processRunner.run(
                moduleDir, env, timeout,
                python, "-m", "seir_analysis", "list", repoPath.toString(), "--include-tests", "--format", "json"
        );
        if (!listResult.isSuccess()) {
            String err = listResult.stderr().isBlank() ? listResult.stdout() : listResult.stderr();
            log.warn("seir-analysis list failed: {}", err);
            return ModuleExecutionResult.unavailable("seir-analysis metrics unavailable: " + summarizeError(err));
        }

        try {
            SeirAnalysisScanPayload scan = objectMapper.readValue(scanResult.stdout(), SeirAnalysisScanPayload.class);
            List<SeirAnalysisComponentMetric> metrics = objectMapper.readValue(
                    listResult.stdout(), new TypeReference<>() {}
            );
            int nodeCount = scan.graph() != null && scan.graph().nodes() != null ? scan.graph().nodes().size() : 0;
            int edgeCount = scan.graph() != null && scan.graph().edges() != null ? scan.graph().edges().size() : 0;
            return ModuleExecutionResult.completed(
                    new StaticAnalysisBundle(scan, metrics),
                    "Parsed " + nodeCount + " components and " + edgeCount + " dependency edges via seir-analysis."
            );
        } catch (Exception e) {
            return ModuleExecutionResult.failed("Failed to parse seir-analysis JSON output: " + e.getMessage());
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
