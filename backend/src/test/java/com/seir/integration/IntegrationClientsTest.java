package com.seir.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.seir.config.SeirProperties;
import com.seir.integration.contract.ContractEvidenceItemDto;
import com.seir.model.AnalysisStageStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IntegrationClientsTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void seirAnalysisClientParsesValidScanAndListOutputs(@TempDir Path tempDir) throws Exception {
        Path analysisDir = tempDir.resolve("seir-analysis");
        Files.createDirectories(analysisDir);

        SeirProperties props = new SeirProperties();
        props.getIntegration().getAnalysis().setEnabled(true);
        props.getIntegration().getAnalysis().setDir(analysisDir.toString());

        ProcessRunner runner = mock(ProcessRunner.class);
        when(runner.run(any(), any(), anyInt(), any(String[].class)))
                .thenReturn(new ProcessRunner.ProcessResult(0, """
                        {
                          "repository": "/tmp/shop",
                          "files_analyzed": 2,
                          "components": 2,
                          "relationships": 1,
                          "dependency_edges": 1,
                          "dependency_cycles": [],
                          "graph": {
                            "nodes": [
                              {"id": "com.shop.api.PaymentController", "label": "PaymentController", "kind": "class", "package": "com.shop.api", "file": "src/main/java/com/shop/api/PaymentController.java", "is_test": false, "annotations": ["RestController"]},
                              {"id": "com.shop.payment.PaymentService", "label": "PaymentService", "kind": "class", "package": "com.shop.payment", "file": "src/main/java/com/shop/payment/PaymentService.java", "is_test": false, "annotations": ["Service"]}
                            ],
                            "edges": [
                              {"source": "com.shop.api.PaymentController", "target": "com.shop.payment.PaymentService", "kinds": {"field": 1, "method_call": 2}, "weight": 3}
                            ]
                          }
                        }
                        """, "", false))
                .thenReturn(new ProcessRunner.ProcessResult(0, """
                        [
                          {"component": "com.shop.api.PaymentController", "name": "PaymentController", "kind": "class", "file": "src/main/java/com/shop/api/PaymentController.java", "fan_in": 0, "fan_out": 1, "transitive_dependents": 0, "external_references": 1, "loc": 25},
                          {"component": "com.shop.payment.PaymentService", "name": "PaymentService", "kind": "class", "file": "src/main/java/com/shop/payment/PaymentService.java", "fan_in": 1, "fan_out": 0, "transitive_dependents": 1, "external_references": 0, "loc": 40}
                        ]
                        """, "", false));

        SeirAnalysisClient client = new SeirAnalysisClient(props, runner, objectMapper);
        ModuleExecutionResult<SeirAnalysisClient.StaticAnalysisBundle> result = client.runAnalysis(tempDir);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.status()).isEqualTo(AnalysisStageStatus.COMPLETED);
        assertThat(result.payload().scan().graph().nodes()).hasSize(2);
        assertThat(result.payload().metrics()).hasSize(2);
    }

    @Test
    void seirAnalysisClientReportsUnavailableWhenPythonModuleFails(@TempDir Path tempDir) throws Exception {
        Path analysisDir = tempDir.resolve("seir-analysis");
        Files.createDirectories(analysisDir);

        SeirProperties props = new SeirProperties();
        props.getIntegration().getAnalysis().setEnabled(true);
        props.getIntegration().getAnalysis().setDir(analysisDir.toString());

        ProcessRunner runner = mock(ProcessRunner.class);
        when(runner.run(any(), any(), anyInt(), any(String[].class)))
                .thenReturn(new ProcessRunner.ProcessResult(1, "", "ModuleNotFoundError: No module named 'tree_sitter'", false));

        SeirAnalysisClient client = new SeirAnalysisClient(props, runner, objectMapper);
        ModuleExecutionResult<SeirAnalysisClient.StaticAnalysisBundle> result = client.runAnalysis(tempDir);

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.status()).isEqualTo(AnalysisStageStatus.UNAVAILABLE);
        assertThat(result.detail()).contains("tree_sitter");
    }

    @Test
    void seirRiskClientReportsUnavailableWhenModelArtifactsAreMissing(@TempDir Path tempDir) {
        SeirProperties props = new SeirProperties();
        props.getIntegration().getRisk().setEnabled(true);
        props.getIntegration().getRisk().setDir(tempDir.toString());
        props.getIntegration().getRisk().setModelDir(tempDir.resolve("missing-model").toString());

        ProcessRunner runner = mock(ProcessRunner.class);
        SeirRiskClient client = new SeirRiskClient(props, runner, objectMapper);

        assertThat(client.isModelAvailable()).isFalse();
        var result = client.predict(
                "acme/shop",
                "com.shop.payment.PaymentService",
                "DELETE",
                List.of(new ContractEvidenceItemDto(
                        "ev_1234567890abcdef", "1.2.0", "acme/shop", "a".repeat(40),
                        "com.shop.payment.PaymentService", "GIT", "recent_commit_count",
                        2, "commits", "AVAILABLE", Instant.now(), null,
                        new ContractEvidenceItemDto.ProvenanceDto(List.of(), List.of(), List.of(), "test"),
                        "git_history@0.1.0"
                ))
        );
        assertThat(result.isSuccess()).isFalse();
        assertThat(result.status()).isEqualTo(AnalysisStageStatus.UNAVAILABLE);
    }
}
