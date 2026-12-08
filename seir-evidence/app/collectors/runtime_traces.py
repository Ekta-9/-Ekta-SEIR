"""Runtime evidence from OpenTelemetry traces (Data & Evolution report §7).

Input: OTLP JSON, one object per line, in either shape:
  * Java agent, `-Dotel.traces.exporter=logging-otlp`: one ResourceSpans per log line,
    after a log prefix: `[otel.javaagent ...] INFO ... - {"resource":..,"scopeSpans":[..]}`
  * OpenTelemetry Collector file exporter: `{"resourceSpans":[{...}, ...]}`

Span -> component:
  1. attribute `code.namespace`               (class name; older semantic conventions)
  2. attribute `code.function.name`           ("pkg.Class.method"; newer conventions)
  3. span name "SimpleClass.method"           (Spring MVC / Spring Data spans) — only if
                                               the simple name is unique in the snapshot
  4. span name containing a fully qualified    (Hibernate: "SELECT com.x.Owner") — how data
     class name of the snapshot                 classes with no spans of their own get seen
Proxy and nested names (`Foo$$SpringCGLIB$$0`, `Foo$Inner`) roll up to `Foo`.
Spans from framework classes outside the repository are counted but not mapped.

Absence rules (report §7.2 "no observation is not equivalent to no usage"):
  * observed                         -> observed_use=True, execution_count, days_since_last_observed
  * not observed, observable kind    -> observed_use=False (AVAILABLE, with the window)
  * not observed, other kind         -> observed_use UNKNOWN (value None)
  * every component                  -> runtime_coverage = declared coverage of the workload
"""

import json
from collections import Counter
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from fnmatch import fnmatchcase
from pathlib import Path

from app.config import Settings
from app.schema import Availability, EvidenceItem, RuntimeCoverage, Source

EXTRACTION_METHOD = "runtime_traces@0.1.0"
# as_of is exclusive: the last span must be strictly before it.
AS_OF_MARGIN = timedelta(milliseconds=1)


@dataclass(frozen=True)
class Span:
    trace_id: str
    name: str
    start: datetime
    end: datetime
    attributes: dict[str, str]


@dataclass
class RuntimeObservation:
    """Spans mapped to components, plus what could not be mapped."""

    window_start: datetime
    window_end: datetime
    span_count: int
    counts: Counter = field(default_factory=Counter)                 # component_id -> spans
    last_seen: dict[str, datetime] = field(default_factory=dict)
    trace_ids: dict[str, list[str]] = field(default_factory=dict)
    unmapped: Counter = field(default_factory=Counter)               # class/span name -> spans

    @property
    def observed(self) -> set[str]:
        return set(self.counts)


# ---- reading -------------------------------------------------------------------

def _attr_value(value: dict) -> str:
    for key in ("stringValue", "intValue", "boolValue", "doubleValue"):
        if key in value:
            return str(value[key])
    return ""


def _nanos(value) -> datetime:
    return datetime.fromtimestamp(int(value) / 1e9, tz=timezone.utc)


def _spans_from_payload(payload: dict) -> list[Span]:
    spans = []
    resources = payload["resourceSpans"] if "resourceSpans" in payload else [payload]
    for resource in resources:
        for scope in resource.get("scopeSpans", []) or resource.get("instrumentationLibrarySpans", []):
            for s in scope.get("spans", []):
                attrs = {a["key"]: _attr_value(a.get("value", {})) for a in s.get("attributes", [])}
                spans.append(Span(s.get("traceId", ""), s.get("name", ""), _nanos(s["startTimeUnixNano"]),
                                  _nanos(s["endTimeUnixNano"]), attrs))
    return spans


def read_spans(paths: list[Path], bad_lines: list[str] | None = None) -> list[Span]:
    """Every span in the files. Plain log lines are ignored; trace lines that fail to parse
    (e.g. cut off when the process was killed) are appended to `bad_lines` if given."""
    spans: list[Span] = []
    for path in paths:
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            start = line.find("{")
            if start < 0 or ("resourceSpans" not in line and "scopeSpans" not in line):
                continue
            try:
                spans += _spans_from_payload(json.loads(line[start:]))
            except (json.JSONDecodeError, KeyError, ValueError):
                if bad_lines is not None:
                    bad_lines.append(f"{path.name}: {line[:120]}")
    return spans


# ---- mapping -------------------------------------------------------------------

def class_of(span: Span) -> str | None:
    """Class name a span belongs to (fully qualified or simple), or None."""
    if span.attributes.get("code.namespace"):
        name = span.attributes["code.namespace"]
    elif "." in span.attributes.get("code.function.name", ""):
        name = span.attributes["code.function.name"].rsplit(".", 1)[0]
    elif "." in span.name and " " not in span.name and "/" not in span.name:
        name = span.name.rsplit(".", 1)[0]          # "OwnerController.showOwner"
    else:
        return None                                  # e.g. "GET /owners/{ownerId}"
    return name.split("$", 1)[0]


class ComponentMatcher:
    def __init__(self, component_ids: list[str]):
        self.ids = set(component_ids)
        by_simple: dict[str, list[str]] = {}
        for cid in component_ids:
            by_simple.setdefault(cid.rsplit(".", 1)[-1], []).append(cid)
        self.unique_simple = {name: ids[0] for name, ids in by_simple.items() if len(ids) == 1}

    def in_span_name(self, span_name: str) -> str | None:
        """A component's fully qualified name appearing as a word of the span name."""
        for token in span_name.replace("(", " ").replace(")", " ").split():
            if token.split("$", 1)[0] in self.ids:
                return token.split("$", 1)[0]
        return None

    def match(self, class_name: str) -> str | None:
        if class_name in self.ids:
            return class_name
        if "." not in class_name:
            return self.unique_simple.get(class_name)
        return None


def observe(spans: list[Span], component_ids: list[str]) -> RuntimeObservation:
    if not spans:
        raise ValueError("no spans found: is the agent exporting with otel.traces.exporter=logging-otlp?")
    matcher = ComponentMatcher(component_ids)
    obs = RuntimeObservation(min(s.start for s in spans), max(s.end for s in spans), len(spans))
    for span in spans:
        name = class_of(span)
        cid = (matcher.match(name) if name else None) or matcher.in_span_name(span.name)
        if cid is None:
            obs.unmapped[name or span.name] += 1
            continue
        obs.counts[cid] += 1
        obs.last_seen[cid] = max(obs.last_seen.get(cid, span.end), span.end)
        ids = obs.trace_ids.setdefault(cid, [])
        if span.trace_id and span.trace_id not in ids:
            ids.append(span.trace_id)
    return obs


def is_observable(component_id: str, settings: Settings) -> bool:
    simple = component_id.rsplit(".", 1)[-1]
    patterns = [p.strip() for p in settings.runtime_observable_patterns.split(",") if p.strip()]
    return any(fnmatchcase(simple, p) for p in patterns)


# ---- evidence ------------------------------------------------------------------

def build_runtime_evidence(obs: RuntimeObservation, component_ids: list[str], repo_id: str, snapshot: str,
                           coverage: RuntimeCoverage, settings: Settings, workload: str = "") -> list[EvidenceItem]:
    as_of = obs.window_end + AS_OF_MARGIN
    window = {"start": obs.window_start, "end": as_of}
    described = f"{obs.span_count} spans; workload: {workload or 'not described'}"

    def item(cid, evidence_type, value, availability=Availability.AVAILABLE, unit=None, note=None, traces=()):
        return EvidenceItem.model_validate({
            "repo_id": repo_id, "snapshot": snapshot, "component_id": cid, "source": Source.RUNTIME,
            "evidence_type": evidence_type, "value": value, "unit": unit, "availability": availability,
            "as_of": as_of, "window": window if availability is Availability.AVAILABLE else None,
            "provenance": {"trace_ids": list(traces)[: settings.max_provenance_commits], "note": note},
            "extraction_method": EXTRACTION_METHOD,
        })

    evidence = []
    for cid in sorted(component_ids):
        evidence.append(item(cid, "runtime_coverage", coverage.value,
                             note=f"declared coverage of the observation; {described}"))
        if cid in obs.counts:
            traces = obs.trace_ids.get(cid, [])
            evidence.append(item(cid, "observed_use", True, note=f"seen in {len(traces)} traces", traces=traces))
            evidence.append(item(cid, "execution_count", obs.counts[cid], unit="spans", traces=traces))
            evidence.append(item(cid, "days_since_last_observed", (as_of - obs.last_seen[cid]).days,
                                 unit="days", traces=traces))
        elif is_observable(cid, settings):
            evidence.append(item(cid, "observed_use", False,
                                 note=f"instrumentable class not seen in {described}"))
        else:
            evidence.append(item(cid, "observed_use", None, availability=Availability.UNKNOWN,
                                 note="not seen, but the tracer does not create spans for this kind of class"))
    return evidence
