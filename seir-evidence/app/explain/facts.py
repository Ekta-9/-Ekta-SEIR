"""Evidence -> numbered plain-English facts: the ONLY thing the explainer may talk about.

Each fact gets a short label (E1, E2, ...) that the LLM cites; the label maps back
to the real `evidence_id`s, so every sentence in an explanation is traceable to an
EvidenceItem (report §7.3).

Missing evidence is made explicit: if a source (runtime, static, external) was not
collected, a "gap" fact is added. Absence must be SAID ("runtime usage is unknown"),
never silently read as "zero use" (report §7.2 / §14.1).
"""

import re
from dataclasses import dataclass
from enum import StrEnum

from app.config import Settings
from app.schema import Availability, EvidenceItem, RiskAssessment, Source
from app.schema.common import RiskClass

GAP_EXTRACTION_METHOD = "explainer_gap@0.1.0"


class FactKind(StrEnum):
    SIGNAL = "SIGNAL"            # something measured that matters for the decision
    CONTEXT = "CONTEXT"          # measured, but background only
    UNCERTAINTY = "UNCERTAINTY"  # missing / unknown evidence
    RISK = "RISK"                # risk-model output (Member 3)


@dataclass(frozen=True)
class Fact:
    label: str                    # "E1" — what the LLM cites
    evidence_ids: tuple[str, ...]  # real IDs the label stands for
    text: str
    source: str
    evidence_type: str
    kind: FactKind
    important: bool               # counted by the evidence-coverage metric


@dataclass(frozen=True)
class FactSheet:
    component_id: str
    facts: tuple[Fact, ...]
    gap_items: tuple[EvidenceItem, ...]   # synthetic UNAVAILABLE items, so gaps have IDs too

    def by_label(self) -> dict[str, Fact]:
        return {f.label: f for f in self.facts}

    def of_type(self, evidence_type: str) -> list[Fact]:
        return [f for f in self.facts if f.evidence_type == evidence_type]


def simple_name(component_id: str) -> str:
    return component_id.rsplit(".", 1)[-1]


def _n(count: object, singular: str, plural: str | None = None) -> str:
    """'1 class' / '3 classes' — keeps fact sentences grammatical."""
    word = singular if count == 1 else (plural or singular + "s")
    return f"{count} {word}"


def _days(item: EvidenceItem) -> int | None:
    return (item.window.end - item.window.start).days if item.window else None


_PARTNER = re.compile(r"([\w.$]+) \((\d+)\)")


def co_change_partners(item: EvidenceItem, limit: int = 3) -> list[tuple[str, int]]:
    """Top partners from the co_change_count note: [(SimpleName, times), ...]."""
    note = item.provenance.note or ""
    _, _, listing = note.partition(":")
    return [(simple_name(name), int(n)) for name, n in _PARTNER.findall(listing)][:limit]


def _describe(item: EvidenceItem) -> tuple[str, FactKind, bool] | None:
    """(text, kind, important) for one AVAILABLE item, or None to leave it out."""
    v, t = item.value, item.evidence_type
    if t == "recent_commit_count":
        return f"It was changed {_n(v, 'time')} in the last {_n(_days(item), 'day')}.", FactKind.SIGNAL, True
    if t == "historical_commit_count":
        return (f"It was changed {_n(v, 'time')} in total since {item.window.start.date()}."
                if item.window else f"It was changed {_n(v, 'time')} in total."), FactKind.CONTEXT, False
    if t == "days_since_last_change":
        return f"It was last changed {_n(v, 'day')} before the analysis date.", FactKind.SIGNAL, True
    if t == "unique_contributors":
        return f"{_n(v, 'different person', 'different people')} changed it.", FactKind.CONTEXT, False
    if t == "total_churn":
        return f"{v} lines have been added or deleted in it over its history.", FactKind.CONTEXT, False
    if t in {"lines_added", "lines_deleted", "churn_ratio"}:
        return None  # covered by total_churn; would only add noise
    if t == "co_change_count":
        if not v:
            return "It has no classes that regularly change together with it.", FactKind.CONTEXT, False
        partners = ", ".join(f"{name} ({n} times)" for name, n in co_change_partners(item))
        return (f"It regularly changes together with {_n(v, 'other class', 'other classes')}, most often {partners}.",
                FactKind.SIGNAL, True)
    if t == "config_reference_count":
        return (f"Runtime configuration references it by name {_n(v, 'time')}.",
                FactKind.SIGNAL if v else FactKind.CONTEXT, True)
    if t == "config_reference":
        loc = item.provenance.files[0] if item.provenance.files else None
        where = f"{loc.path} line {loc.line}" if loc and loc.line else (loc.path if loc else "a configuration file")
        runtime = v == "RUNTIME"
        return (f"The {str(v).lower()} configuration file {where} references it by name.",
                FactKind.SIGNAL if runtime else FactKind.CONTEXT, runtime)
    if t == "dependent_count":
        return f"{_n(v, 'class', 'classes')} depend on it directly.", FactKind.SIGNAL, True
    if t == "transitive_dependent_count":
        return f"{_n(v, 'class', 'classes')} depend on it directly or indirectly.", FactKind.SIGNAL, True
    if t == "dependency_count":
        return f"It depends on {v} other classes.", FactKind.CONTEXT, False
    if t == "graph_depth":
        return f"Its dependency-graph depth is {v}.", FactKind.CONTEXT, False
    if t == "loc":
        return f"It has {v} lines of code.", FactKind.CONTEXT, False
    if t == "cyclomatic_complexity":
        return f"Its cyclomatic complexity is {v}.", FactKind.CONTEXT, False
    if t == "observed_use":
        text = ("It was observed running during the monitored period." if v else
                "It was not observed running during the monitored period; this is weak evidence, "
                "not proof of non-use.")
        return text, FactKind.SIGNAL, True
    if t == "execution_count":
        return f"It was executed {v} times during the monitored period.", FactKind.SIGNAL, True
    if t == "days_since_last_observed":
        return f"It was last observed running {v} days before the analysis date.", FactKind.SIGNAL, True
    if t == "runtime_coverage":
        return (f"Runtime monitoring coverage is {str(v).lower()}.",
                FactKind.UNCERTAINTY if v != "HIGH" else FactKind.CONTEXT, True)
    if t == "possible_external_reference":
        return (("It may be called by systems outside this repository." if v else
                 "No sign of callers outside this repository was found."), FactKind.SIGNAL, bool(v))
    if t == "public_endpoint_count":
        return f"It exposes {v} public endpoints.", FactKind.SIGNAL, bool(v)
    return f"{t.replace('_', ' ')} = {v}.", FactKind.CONTEXT, False


_GAP_TEXT = {
    Source.RUNTIME: ("runtime_coverage", "No runtime data was collected, so whether it is used in "
                                         "production is unknown."),
    Source.STATIC: ("dependent_count", "Code-dependency analysis was not available, so the number of "
                                       "classes that call it is unknown."),
    Source.EXTERNAL: ("possible_external_reference", "Callers outside this repository (other services, "
                                                     "external clients) were not analysed."),
}


def _gap_item(template: EvidenceItem, source: Source) -> EvidenceItem:
    evidence_type, _ = _GAP_TEXT[source]
    return EvidenceItem.model_validate({
        "repo_id": template.repo_id, "snapshot": template.snapshot,
        "component_id": template.component_id, "source": source, "evidence_type": evidence_type,
        "value": None, "availability": Availability.UNAVAILABLE, "as_of": template.as_of,
        "provenance": {"note": "source not collected for this analysis"},
        "extraction_method": GAP_EXTRACTION_METHOD,
    })


def _risk_facts(risk: RiskAssessment) -> list[tuple[str, str, str]]:
    """(id, text, evidence_type) for the risk-model output. Phrasing follows app/schema/risk.py."""
    score = risk.class_scores.get(risk.risk_class)
    label = "probability" if risk.is_calibrated else "model score (not a calibrated probability)"
    head = f"The risk model rates this {risk.action.value.lower()} as {risk.risk_class.value} risk"
    if score is not None:
        head += f" with a {label} of {score:.2f}"
    out = [(f"risk:{risk.model_version}", head + ".", "risk_class")]
    push = {RiskClass.HIGH: ("raises the risk", "lowers the risk"),
            RiskClass.LOW: ("keeps the risk low", "points to higher risk"),
            RiskClass.MEDIUM: ("supports a medium rating", "argues against a medium rating")}[risk.risk_class]
    for f in risk.top_features[:3]:
        effect = push[0] if f.contribution >= 0 else push[1]
        out.append((f"risk:{risk.model_version}:{f.feature}",
                    f"Model feature {f.feature} = {f.value} {effect}.", "risk_feature"))
    return out


def build_fact_sheet(evidence: list[EvidenceItem], settings: Settings,
                     risk: RiskAssessment | None = None) -> FactSheet:
    """All facts about ONE component, in a stable order (so prompts are repeatable)."""
    if not evidence:
        raise ValueError("no evidence for this component")
    component_ids = {e.component_id for e in evidence}
    if len(component_ids) != 1:
        raise ValueError(f"evidence must be for one component, got {sorted(component_ids)}")

    order = {s: i for i, s in enumerate(Source)}
    items = sorted(evidence, key=lambda e: (order[e.source], e.evidence_type, e.evidence_id))
    rows: list[tuple[tuple[str, ...], str, str, str, FactKind, bool]] = []
    refs_listed: dict[str, int] = {}

    for item in items:
        if item.availability is not Availability.AVAILABLE:
            rows.append(((item.evidence_id,),
                         f"{item.source.value.title()} evidence '{item.evidence_type}' is "
                         f"{item.availability.value.lower()}; it must not be read as zero.",
                         item.source.value, item.evidence_type, FactKind.UNCERTAINTY, True))
            continue
        if item.evidence_type == "config_reference":
            category = str(item.value)
            refs_listed[category] = refs_listed.get(category, 0) + 1
            if refs_listed[category] > settings.max_listed_config_refs:
                continue
        described = _describe(item)
        if described:
            text, kind, important = described
            rows.append(((item.evidence_id,), text, item.source.value, item.evidence_type, kind, important))

    present = {e.source for e in evidence}
    gaps = tuple(_gap_item(items[0], s) for s in (Source.STATIC, Source.RUNTIME, Source.EXTERNAL)
                 if s not in present)
    for gap in gaps:
        rows.append(((gap.evidence_id,), _GAP_TEXT[gap.source][1], gap.source.value,
                     gap.evidence_type, FactKind.UNCERTAINTY, True))

    if risk is not None:
        for rid, text, etype in _risk_facts(risk):
            rows.append(((rid,), text, "RISK", etype, FactKind.RISK, etype == "risk_class"))

    facts = tuple(Fact(f"E{i}", *row) for i, row in enumerate(rows, start=1))
    return FactSheet(component_ids.pop(), facts, gaps)
