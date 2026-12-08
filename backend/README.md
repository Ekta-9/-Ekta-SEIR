# SEIR Backend

SEIR (Software Evolution Intelligence & Risk Analysis) Backend is the Spring Boot 3.5.x (Java 17) integration, persistence, graph/impact engine, and REST API layer connecting `seir-analysis`, `seir-evidence`, `seir-risk`, and `frontend`.

## Technology Stack

- Java 17
- Spring Boot 3.5.6
- Maven
- PostgreSQL 17 (H2 in PostgreSQL mode for tests)
- Spring Data JPA / Hibernate
- Jakarta Validation
- SpringDoc OpenAPI / Swagger UI (`/swagger-ui.html`, `/api/docs`)
- JUnit 5 & Mockito

## Implemented Capabilities

- **Repository Management:** Registration with URL/key validation and duplicate protection (`409`), listing, lookup by numeric ID or slug/repoKey, metadata updates, deletion with cascading cleanup, and evidence coverage reporting.
- **Analysis Lifecycle:** Job creation (`QUEUED`), synchronous and asynchronous execution (`RUNNING` -> `COMPLETED` / `FAILED`), per-stage tracking (`STATIC`, `GIT`, `CONFIG`, `RUNTIME`, `EXTERNAL`, `RISK`), manual completion for ingested runs, and job deletion.
- **Module Integrations:** Subprocess adapters (`GitWorkspaceService`, `SeirAnalysisClient`, `SeirEvidenceClient`, `SeirRiskClient`) plus contract-validated HTTP ingestion endpoints (`/api/analyses/{id}/ingest/*`).
- **Component & Dependency Management:** Persistence, validation (missing target checks, self-loop rejection, duplicate edge detection), and dependency count maintenance.
- **Dependency Graph & Impact Analysis:** Graph generation (`nodes`, `edges`, `cycles`, `metrics`), Tarjan strongly-connected-component cycle detection, and cycle-safe reverse-BFS impact analysis with `maxDepth`, propagation paths, configuration references, and subgraph extraction.
- **Evidence & Risk Assessment:** Enforcement of `contracts/CONVENTIONS.md` v1.2.0 rules, `seir-risk` ML prediction integration when trained model weights exist, and an honest, documented `evidence-baseline@1.0.0` fallback when model artifacts are unavailable.
- **Frontend Compatibility:** CORS enabled for Vite (`http://localhost:5173`) and DTOs aligned with `frontend/src/types/domain.ts` and `frontend/src/services/*.ts`.

## Environment Variables

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/seir` | PostgreSQL JDBC URL |
| `DB_USERNAME` | `seir` | PostgreSQL username |
| `DB_PASSWORD` | _(empty)_ | PostgreSQL password |
| `SERVER_PORT` | `8080` | HTTP port |
| `SEIR_CORS_ALLOWED_ORIGINS` | `http://localhost:5173,http://127.0.0.1:5173` | Allowed CORS origins |
| `SEIR_WORKSPACE_DIR` | `./workspace` | Directory for cloned repos and evidence outputs |
| `SEIR_PYTHON_EXECUTABLE` | `python` | Python executable for module adapters |
| `SEIR_GIT_EXECUTABLE` | `git` | Git CLI executable |
| `SEIR_ANALYSIS_ENABLED` | `true` | Enable `seir-analysis` subprocess integration |
| `SEIR_ANALYSIS_DIR` | `../seir-analysis` | Path to `seir-analysis` |
| `SEIR_EVIDENCE_ENABLED` | `true` | Enable `seir-evidence` subprocess integration |
| `SEIR_EVIDENCE_DIR` | `../seir-evidence` | Path to `seir-evidence` |
| `SEIR_RISK_ENABLED` | `true` | Enable `seir-risk` subprocess integration |
| `SEIR_RISK_DIR` | `../seir-risk` | Path to `seir-risk` |
| `SEIR_RISK_MODEL_DIR` | `../seir-risk/models/xgb-risk@0.2.0` | Path to trained `seir-risk` model directory |

## Setup & Run Locally

1. Create a PostgreSQL database (e.g. `seir`) and configure `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`.
2. From `backend/`:

```bash
mvn spring-boot:run
```

3. Open Swagger UI at `http://localhost:8080/swagger-ui.html` or check `GET http://localhost:8080/api/health`.

## Testing

```bash
mvn clean test
```

Tests run against an H2 in-memory database in PostgreSQL compatibility mode (`MODE=PostgreSQL`).

## Documentation

- [Architecture](../docs/ARCHITECTURE.md)
- [API Contract](../docs/API-CONTRACT.md)
- [Data Contracts](../contracts/CONVENTIONS.md)
