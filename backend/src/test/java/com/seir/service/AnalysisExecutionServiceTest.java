package com.seir.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.seir.dto.AnalysisRequest;
import com.seir.dto.RepositoryRequest;
import com.seir.integration.GitWorkspaceService;
import com.seir.integration.ModuleExecutionResult;
import com.seir.integration.SeirAnalysisClient;
import com.seir.integration.SeirEvidenceClient;
import com.seir.integration.SeirRiskClient;
import com.seir.integration.contract.ContractComponentDto;
import com.seir.integration.contract.ContractDependencyEdgeDto;
import com.seir.integration.contract.ContractEvidenceItemDto;
import com.seir.integration.contract.SeirAnalysisComponentMetric;
import com.seir.integration.contract.SeirAnalysisScanPayload;
import com.seir.model.AnalysisStageStatus;
import com.seir.model.AnalysisStatus;
import com.seir.repository.RepositoryEntityRepository;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class AnalysisExecutionServiceTest {

    @Autowired
    private RepositoryService repositoryService;

    @Autowired
    private AnalysisService analysisService;

    @Autowired
    private ComponentDependencyService componentDependencyService;

    @Autowired
    private EvidenceService evidenceService;

    @Autowired
    private RiskAssessmentService riskAssessmentService;

    @Autowired
    private RepositoryEntityRepository repositoryEntityRepository;

    @MockitoBean
    private GitWorkspaceService gitWorkspaceService;

    @MockitoBean
    private SeirAnalysisClient seirAnalysisClient;

    @MockitoBean
    private SeirEvidenceClient seirEvidenceClient;

    @MockitoBean
    private SeirRiskClient seirRiskClient;

    @BeforeEach
    void cleanDb() {
        repositoryService.listRepositories().forEach(r -> repositoryService.deleteRepository(String.valueOf(r.id())));
    }

    @Test
    void startAnalysisOrchestratesModulesAndPersistsArtifacts() {
        var repo = repositoryService.registerRepository(
                new RepositoryRequest("https://github.com/acme/exec-shop", "ExecShop", "main", "acme/exec-shop", null)
        );
        var job = analysisService.createAnalysis(new AnalysisRequest(repo.id()));
        String sha = "a".repeat(40);

        when(gitWorkspaceService.prepareCheckout(any(), any(), any()))
                .thenReturn(new GitWorkspaceService.WorkspaceCheckout(
                        Path.of("."), "acme/exec-shop", "main", sha, 42, 4, true
                ));

        var scan = new SeirAnalysisScanPayload(
                ".", 2, List.of(), 2, 1, 1, 1, List.of(), List.of(),
                new SeirAnalysisScanPayload.GraphPayload(
                        List.of(
                                new SeirAnalysisScanPayload.GraphNode(
                                        "com.shop.api.OrderController", "OrderController", "class",
                                        "com.shop.api", "src/main/java/com/shop/api/OrderController.java",
                                        false, List.of("RestController")
                                ),
                                new SeirAnalysisScanPayload.GraphNode(
                                        "com.shop.order.OrderService", "OrderService", "class",
                                        "com.shop.order", "src/main/java/com/shop/order/OrderService.java",
                                        false, List.of("Service")
                                )
                        ),
                        List.of(
                                new SeirAnalysisScanPayload.GraphEdge(
                                        "com.shop.api.OrderController", "com.shop.order.OrderService",
                                        Map.of("field", 1, "method_call", 2), 3
                                )
                        )
                )
        );
        var metrics = List.of(
                new SeirAnalysisComponentMetric("com.shop.api.OrderController", "OrderController", "class",
                        "src/main/java/com/shop/api/OrderController.java", 0, 1, 0, 0, 30),
                new SeirAnalysisComponentMetric("com.shop.order.OrderService", "OrderService", "class",
                        "src/main/java/com/shop/order/OrderService.java", 1, 0, 1, 0, 55)
        );
        when(seirAnalysisClient.runAnalysis(any()))
                .thenReturn(ModuleExecutionResult.completed(
                        new SeirAnalysisClient.StaticAnalysisBundle(scan, metrics), "Static scan ok"
                ));

        var gitEv = new ContractEvidenceItemDto(
                null, "1.2.0", "acme/exec-shop", sha, "com.shop.order.OrderService",
                "GIT", "recent_commit_count", 4, "commits", "AVAILABLE",
                Instant.parse("2026-09-01T00:00:00Z"),
                new ContractEvidenceItemDto.TimeWindowDto(
                        Instant.parse("2026-06-03T00:00:00Z"),
                        Instant.parse("2026-09-01T00:00:00Z")
                ),
                new ContractEvidenceItemDto.ProvenanceDto(List.of(sha), List.of(), List.of(), "4 commits"),
                "git_history@0.1.0"
        );
        when(seirEvidenceClient.collectEvidence(any(), anyString(), anyString(), anyLong()))
                .thenReturn(ModuleExecutionResult.completed(
                        new SeirEvidenceClient.EvidenceBundle(
                                List.of(new ContractComponentDto(
                                        "com.shop.order.OrderService", "acme/exec-shop", sha,
                                        "OrderService", "com.shop.order", "CLASS",
                                        "src/main/java/com/shop/order/OrderService.java", null, false, 55
                                )),
                                List.of(gitEv),
                                List.<ContractDependencyEdgeDto>of(),
                                Map.of()
                        ),
                        "Evidence collected"
                ));
        when(seirRiskClient.isModelAvailable()).thenReturn(false);

        var completed = analysisService.startAnalysis(job.id(), false);

        assertThat(completed.status()).isEqualTo(AnalysisStatus.COMPLETED);
        assertThat(completed.snapshotSha()).isEqualTo(sha);
        assertThat(completed.stages()).anyMatch(s -> s.key().equals("STATIC") && s.status() == AnalysisStageStatus.COMPLETED);
        assertThat(completed.stages()).anyMatch(s -> s.key().equals("GIT") && s.status() == AnalysisStageStatus.COMPLETED);
        assertThat(completed.stages()).anyMatch(s -> s.key().equals("RUNTIME") && s.status() == AnalysisStageStatus.UNAVAILABLE);

        var components = componentDependencyService.listComponentsForRepository("acme/exec-shop", null, null, null, false);
        assertThat(components).hasSize(2);
        assertThat(evidenceService.listEvidenceForRepository("acme/exec-shop", "com.shop.order.OrderService", null, null))
                .isNotEmpty();
        var assessments = riskAssessmentService.listRecentAssessmentsForRepository("acme/exec-shop", 10, null, null);
        assertThat(assessments).hasSize(2);
        assertThat(assessments.get(0).modelVersion()).isEqualTo(RiskAssessmentService.BASELINE_MODEL_VERSION);
    }

    @Test
    void startAnalysisMarksJobFailedWhenCheckoutThrows() {
        var repo = repositoryService.registerRepository(
                new RepositoryRequest("https://github.com/acme/fail-shop", "FailShop", "main", "acme/fail-shop", null)
        );
        var job = analysisService.createAnalysis(new AnalysisRequest(repo.id()));

        when(gitWorkspaceService.prepareCheckout(any(), any(), any()))
                .thenThrow(new IllegalStateException("Clone failed: network unreachable"));

        var failed = analysisService.startAnalysis(job.id(), false);

        assertThat(failed.status()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(failed.errorMessage()).contains("Clone failed");
    }
}
