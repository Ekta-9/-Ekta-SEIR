# Runtime evidence — design and measured results

Data & Evolution report §7 (runtime data evaluation). Code: `app/collectors/runtime_traces.py`,
`scripts/collect_runtime.py`, `scripts/run_runtime_demo.py`. Ground truth:
`experiments/runtime/petclinic_expected.yaml`. Tests: `tests/test_runtime_traces.py`.

## What it does

The OpenTelemetry Java agent records **spans** (one timed step of a request: an HTTP call, a
controller method, a repository query) while the application runs. SEIR reads those spans, maps
each to a class of the analysed snapshot, and turns them into `EvidenceItem`s with source `RUNTIME`.

| Span | Mapped to | How |
|---|---|---|
| `OwnerController.showOwner` | `OwnerController` | span name `Class.method` (unique simple name) |
| `OwnerRepository.findById` (attr `code.namespace`) | `OwnerRepository` | `code.namespace` / `code.function.name` attribute |
| `SELECT org.springframework…owner.Owner` | `Owner` | fully qualified class name inside the span name (Hibernate) |
| `GET /owners/{ownerId}`, `JdbcTemplate.query` | — | HTTP route or framework class: counted as unmapped |

Proxy and nested names (`Foo$$SpringCGLIB$$0`, `Foo$Inner`) roll up to `Foo`, matching the
team convention that a component is a top-level class.

## The absence rule (report §7.2: "no observation is not equivalent to no usage")

Auto-instrumentation only creates spans for some kinds of class. A data class such as `Vets`
never gets a span of its own, *even when it is used*. So absence only counts where the tracer
could have seen the class:

| Situation | Evidence |
|---|---|
| Seen | `observed_use = true`, `execution_count`, `days_since_last_observed` |
| Not seen, instrumentable kind (`*Controller`, `*Repository`, … — `runtime_observable_patterns` in `app/config.py`) | `observed_use = false`, AVAILABLE with the observation window. The explainer calls it "weak evidence, not proof of non-use". |
| Not seen, other kind | `observed_use` **UNKNOWN**, value `null` — never `false`, never `0` |
| Every component | `runtime_coverage` = declared coverage of the workload (HIGH / PARTIAL / LOW) |

Every item stores the observation window and up to 20 trace IDs as provenance, and `as_of` is
just after the last span, so the item can never contain later information.

## Experiment (report §7.4)

**Setup.** spring-projects/spring-petclinic @ `818c4136ea97` (Spring Boot 4.1, Java 23),
OpenTelemetry Java agent 2.34.0, `otel.traces.exporter=logging-otlp`, controller spans enabled.
Workload: 13 fixed HTTP requests (welcome, find/search/show/edit/create owner, new-pet form,
new-visit form and submit, vets HTML and JSON). **`/oups` (CrashController) is deliberately
not called**, so a correct collector must not report it. Ground truth was written by reading
the source code before the run: 8 instrumentable classes and 7 other classes the workload uses.

Reproduce: `python -m scripts.run_runtime_demo` (one-time setup in the script's docstring).

**Result** (one run, 191 spans over 13.5 s, 0 unreadable trace lines):

| Metric | Value | Meaning |
|---|---|---|
| Precision | **1.00** (11/11) | every class reported as used was really used; CrashController not reported |
| Recall — instrumentable classes | **1.00** (8/8) | every controller and repository the workload hit was seen |
| Recall — all used classes | **0.73** (11/15) | the reach of tracing: `Owner`, `PetType`, `Vet` were seen through Hibernate spans; `Pet`, `Visit`, `Specialty`, `Vets` were used but produce no spans |
| Unseen used classes reported as "not used" | **0 of 4** | all four came out UNKNOWN, as the absence rule requires |

Observed span counts: Owner 12, OwnerRepository 11, OwnerController 8, PetType 7,
PetTypeRepository 7, Vet 3, VetRepository 2, WelcomeController 2, VisitController 2,
VetController 2, PetController 1.

**Effect on the explainer** (`python -m scripts.explain … <Class> --action DELETE`):
`OwnerController` → "Do not delete it yet" (observed runtime use is a blocker);
`CrashController` → not observed, phrased as weak evidence, deletion still needs checks;
`Vets` → runtime use stays *unknown*.

## Problems found while building it (and fixed)

| Problem | Effect | Fix |
|---|---|---|
| Agent 2.x writes one ResourceSpans per line, without the `resourceSpans` wrapper the Collector uses | 0 spans parsed | parser accepts both shapes; test added |
| Windows `terminate()` is a hard kill; the agent's final batch was never written, and a half-written line was skipped silently | spans lost without warning | export every 0.5 s, wait 15 s before stopping, count unreadable lines in `runtime_stats.json` |
| `java` on PATH is Oracle's `javapath` launcher; killing it left the real JVM running on port 8080 | the next run measured the **previous**, already-warm app (a cached repository looked "missed") | kill the whole process tree (`taskkill /T`); refuse to start if the port is taken |
| Controller spans are off by default in agent 2.x | every controller would look "not observed" | `otel.instrumentation.common.experimental.controller-telemetry.enabled=true` |

## Limitations

- **One application, one small scripted workload, one run.** The numbers show the collector
  works as designed; they do not estimate production coverage. Coverage is therefore declared
  PARTIAL, not measured.
- **Runtime evidence cannot exist for historical dataset cases** (no traces of past
  deployments), so it is not a feature of the risk-model dataset; it is used at analysis time
  and by the explainer.
- Which classes are "instrumentable" is a name-pattern heuristic (`*Controller`, `*Repository`, …);
  a class that breaks the naming convention falls back to UNKNOWN, which is the safe direction.
- The controller-telemetry setting is marked deprecated by the agent and may need replacing in a
  future agent version.
