package com.seir.integration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seir.config.SeirProperties;
import com.seir.integration.contract.ContractComponentDto;
import com.seir.integration.contract.ContractDependencyEdgeDto;
import com.seir.integration.contract.ContractEvidenceItemDto;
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
public class SeirEvidenceClient {

    private final SeirProperties seirProperties;
    private final ProcessRunner processRunner;
    private final ObjectMapper objectMapper;

    public record EvidenceBundle(
            List<ContractComponentDto> components,
            List<ContractEvidenceItemDto> evidence,
            List<ContractDependencyEdgeDto> edges,
            Map<String, Object> stats
    ) {
    }

    private static final String BRIDGE_SCRIPT = """
            import json, sys
            from pathlib import Path
            from app.config import load_settings
            from app.pipeline import analyze_repository
            from app.repo_fetcher import RepoCheckout

            repo_path = Path(sys.argv[1]).resolve()
            repo_id = sys.argv[2]
            snapshot = sys.argv[3]
            out_dir = Path(sys.argv[4]).resolve()
            settings = load_settings()
            checkout = RepoCheckout(repo_id=repo_id, path=repo_path, snapshot=snapshot)
            result = analyze_repository(checkout, settings)
            result.write(out_dir)
            print(json.dumps(result.stats, default=str))
            """;

    public ModuleExecutionResult<EvidenceBundle> collectEvidence(
            Path repoPath,
            String repoId,
            String snapshotSha,
            Long analysisJobId
    ) {
        SeirProperties.ModuleProperties cfg = seirProperties.getIntegration().getEvidence();
        if (!cfg.isEnabled()) {
            return ModuleExecutionResult.notConfigured("seir-evidence integration is disabled.");
        }
        if (!Files.isDirectory(repoPath.resolve(".git"))) {
            return ModuleExecutionResult.unavailable("Target directory is not a git repository; git history unavailable.");
        }

        Path moduleDir = Paths.get(cfg.getDir()).toAbsolutePath().normalize();
        if (!Files.isDirectory(moduleDir)) {
            return ModuleExecutionResult.unavailable("seir-evidence directory not found: " + moduleDir);
        }

        Path outDir = Paths.get(seirProperties.getWorkspaceDir())
                .toAbsolutePath()
                .normalize()
                .resolve("evidence-runs")
                .resolve("job-" + analysisJobId);
        try {
            Files.createDirectories(outDir);
        } catch (IOException e) {
            return ModuleExecutionResult.failed("Failed to create evidence output dir: " + e.getMessage());
        }

        String python = seirProperties.getIntegration().getPythonExecutable();
        int timeout = seirProperties.getIntegration().getTimeoutSeconds();
        Map<String, String> env = Map.of("PYTHONPATH", moduleDir.toString());

        ProcessRunner.ProcessResult result = processRunner.run(
                moduleDir, env, timeout,
                python, "-c", BRIDGE_SCRIPT, repoPath.toString(), repoId, snapshotSha, outDir.toString()
        );
        if (!result.isSuccess()) {
            String err = result.stderr().isBlank() ? result.stdout() : result.stderr();
            log.warn("seir-evidence execution failed: {}", err);
            return ModuleExecutionResult.unavailable("seir-evidence unavailable: " + summarizeError(err));
        }

        try {
            List<ContractComponentDto> components = readJsonList(outDir.resolve("components.json"), new TypeReference<>() {});
            List<ContractEvidenceItemDto> evidence = readJsonList(outDir.resolve("evidence.json"), new TypeReference<>() {});
            List<ContractDependencyEdgeDto> edges = readJsonList(outDir.resolve("edges.json"), new TypeReference<>() {});
            Map<String, Object> stats = Files.exists(outDir.resolve("stats.json"))
                    ? objectMapper.readValue(Files.readString(outDir.resolve("stats.json")), new TypeReference<>() {})
                    : Map.of();
            return ModuleExecutionResult.completed(
                    new EvidenceBundle(components, evidence, edges, stats),
                    "Collected " + evidence.size() + " Git & configuration evidence items via seir-evidence."
            );
        } catch (Exception e) {
            return ModuleExecutionResult.failed("Failed to parse seir-evidence outputs: " + e.getMessage());
        }
    }

    private <T> List<T> readJsonList(Path file, TypeReference<List<T>> typeRef) throws IOException {
        if (!Files.exists(file)) {
            return List.of();
        }
        return objectMapper.readValue(Files.readString(file), typeRef);
    }

    private String summarizeError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "process exited with non-zero status";
        }
        String[] lines = raw.strip().split("\\R");
        return lines[lines.length - 1];
    }
}
