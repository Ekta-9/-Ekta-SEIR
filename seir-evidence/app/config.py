"""Central settings. Every tunable number lives here — no magic numbers in code.

Values can be overridden with environment variables prefixed `SEIR_`,
e.g. `SEIR_RECENT_WINDOW_DAYS=180`.
"""

import os
from dataclasses import dataclass, field, fields
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parents[1]


@dataclass(frozen=True)
class Settings:
    # Where cloned repositories and generated data are stored.
    workspace_dir: Path = field(default=PROJECT_ROOT / "workspace")
    data_dir: Path = field(default=PROJECT_ROOT / "data")

    # --- Git history ---------------------------------------------------------
    # "Recent" activity window for recent_commit_count / churn_ratio.
    recent_window_days: int = 90
    # Commits touching more Java files than this are bulk edits (initial
    # import, licence headers, reformatting). They still count as real changes
    # for commit counts and churn, but are excluded from co-change: touching
    # 300 files together says nothing about how those files relate.
    # 30 follows common practice in co-change mining (Zimmermann et al., 2005).
    bulk_commit_file_threshold: int = 30
    # Two components must change together at least this often to count as
    # co-change partners (filters one-off coincidences).
    co_change_min_support: int = 2
    # Cap on commit SHAs listed in one evidence item's provenance; the full
    # set is always reproducible from the query described in the note.
    max_provenance_commits: int = 20

    # --- Dataset (Phase 3) -------------------------------------------------------
    # Changes this close to the snapshot are dropped: a bug they caused may not
    # have been found and fixed yet (right-censoring).
    censor_days: int = 180
    # Parallel git processes for SZZ blame (git is process-safe).
    szz_workers: int = 8
    # Chronological split inside each repository (the rest is the test period).
    train_fraction: float = 0.70
    validation_fraction: float = 0.15
    # Seed for per-repository case caps (corpus.yaml `max_cases`): reproducible sampling.
    dataset_sample_seed: int = 42

    # --- Network ---------------------------------------------------------------
    git_timeout_seconds: int = 600

    # --- Runtime evidence (Phase 5) ---------------------------------------------
    # Class kinds OpenTelemetry auto-instrumentation creates spans for (simple-name
    # globs, comma-separated). Only for these does "not seen in traces" mean anything;
    # for any other class (e.g. a data class) absence is UNKNOWN, never "unused".
    runtime_observable_patterns: str = "*Controller,*Repository,*RepositoryImpl,*Resource,*Service,*Client"

    # --- Explainer (Phase 6) -----------------------------------------------------
    # Local, free LLM served by Ollama. Temperature 0 + fixed seed make the
    # output as repeatable as the model allows (report §7.5 "consistency").
    ollama_url: str = "http://localhost:11434"
    # Chosen from docs/EXPLANATION_EVAL.md: passes every automatic check, stable across runs,
    # ~10 s on a 4 GB laptop GPU. qwen2.5:7b reads better but needs ~40 s on the same laptop.
    ollama_model: str = "llama3.2:3b"
    llm_timeout_seconds: int = 180
    llm_temperature: float = 0.0
    llm_seed: int = 42
    # At most this many config references are listed one by one per category;
    # the rest stay visible through config_reference_count.
    max_listed_config_refs: int = 5

    @property
    def repos_dir(self) -> Path:
        return self.workspace_dir / "repos"


def load_settings() -> Settings:
    overrides = {}
    for f in fields(Settings):
        raw = os.environ.get(f"SEIR_{f.name.upper()}")
        if raw is None:
            continue
        overrides[f.name] = Path(raw) if f.name.endswith("_dir") else type(f.default)(raw)
    return Settings(**overrides)
