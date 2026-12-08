# SEIR Backend Architecture

## 1. Overview

The SEIR Backend (`backend/`) is the central Spring Boot 3.5.6 (Java 17) integration, persistence, and API layer of the **Software Evolution Intelligence & Risk Analysis Platform**. It connects:

- **Static & Impact Analysis** (`seir-analysis`) — Java AST parsing, dependency extraction, and graph metrics
- **Evidence & Evolution** (`seir-evidence`) — Git commit history, co-change coupling, and configuration reference scanning
- **Risk Assessment** (`seir-risk`) — XGBoost risk classification + SHAP feature attributions (with a deterministic `evidence-baseline@1.0.0` fallback when trained model artifacts are absent)
- **Web Dashboard** (`frontend`) — React + TypeScript UI consuming repository health, components, dependencies, evidence, impact analysis, and risk assessments

```
+--------------+       REST / JSON       +------------------------------------------+
|  Frontend    | <---------------------> |              SEIR Backend                |
| (React/Vite) |      (/api/**)          |  Controllers -> Services -> Repositories |
+--------------+                         +-----+--------------+---------------+-----+
                                               |              |               |
                        +----------------------+              |               +--------------------+
                        v                                     v                                    v
             +--------------------+               +---------------------+              +---------------------+
             | GitWorkspaceService|               |  IntegrationClients |              |     PostgreSQL      |
             | (git clone/checkout|               | - SeirAnalysisClient|              | repositories        |
             |  commit/author cnt)|               | - SeirEvidenceClient|              | analysis_jobs       |
             +--------------------+               | - SeirRiskClient    |              | analysis_stages     |
                                                  +---------------------+              | components          |
                                                                                       | dependencies        |
                                                                                       | evidence_items      |
                                                                                       | risk_assessments    |
                                                                                       +---------------------+
```

---

## 2. Package & Project Structure

```text
backend/
  pom.xml
  README.md
  src/main/java/com/seir/
    SeirApplication.java                  # Entrypoint (@SpringBootApplication, @ConfigurationPropertiesScan)
    config/
      SeirProperties.java                 # Typed @ConfigurationProperties for workspace, CORS, and integrations
      WebConfig.java                      # CORS configuration & async executor (seirAnalysisExecutor)
      OpenApiConfig.java                  # SpringDoc OpenAPI metadata
    controller/
      HealthController.java               # GET /api/health
      SystemStatusController.java         # GET /api/integrations/status
      RepositoryController.java           # Repository CRUD (/api/repositories)
      RepositoryInsightsController.java   # Repository-scoped components, dependencies, graph, evidence, impact, risk
      AnalysisController.java             # Analysis lifecycle (/api/analyses)
      AnalysisArtifactsController.java    # Analysis-scoped artifacts & module ingestion endpoints
    service/
      RepositoryService.java              # Repository registration, duplicate checks, slug/ID lookup, coverage
      AnalysisService.java                # Analysis job creation, lifecycle state transitions, manual completion
      AnalysisExecutionService.java       # End-to-end pipeline orchestration (sync & async)
      ComponentDependencyService.java     # Component & dependency validation, ingestion, count recomputation
      EvidenceService.java                # Contract rule enforcement, deterministic IDs, evidence persistence
      GraphImpactService.java             # Dependency graph builder, Tarjan cycle detection, reverse-BFS impact
      RiskAssessmentService.java          # seir-risk ML invocation + documented evidence-baseline@1.0.0
      JsonCodec.java                      # Jackson serialization helper for JSON columns
    integration/
      ProcessRunner.java                  # Subprocess abstraction
      DefaultProcessRunner.java           # ProcessBuilder runner with timeout and stream capture
      ModuleExecutionResult.java          # Typed status/payload/detail result wrapper
      GitWorkspaceService.java            # Git clone/fetch/checkout & commit/contributor counters
      SeirAnalysisClient.java             # Python CLI bridge for seir-analysis (`scan`, `list`)
      SeirEvidenceClient.java             # Python bridge for seir-evidence (`app.pipeline.analyze_repository`)
      SeirRiskClient.java                 # Python bridge for seir-risk (`RiskPredictor.load`)
      contract/                           # Snake-case/camelCase compatible contract DTOs
    model/                                # JPA entities & domain enums
    repository/                           # Spring Data JPA repositories
    dto/                                  # API request & response records
    exception/                            # GlobalExceptionHandler & structured ApiErrorResponse
```

---

## 3. Database Schema (PostgreSQL)

All domain entities map to PostgreSQL tables with foreign keys, unique constraints, and indexes:

| Table | Primary Key | Key Columns & Constraints | Relationships |
|---|---|---|---|
| `repositories` | `id` (`BIGSERIAL`) | `url` (unique), `repo_key` (unique), `name`, `default_branch`, `local_path`, `last_analyzed_at`, `commit_count`, `contributor_count`, `created_at`, `updated_at` | `1:N` `analysis_jobs` (cascade delete) |
| `analysis_jobs` | `id` (`BIGSERIAL`) | `repository_id` (FK), `status` (`QUEUED \| RUNNING \| COMPLETED \| FAILED`), `branch`, `snapshot_sha`, `as_of`, `error_message`, `started_at`, `completed_at`, `created_at` | `N:1` `repositories`; `1:N` stages, components, dependencies, evidence, risks |
| `analysis_stages` | `id` (`BIGSERIAL`) | `analysis_job_id` (FK), `stage_key`, `label`, `status`, `detail`, `updated_at`; unique `(analysis_job_id, stage_key)` | `N:1` `analysis_jobs` |
| `components` | `id` (`BIGSERIAL`) | `analysis_job_id` (FK), `repository_id` (FK), `component_key` (FQCN), `simple_name`, `package_name`, `kind`, `component_type`, `file_path`, `module_name`, `is_test`, `loc`, `method_count`, `annotations_json`, `external_references_json`, `baseline_risk_level`, `dependency_count`, `dependent_count`; unique `(analysis_job_id, component_key)` | `N:1` `analysis_jobs`, `repositories` |
| `dependencies` | `id` (`BIGSERIAL`) | `analysis_job_id` (FK), `source_component_id` (FK), `target_component_id` (FK), `edge_type`, `weight`, `relationship_kinds_json`, `evidence_ids_json`, `call_sites_json`; unique `(analysis_job_id, source_component_id, target_component_id, edge_type)` | `N:1` `analysis_jobs`, `components` (source & target) |
| `evidence_items` | `id` (`BIGSERIAL`) | `analysis_job_id` (FK), `component_db_id` (FK), `evidence_id`, `source`, `evidence_type`, `value_text`, `numeric_value`, `unit`, `availability`, `as_of`, `window_start`, `window_end`, `provenance_json`, `extraction_method`, `title`, `summary`, `severity`; unique `(analysis_job_id, evidence_id)` | `N:1` `analysis_jobs`, `components` |
| `risk_assessments` | `id` (`BIGSERIAL`) | `assessment_key` (unique), `analysis_job_id` (FK), `component_db_id` (FK), `change_type`, `risk_level`, `confidence`, `class_scores_json`, `is_calibrated`, `top_features_json`, `factors_json`, `recommendation_json`, `model_version`, `feature_spec_version`, `assessed_at` | `N:1` `analysis_jobs`, `components` |

---

## 4. Analysis & Integration Workflow

1. **Job Creation (`POST /api/analyses`)**: Creates an `AnalysisJob` in `QUEUED` state with 6 `PENDING` stages (`STATIC`, `GIT`, `CONFIG`, `RUNTIME`, `EXTERNAL`, `RISK`). Optionally runs immediately if `execute: true`.
2. **Execution (`POST /api/analyses/{id}/start`)**:
   - Transitions status to `RUNNING`.
   - `GitWorkspaceService` prepares the local checkout (from `localPath` or by cloning/fetching the GitHub URL) and resolves the 40-char `snapshotSha`, commit count, and contributor count.
   - `SeirAnalysisClient` runs `python -m seir_analysis scan` and `list`, persisting components, structural dependency edges, and `STATIC` evidence (`dependency_count`, `dependent_count`, `transitive_dependent_count`, `loc`).
   - `SeirEvidenceClient` runs `seir-evidence` `app.pipeline.analyze_repository`, persisting `GIT` and `CONFIG` evidence items and `CO_CHANGE` edges.
   - `RUNTIME` is recorded as `UNAVAILABLE` unless runtime evidence has been supplied via ingestion.
   - `RiskAssessmentService` invokes `SeirRiskClient` (`seir-risk`) when the trained model directory (`model.joblib` + `model_manifest.json`) is present; otherwise it applies the deterministic, documented `evidence-baseline@1.0.0` assessor over stored graph and evidence data.
   - Transitions the job to `COMPLETED` (or `FAILED` with `errorMessage` on failure) and updates `Repository.lastAnalyzedAt`.

---

## 5. Known Limitations & Remaining Project-Level Dependencies

- **Runtime telemetry collector (Member 5 — Phase 5):** Not yet implemented in `seir-evidence`. The backend provides `POST /api/analyses/{id}/ingest/evidence` for `RUNTIME` evidence and honestly reports `RUNTIME` coverage as `UNAVAILABLE` when none is supplied.
- **Trained ML model artifact (`seir-risk/models/xgb-risk@0.2.0`):** Model weights are git-ignored and must be trained locally using `seir-evidence` dataset `v4` and `seir-risk` `scripts.train`. When absent, `SeirRiskClient` reports unavailable and the backend uses `evidence-baseline@1.0.0` with explicit disclosure in `recommendation.uncertainty`.
- **External Python runtime dependencies:** Running `seir-analysis`, `seir-evidence`, and `seir-risk` via subprocess requires Python 3.11+ with each module's `requirements.txt` installed. Modules can also submit outputs directly over HTTP to `/api/analyses/{id}/ingest/*`.
- **Frontend Phase 2–5 pages:** `frontend/` currently wires the Dashboard to `GET /api/repositories/{id}`, `/components`, `/dependencies`, and `/risk-assessments`; the Repositories, Components, Impact, and Risk pages are currently `PlaceholderPage` components on the frontend. All backend APIs they require are implemented and ready.
