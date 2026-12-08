# SEIR Backend API Contract

Base URL: `/api` (default local server: `http://localhost:8080`, OpenAPI JSON at `/api/docs`, Swagger UI at `/swagger-ui.html`).

All timestamps are ISO-8601 UTC strings (e.g. `2026-09-01T00:00:00Z`). Errors use a uniform `ApiErrorResponse`:

```json
{
  "timestamp": "2026-09-01T00:00:00Z",
  "status": 404,
  "error": "Not Found",
  "message": "Repository not found: shopapp",
  "details": []
}
```

---

## 1. Health & Integration Status

- `GET /api/health` -> `200 OK`: `{"status": "UP", "service": "SEIR Backend"}`
- `GET /api/integrations/status` -> `200 OK`: returns boolean flags for `staticAnalysisEnabled`, `evidenceCollectorEnabled`, `riskModuleEnabled`, and `riskModelArtifactAvailable`.

---

## 2. Repository Management

Repository endpoints accept `{repositoryId}` as either a numeric ID (`1`), `repoKey` (`acme/shop` or `acme__shop`), or `name` (`ShopApp`).

| Method | Path | Request / Query | Response | Status Codes |
|---|---|---|---|---|
| `POST` | `/api/repositories` | `{"url": "https://github.com/...", "name"?, "branch"?, "repoKey"?, "localPath"?}` | `RepositoryResponse` | `201`, `400`, `409` (duplicate URL/key) |
| `GET` | `/api/repositories` | — | `RepositoryResponse[]` | `200` |
| `GET` | `/api/repositories/{repositoryId}` | — | `RepositoryResponse` (includes `evidenceCoverage`) | `200`, `404` |
| `PUT` | `/api/repositories/{repositoryId}` | `{"name"?, "branch"?, "localPath"?}` | `RepositoryResponse` | `200`, `400`, `404` |
| `DELETE` | `/api/repositories/{repositoryId}` | — | Empty body | `204`, `404` |
| `GET` | `/api/repositories/{repositoryId}/analyses` | — | `AnalysisResponse[]` | `200`, `404` |

### `RepositoryResponse`
```json
{
  "id": 1,
  "repoKey": "shopapp",
  "name": "ShopApp",
  "url": "https://github.com/acme/shopapp",
  "branch": "main",
  "localPath": null,
  "lastAnalyzedAt": "2026-09-01T00:00:00Z",
  "commitCount": 214,
  "contributorCount": 6,
  "evidenceCoverage": [
    {"source": "STATIC", "status": "AVAILABLE", "detail": "..."},
    {"source": "GIT", "status": "AVAILABLE", "detail": "..."},
    {"source": "CONFIGURATION", "status": "AVAILABLE", "detail": "..."},
    {"source": "RUNTIME", "status": "UNAVAILABLE", "detail": "No runtime telemetry supplied."}
  ],
  "createdAt": "2026-09-01T00:00:00Z",
  "updatedAt": "2026-09-01T00:00:00Z"
}
```

---

## 3. Analysis Lifecycle

| Method | Path | Request / Query | Response | Status Codes |
|---|---|---|---|---|
| `POST` | `/api/analyses` | `{"repositoryId": 1, "branch"?, "snapshotSha"?, "execute"?}` | `AnalysisResponse` (`QUEUED` unless `execute=true`) | `201`, `400`, `404` |
| `GET` | `/api/analyses` | `?repositoryId=` (optional) | `AnalysisResponse[]` | `200`, `404` |
| `GET` | `/api/analyses/{id}` | — | `AnalysisResponse` (with `stages`) | `200`, `404` |
| `POST` | `/api/analyses/{id}/start` | `?async=false` | `AnalysisResponse` | `200`, `400` (already running), `404` |
| `POST` | `/api/analyses/{id}/complete` | — | `AnalysisResponse` (`COMPLETED`) | `200`, `404` |
| `DELETE` | `/api/analyses/{id}` | — | Empty body | `204`, `404` |

---

## 4. Components, Dependencies, and Dependency Graph

### Repository-scoped (queries latest `COMPLETED` analysis; returns `[]` / empty graph if none completed yet)

- `GET /api/repositories/{repositoryId}/components?type=&riskLevel=&search=&includeTests=false` -> `ComponentDto[]`
- `GET /api/repositories/{repositoryId}/components/{componentId}` -> `ComponentDto`
- `GET /api/repositories/{repositoryId}/dependencies` -> `DependencyDto[]`
- `GET /api/repositories/{repositoryId}/graph` -> `DependencyGraphDto` (`nodes`, `edges`, `cycles`, `metrics`)

### Analysis-scoped

- `GET /api/analyses/{analysisId}/components` & `POST /api/analyses/{analysisId}/components` (`201`, `409` on duplicate)
- `GET /api/analyses/{analysisId}/dependencies` & `POST /api/analyses/{analysisId}/dependencies` (`201`, `400` on self-dependency, `404` on missing component, `409` on duplicate)
- `GET /api/analyses/{analysisId}/graph` -> `DependencyGraphDto`

Note on frontend compatibility: `EvidenceSource.CONFIG` serializes as `"CONFIGURATION"` in REST responses, `EdgeType.CONFIG_REF` maps to `kind: "CONFIG_REFERENCE"` (with raw `edgeType: "CONFIG_REF"` also preserved), and `Component.id` is the component's FQCN (`componentKey`).

---

## 5. Evidence Management

- `GET /api/repositories/{repositoryId}/evidence?componentId=&source=&status=` -> `EvidenceDto[]`
- `GET /api/repositories/{repositoryId}/components/{componentId}/evidence` -> `EvidenceDto[]`
- `GET /api/repositories/{repositoryId}/evidence/coverage` -> `EvidenceCoverageDto[]`
- `GET /api/analyses/{analysisId}/evidence?componentId=&source=&status=` -> `EvidenceDto[]`

---

## 6. Impact Analysis

- `GET /api/repositories/{repositoryId}/impact?componentId=...&changeType=MODIFY&maxDepth=` -> `ImpactAnalysisDto`
- `POST /api/repositories/{repositoryId}/impact` with `{"componentId": "...", "changeType": "REMOVE", "maxDepth": 3}` -> `ImpactAnalysisDto`
- `GET` / `POST /api/analyses/{analysisId}/impact` -> `ImpactAnalysisDto`

Includes `directlyAffected`, `indirectlyAffected`, `configurationReferences`, `externalReferences`, `maxDependencyDepth`, `inCycle`, `cycleMembers`, `dependentsByDepth`, `impactPaths`, `affected`, and `subgraph`.

---

## 7. Risk Assessment

- `GET /api/repositories/{repositoryId}/risk-assessments?limit=20&componentId=&changeType=` -> `RiskAssessmentSummaryDto[]`
- `GET /api/repositories/{repositoryId}/risk-assessments/{assessmentId}` -> `RiskAssessmentDto` (full `factors`, `recommendation`, `classScores`, `topFeatures`, `isCalibrated`, `modelVersion`)
- `GET /api/repositories/{repositoryId}/components/{componentId}/risk-assessments` -> `RiskAssessmentDto[]`
- `POST /api/repositories/{repositoryId}/risk-assessments` with `{"componentId": "...", "changeType": "REMOVE"}` -> `201 Created` (`RiskAssessmentDto`)
- `GET /api/analyses/{analysisId}/risk-assessments?limit=50` -> `RiskAssessmentSummaryDto[]`
- `POST /api/analyses/{analysisId}/risk-assessments` -> `201 Created` (`RiskAssessmentDto`)

---

## 8. Module Ingestion Contracts (for Teammate Python Modules / CI)

Accepts `contracts/schemas/*.schema.json` (`snake_case` or `camelCase`):

- `POST /api/analyses/{analysisId}/ingest/static` — accepts `seir-analysis` `scan` + `metrics` JSON and/or `ContractComponentDto[]` + `ContractDependencyEdgeDto[]`.
- `POST /api/analyses/{analysisId}/ingest/evidence` — accepts `ContractEvidenceItemDto[]` + optional `ContractDependencyEdgeDto[]`. Enforces `contracts/CONVENTIONS.md` §3 rules (unknown ≠ 0, registered `evidence_type`, non-empty `provenance` or `window` for `AVAILABLE`, deterministic `evidence_id`).
- `POST /api/analyses/{analysisId}/ingest/risk-assessments` — accepts `ContractRiskAssessmentDto[]` (from `seir-risk`) and optional `ContractExplanationDto[]`, validating `class_scores` sum to `1.0`.
