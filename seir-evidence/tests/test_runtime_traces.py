"""Runtime evidence from OTLP JSON traces: parsing, span->class mapping, absence rules."""

import json

import pytest

from app.collectors.runtime_traces import build_runtime_evidence, class_of, observe, read_spans
from app.config import Settings
from app.explain import explain
from app.schema import Availability, ChangeAction, RuntimeCoverage

SHA = "b" * 40
PKG = "org.springframework.samples.petclinic"
COMPONENTS = [f"{PKG}.owner.OwnerController", f"{PKG}.owner.OwnerRepository", f"{PKG}.owner.Owner",
              f"{PKG}.vet.VetController", f"{PKG}.vet.Vets"]
SETTINGS = Settings()
T0 = 1_780_000_000_000_000_000  # ns


def span(name, trace="t1", start=0, attrs=None):
    return {"traceId": trace, "spanId": "s", "name": name,
            "startTimeUnixNano": str(T0 + start * 10**9), "endTimeUnixNano": str(T0 + start * 10**9 + 5 * 10**6),
            "attributes": [{"key": k, "value": {"stringValue": v}} for k, v in (attrs or {}).items()]}


def otlp_line(*spans, prefix="[otel.javaagent 2026-12-09] INFO OtlpJsonLoggingSpanExporter - "):
    payload = {"resourceSpans": [{"resource": {}, "scopeSpans": [{"scope": {"name": "x"}, "spans": list(spans)}]}]}
    return prefix + json.dumps(payload)


@pytest.fixture
def trace_file(tmp_path):
    path = tmp_path / "app.log"
    path.write_text("\n".join([
        "  .   ____          _            __ _ _      (Spring banner, not JSON)",
        otlp_line(span("GET /owners/{ownerId}"),                                      # HTTP span: no class
                  span("OwnerController.showOwner", start=1),                         # span-name mapping
                  span("SELECT owners", start=2, attrs={"code.namespace": f"{PKG}.owner.OwnerRepository"})),
        otlp_line(span("findAll", trace="t2", start=30,
                       attrs={"code.function.name": f"{PKG}.owner.OwnerController$$SpringCGLIB$$0.list"}),
                  span("JdbcTemplate.query", trace="t2", start=31),                   # framework class
                  span(f"SELECT {PKG}.owner.Owner", trace="t2", start=32),            # Hibernate names entity
                  prefix=""),
        "broken line {resourceSpans: not json",
    ]), encoding="utf-8")
    return path


def test_reads_spans_from_agent_log_and_skips_noise(trace_file):
    spans = read_spans([trace_file])
    assert len(spans) == 6


def test_reads_agent_format_without_resource_spans_wrapper(tmp_path):
    # Java agent 2.x logging-otlp: ONE ResourceSpans object per log line
    resource = {"resource": {"attributes": []},
                "scopeSpans": [{"scope": {"name": "x"}, "spans": [span("OwnerController.showOwner")]}]}
    path = tmp_path / "agent.log"
    path.write_text("[otel.javaagent 2026-12-09] [BatchSpanProcessor_WorkerThread-1] INFO "
                    "io.opentelemetry.exporter.logging.otlp.OtlpJsonLoggingSpanExporter - "
                    + json.dumps(resource), encoding="utf-8")
    assert [s.name for s in read_spans([path])] == ["OwnerController.showOwner"]


@pytest.mark.parametrize("name, attrs, expected", [
    ("OwnerController.showOwner", {}, "OwnerController"),
    ("x", {"code.namespace": "a.b.Foo$Inner"}, "a.b.Foo"),
    ("x", {"code.function.name": "a.b.Foo$$SpringCGLIB$$0.run"}, "a.b.Foo"),
    ("GET /owners", {}, None),
])
def test_class_of(name, attrs, expected):
    spans = read_spans_from([span(name, attrs=attrs)])
    assert class_of(spans[0]) == expected


def read_spans_from(raw_spans, tmp=None):
    from app.collectors.runtime_traces import _spans_from_payload
    return _spans_from_payload(json.loads(otlp_line(*raw_spans, prefix="")))


def test_observe_maps_spans_and_counts_unmapped(trace_file):
    obs = observe(read_spans([trace_file]), COMPONENTS)
    assert obs.counts[f"{PKG}.owner.OwnerController"] == 2
    assert obs.counts[f"{PKG}.owner.OwnerRepository"] == 1
    assert obs.trace_ids[f"{PKG}.owner.OwnerController"] == ["t1", "t2"]
    assert obs.unmapped["JdbcTemplate"] == 1 and obs.unmapped["GET /owners/{ownerId}"] == 1
    assert obs.counts[f"{PKG}.owner.Owner"] == 1          # data class seen through the ORM span


def test_cut_off_trace_line_is_reported_not_hidden(tmp_path):
    path = tmp_path / "killed.log"
    complete = otlp_line(span("OwnerController.showOwner"))
    cut_off = otlp_line(span("x"))[:80]          # process killed while writing this line
    path.write_text(complete + "\n" + cut_off, encoding="utf-8")
    bad = []
    assert len(read_spans([path], bad)) == 1 and len(bad) == 1


def test_observe_rejects_empty_input():
    with pytest.raises(ValueError):
        observe([], COMPONENTS)


def by(evidence, component, evidence_type):
    return next(e for e in evidence if e.component_id.endswith(component) and e.evidence_type == evidence_type)


@pytest.fixture
def runtime(trace_file):
    obs = observe(read_spans([trace_file]), COMPONENTS)
    return build_runtime_evidence(obs, COMPONENTS, "spring-projects/spring-petclinic", SHA,
                                  RuntimeCoverage.PARTIAL, SETTINGS, "test workload")


def test_observed_component_gets_use_count_and_traces(runtime):
    assert by(runtime, "OwnerController", "observed_use").value is True
    assert by(runtime, "OwnerController", "execution_count").value == 2
    assert by(runtime, "OwnerController", "days_since_last_observed").value == 0
    assert by(runtime, "OwnerController", "observed_use").provenance.trace_ids == ["t1", "t2"]


def test_absence_is_false_only_for_instrumentable_classes(runtime):
    not_seen_controller = by(runtime, "VetController", "observed_use")
    assert not_seen_controller.availability == Availability.AVAILABLE and not_seen_controller.value is False
    data_class = by(runtime, "Vets", "observed_use")
    assert data_class.availability == Availability.UNKNOWN and data_class.value is None


def test_every_component_carries_declared_coverage_and_window(runtime):
    coverage = [e for e in runtime if e.evidence_type == "runtime_coverage"]
    assert len(coverage) == len(COMPONENTS) and {e.value for e in coverage} == {"PARTIAL"}
    for e in runtime:
        assert e.as_of > e.window.start if e.window else True   # as_of is after every span used


def test_runtime_evidence_is_deterministic(trace_file):
    obs = observe(read_spans([trace_file]), COMPONENTS)
    first = build_runtime_evidence(obs, COMPONENTS, "a/b", SHA, RuntimeCoverage.LOW, SETTINGS)
    second = build_runtime_evidence(obs, COMPONENTS, "a/b", SHA, RuntimeCoverage.LOW, SETTINGS)
    assert [e.evidence_id for e in first] == [e.evidence_id for e in second]


def test_explainer_blocks_deleting_an_observed_component(runtime):
    mine = [e for e in runtime if e.component_id.endswith("OwnerController")]
    result = explain(mine, ChangeAction.DELETE, SETTINGS, use_llm=False)
    assert result.explanation.recommendation.startswith("Do not delete it yet")
    assert "observed runtime use" in result.explanation.recommendation
    # runtime evidence exists, so no "no runtime data was collected" gap is invented
    assert not any("No runtime data was collected" in c.text for c in result.explanation.uncertainties)


def test_explainer_treats_unseen_data_class_as_uncertain(runtime):
    mine = [e for e in runtime if e.component_id.endswith(".Vets")]
    result = explain(mine, ChangeAction.DELETE, SETTINGS, use_llm=False)
    texts = " ".join(c.text for c in result.explanation.uncertainties)
    assert "unknown" in texts and "partial" in texts


def test_unseen_component_is_not_summarised_as_used(runtime):
    mine = [e for e in runtime if e.component_id.endswith("VetController")]
    exp = explain(mine, ChangeAction.DELETE, SETTINGS, use_llm=False).explanation
    assert "seen running" not in exp.summary
    assert "missing or incomplete" in exp.recommendation


def test_one_checklist_line_per_missing_source(runtime):
    mine = [e for e in runtime if e.component_id.endswith(".Vets")]   # two runtime unknowns
    checklist = explain(mine, ChangeAction.DELETE, SETTINGS, use_llm=False).explanation.checklist
    assert sum("production logs" in line for line in checklist) == 1
