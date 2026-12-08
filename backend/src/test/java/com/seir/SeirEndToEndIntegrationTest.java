package com.seir;

import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seir.service.RepositoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class SeirEndToEndIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RepositoryService repositoryService;

    @BeforeEach
    void cleanup() {
        repositoryService.listRepositories().forEach(r -> repositoryService.deleteRepository(String.valueOf(r.id())));
    }

    @Test
    void fullWorkflowFromRepositoryRegistrationToImpactAndRiskAssessment() throws Exception {
        // 1. Register repository + reject duplicate
        MvcResult regResult = mockMvc.perform(post("/api/repositories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": "https://github.com/acme/shopapp",
                                  "name": "ShopApp",
                                  "repoKey": "shopapp",
                                  "branch": "main"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name", is("ShopApp")))
                .andExpect(jsonPath("$.repoKey", is("shopapp")))
                .andReturn();

        long repoId = objectMapper.readTree(regResult.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/repositories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": "https://github.com/acme/shopapp"
                                }
                                """))
                .andExpect(status().isConflict());

        // Lookup by slug works too (matches frontend CURRENT_REPOSITORY_ID = 'shopapp')
        mockMvc.perform(get("/api/repositories/shopapp"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is((int) repoId)))
                .andExpect(jsonPath("$.name", is("ShopApp")));

        // Empty graph / lists before any analysis completes
        mockMvc.perform(get("/api/repositories/shopapp/components"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get("/api/repositories/shopapp/graph"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes", hasSize(0)))
                .andExpect(jsonPath("$.edges", hasSize(0)));

        // 2. Create analysis job
        MvcResult analysisResult = mockMvc.perform(post("/api/analyses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "repositoryId": %d
                                }
                                """.formatted(repoId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("QUEUED")))
                .andReturn();

        long analysisId = objectMapper.readTree(analysisResult.getResponse().getContentAsString()).get("id").asLong();
        String sha = "3f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39";

        // 3. Ingest static analysis output (includes a cycle: OrderService <-> BillingService)
        mockMvc.perform(post("/api/analyses/{id}/ingest/static", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "snapshotSha": "%s",
                                  "scan": {
                                    "repository": "shopapp",
                                    "files_analyzed": 4,
                                    "components": 4,
                                    "relationships": 4,
                                    "dependency_edges": 4,
                                    "graph": {
                                      "nodes": [
                                        {"id": "com.shop.api.PaymentController", "label": "PaymentController", "kind": "class", "package": "com.shop.api", "file": "src/main/java/com/shop/api/PaymentController.java", "is_test": false, "annotations": ["RestController"]},
                                        {"id": "com.shop.payment.PaymentService", "label": "PaymentService", "kind": "class", "package": "com.shop.payment", "file": "src/main/java/com/shop/payment/PaymentService.java", "is_test": false, "annotations": ["Service"]},
                                        {"id": "com.shop.payment.LegacyPaymentService", "label": "LegacyPaymentService", "kind": "class", "package": "com.shop.payment", "file": "src/main/java/com/shop/payment/LegacyPaymentService.java", "is_test": false, "annotations": ["Deprecated"]},
                                        {"id": "com.shop.order.OrderService", "label": "OrderService", "kind": "class", "package": "com.shop.order", "file": "src/main/java/com/shop/order/OrderService.java", "is_test": false, "annotations": ["Service"]}
                                      ],
                                      "edges": [
                                        {"source": "com.shop.api.PaymentController", "target": "com.shop.payment.PaymentService", "kinds": {"field": 1}, "weight": 1},
                                        {"source": "com.shop.payment.PaymentService", "target": "com.shop.payment.LegacyPaymentService", "kinds": {"method_call": 2}, "weight": 2},
                                        {"source": "com.shop.order.OrderService", "target": "com.shop.payment.PaymentService", "kinds": {"method_call": 1}, "weight": 1},
                                        {"source": "com.shop.payment.PaymentService", "target": "com.shop.order.OrderService", "kinds": {"field": 1}, "weight": 1}
                                      ]
                                    }
                                  },
                                  "metrics": [
                                    {"component": "com.shop.payment.LegacyPaymentService", "name": "LegacyPaymentService", "kind": "class", "file": "src/main/java/com/shop/payment/LegacyPaymentService.java", "fan_in": 1, "fan_out": 0, "transitive_dependents": 3, "external_references": 0, "loc": 214}
                                  ]
                                }
                                """.formatted(sha)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("INGESTED")));

        // 4. Ingest Git + Config evidence + CONFIG_REF edge
        mockMvc.perform(post("/api/analyses/{id}/ingest/evidence", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "snapshotSha": "%s",
                                  "evidence": [
                                    {
                                      "repo_id": "acme/shopapp",
                                      "snapshot": "%s",
                                      "component_id": "com.shop.payment.LegacyPaymentService",
                                      "source": "GIT",
                                      "evidence_type": "co_change_count",
                                      "value": 3,
                                      "unit": "components",
                                      "availability": "AVAILABLE",
                                      "as_of": "2026-09-01T00:00:00Z",
                                      "provenance": {"note": "partners changed together >= 2 times"},
                                      "extraction_method": "git_history@0.1.0"
                                    },
                                    {
                                      "repo_id": "acme/shopapp",
                                      "snapshot": "%s",
                                      "component_id": "com.shop.payment.LegacyPaymentService",
                                      "source": "CONFIG",
                                      "evidence_type": "config_reference",
                                      "value": "RUNTIME",
                                      "availability": "AVAILABLE",
                                      "as_of": "2026-09-01T00:00:00Z",
                                      "provenance": {"files": [{"path": "src/main/resources/application.yml", "line": 42}], "note": "BEAN_CLASS"},
                                      "extraction_method": "config_files@0.1.0"
                                    }
                                  ],
                                  "edges": [
                                    {
                                      "repo_id": "acme/shopapp",
                                      "snapshot": "%s",
                                      "source_id": "com.shop.api.PaymentController",
                                      "target_id": "com.shop.payment.LegacyPaymentService",
                                      "edge_type": "CONFIG_REF",
                                      "count": 1,
                                      "evidence_ids": []
                                    }
                                  ]
                                }
                                """.formatted(sha, sha, sha, sha)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].source", is("GIT")));

        // 5. Complete analysis
        mockMvc.perform(post("/api/analyses/{id}/complete", analysisId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("COMPLETED")));

        // 6. Verify frontend component, dependency, and graph endpoints
        mockMvc.perform(get("/api/repositories/shopapp/components"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)));

        mockMvc.perform(get("/api/repositories/shopapp/dependencies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[?(@.kind == 'CONFIG_REFERENCE')]", hasSize(1)));

        mockMvc.perform(get("/api/repositories/shopapp/graph"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metrics.nodeCount", is(4)))
                .andExpect(jsonPath("$.metrics.edgeCount", is(5)))
                .andExpect(jsonPath("$.metrics.configReferenceCount", is(1)))
                .andExpect(jsonPath("$.cycles", hasSize(1)));

        // 7. Verify cycle-safe impact analysis on LegacyPaymentService
        mockMvc.perform(post("/api/repositories/shopapp/impact")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "componentId": "com.shop.payment.LegacyPaymentService",
                                  "changeType": "REMOVE"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.componentId", is("com.shop.payment.LegacyPaymentService")))
                .andExpect(jsonPath("$.directlyAffected", is(1)))
                .andExpect(jsonPath("$.indirectlyAffected", is(1)))
                .andExpect(jsonPath("$.configurationReferences", is(1)))
                .andExpect(jsonPath("$.maxDependencyDepth", is(2)))
                .andExpect(jsonPath("$.affected", hasSize(3)));

        // 8. Compute baseline risk assessment and ingest ML risk assessment
        mockMvc.perform(post("/api/repositories/shopapp/risk-assessments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "componentId": "com.shop.payment.LegacyPaymentService",
                                  "changeType": "REMOVE"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.level", is("HIGH")))
                .andExpect(jsonPath("$.modelVersion", is("evidence-baseline@1.0.0")))
                .andExpect(jsonPath("$.factors", hasSize(greaterThan(1))));

        mockMvc.perform(post("/api/analyses/{id}/ingest/risk-assessments", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "assessments": [
                                    {
                                      "repo_id": "acme/shopapp",
                                      "component_id": "com.shop.payment.PaymentService",
                                      "action": "MODIFY",
                                      "risk_class": "MEDIUM",
                                      "class_scores": {"LOW": 0.2, "MEDIUM": 0.55, "HIGH": 0.25},
                                      "is_calibrated": false,
                                      "top_features": [{"feature": "git_recent_commit_count", "value": 2, "contribution": 0.14}],
                                      "model_version": "xgb-risk@0.2.0",
                                      "feature_spec_version": "features@1.0"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].level", is("MEDIUM")))
                .andExpect(jsonPath("$[0].modelVersion", is("xgb-risk@0.2.0")));

        MvcResult listRisks = mockMvc.perform(get("/api/repositories/shopapp/risk-assessments?limit=5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andReturn();
        JsonNode riskArray = objectMapper.readTree(listRisks.getResponse().getContentAsString());
        String firstAssessmentId = riskArray.get(0).get("id").asText();

        mockMvc.perform(get("/api/repositories/shopapp/risk-assessments/{aid}", firstAssessmentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recommendation.summary").isNotEmpty());

        // 9. Update and delete repository
        mockMvc.perform(put("/api/repositories/shopapp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "ShopApp Renamed",
                                  "branch": "develop"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("ShopApp Renamed")))
                .andExpect(jsonPath("$.branch", is("develop")));

        mockMvc.perform(delete("/api/repositories/shopapp"))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/repositories/shopapp"))
                .andExpect(status().isNotFound());
    }

    @Test
    void validatesEdgeCasesAndInvalidInputs() throws Exception {
        MvcResult regResult = mockMvc.perform(post("/api/repositories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "url": "https://github.com/acme/edge-cases"
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        long repoId = objectMapper.readTree(regResult.getResponse().getContentAsString()).get("id").asLong();

        MvcResult analysisResult = mockMvc.perform(post("/api/analyses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repositoryId\": " + repoId + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        long analysisId = objectMapper.readTree(analysisResult.getResponse().getContentAsString()).get("id").asLong();

        // Add two components
        mockMvc.perform(post("/api/analyses/{id}/components", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "componentId": "com.acme.A",
                                  "filePath": "src/main/java/com/acme/A.java"
                                }
                                """))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/analyses/{id}/components", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "componentId": "com.acme.B",
                                  "filePath": "src/main/java/com/acme/B.java"
                                }
                                """))
                .andExpect(status().isCreated());

        // Self-dependency rejected
        mockMvc.perform(post("/api/analyses/{id}/dependencies", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sourceId": "com.acme.A",
                                  "targetId": "com.acme.A",
                                  "edgeType": "CALLS"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // Missing target component rejected
        mockMvc.perform(post("/api/analyses/{id}/dependencies", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sourceId": "com.acme.A",
                                  "targetId": "com.acme.Missing",
                                  "edgeType": "CALLS"
                                }
                                """))
                .andExpect(status().isNotFound());

        // Valid dependency + duplicate dependency rejected
        mockMvc.perform(post("/api/analyses/{id}/dependencies", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sourceId": "com.acme.A",
                                  "targetId": "com.acme.B",
                                  "edgeType": "CALLS"
                                }
                                """))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/analyses/{id}/dependencies", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sourceId": "com.acme.A",
                                  "targetId": "com.acme.B",
                                  "edgeType": "CALLS"
                                }
                                """))
                .andExpect(status().isConflict());

        // Invalid evidence: UNKNOWN with non-null value violates "unknown is not zero"
        mockMvc.perform(post("/api/analyses/{id}/ingest/evidence", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "evidence": [
                                    {
                                      "component_id": "com.acme.A",
                                      "source": "GIT",
                                      "evidence_type": "recent_commit_count",
                                      "value": 0,
                                      "availability": "UNKNOWN",
                                      "as_of": "2026-09-01T00:00:00Z",
                                      "extraction_method": "git_history@0.1.0"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isBadRequest());

        // Invalid evidence_type for source rejected
        mockMvc.perform(post("/api/analyses/{id}/ingest/evidence", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "evidence": [
                                    {
                                      "component_id": "com.acme.A",
                                      "source": "GIT",
                                      "evidence_type": "not_a_real_type",
                                      "value": 1,
                                      "availability": "AVAILABLE",
                                      "as_of": "2026-09-01T00:00:00Z",
                                      "provenance": {"note": "x"},
                                      "extraction_method": "git_history@0.1.0"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isBadRequest());

        // Invalid class_scores sum rejected
        mockMvc.perform(post("/api/analyses/{id}/ingest/risk-assessments", analysisId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "assessments": [
                                    {
                                      "component_id": "com.acme.A",
                                      "action": "DELETE",
                                      "risk_class": "HIGH",
                                      "class_scores": {"LOW": 0.5, "MEDIUM": 0.5, "HIGH": 0.5},
                                      "is_calibrated": false,
                                      "model_version": "xgb-risk@0.2.0"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void exposesOpenApiIntegrationStatusAndCorsHeaders() throws Exception {
        mockMvc.perform(get("/api/integrations/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riskModelArtifactAvailable", is(false)));

        mockMvc.perform(get("/api/docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title", is("SEIR Backend API")));

        mockMvc.perform(options("/api/repositories")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }
}
