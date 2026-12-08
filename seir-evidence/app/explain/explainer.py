"""Evidence-grounded explanation: evidence -> facts -> (LLM | template) -> checked Explanation.

Two generators share every step except the wording:
  * template — deterministic sentences straight from the facts (baseline; never fails)
  * llm      — Ollama writes the wording; the checker drops anything unsupported

Safety nets (the output is always a valid, fully supported Explanation):
  * Ollama down / bad JSON / no supported claim left -> whole template explanation
  * summary fails the checker                        -> template summary
  * an UNCERTAINTY fact the LLM skipped              -> template sentence added
Every LLM sentence, kept or dropped, is returned in `checks` for the evaluation.
"""

import time
from dataclasses import dataclass, field

from app.config import Settings
from app.explain.checker import Verdict, check_sentence, contradicts_block
from app.explain.facts import Fact, FactKind, FactSheet, build_fact_sheet, simple_name
from app.explain.llm import SYSTEM_PROMPT, LlmCall, LlmError, build_prompt, ollama_call, response_schema
from app.explain.recommend import Recommendation, recommend
from app.schema import ChangeAction, EvidenceItem, Explanation, GroundedClaim, RiskAssessment

TEMPLATE_GENERATOR = "template@0.1.0"
MAX_TEMPLATE_CLAIMS = 5
# Template claim order: what most often blocks a change comes first.
CLAIM_PRIORITY = {t: i for i, t in enumerate([
    "risk_class", "config_reference", "dependent_count", "transitive_dependent_count", "observed_use",
    "execution_count", "possible_external_reference", "co_change_count", "recent_commit_count",
    "days_since_last_change", "config_reference_count",
])}


@dataclass(frozen=True)
class SentenceCheck:
    part: str            # "claim" | "uncertainty" | "summary"
    text: str
    cited: list[str]
    verdict: Verdict


@dataclass
class ExplainResult:
    explanation: Explanation
    sheet: FactSheet
    recommendation: Recommendation
    checks: list[SentenceCheck] = field(default_factory=list)   # raw LLM output, judged
    fell_back: bool = False
    notes: list[str] = field(default_factory=list)
    seconds: float = 0.0


def _grounded(text: str, labels: list[str], facts: dict[str, Fact]) -> GroundedClaim:
    ids = list(dict.fromkeys(i for label in labels for i in facts[label].evidence_ids))
    return GroundedClaim(text=text, evidence_ids=ids)


def template_summary(sheet: FactSheet, action: ChangeAction) -> str:
    name = simple_name(sheet.component_id)
    types = {f.evidence_type for f in sheet.facts if f.kind in (FactKind.SIGNAL, FactKind.RISK)}
    points = []
    if "config_reference" in types:
        points.append("runtime configuration still refers to it")
    if {"dependent_count", "transitive_dependent_count"} & types:
        points.append("other classes depend on it")
    if "co_change_count" in types:
        points.append("it usually changes together with other classes")
    observed = [f for f in sheet.of_type("observed_use") if f.kind is FactKind.SIGNAL]
    if any(f.text.startswith("It was observed running") for f in observed):
        points.append("it was seen running during runtime monitoring")
    gaps = sorted({f.source.lower() for f in sheet.facts if f.kind is FactKind.UNCERTAINTY})
    first = (f"Before you {action.value.lower()} {name}, note that " + ", ".join(points) + "."
             if points else f"The collected evidence shows no strong link from {name} to the rest of the system.")
    return first + (f" Some evidence is missing or incomplete ({', '.join(gaps)}), so the picture is not "
                    f"complete." if gaps else "")


def key_labels(sheet: FactSheet) -> set[str]:
    """Facts an explanation must mention: important signals and the risk rating."""
    return {f.label for f in sheet.facts if f.important and f.kind in (FactKind.SIGNAL, FactKind.RISK)}


def template_explanation(sheet: FactSheet, action: ChangeAction, rec: Recommendation) -> Explanation:
    facts = sheet.by_label()
    signals = sorted((f for f in sheet.facts if f.important and f.kind in (FactKind.SIGNAL, FactKind.RISK)),
                     key=lambda f: CLAIM_PRIORITY.get(f.evidence_type, len(CLAIM_PRIORITY)))
    claims = [_grounded(f.text, [f.label], facts) for f in signals[:MAX_TEMPLATE_CLAIMS]]
    if not claims:  # nothing notable: still say what was measured
        claims = [_grounded(f.text, [f.label], facts) for f in sheet.facts if f.kind is FactKind.CONTEXT][:2]
    uncertainties = [_grounded(f.text, [f.label], facts) for f in sheet.facts if f.kind is FactKind.UNCERTAINTY]
    return Explanation(
        component_id=sheet.component_id, action=action, summary=template_summary(sheet, action),
        claims=claims, uncertainties=uncertainties, recommendation=rec.text, checklist=rec.checklist,
        generator=TEMPLATE_GENERATOR, validated=True,
    )


def _llm_explanation(sheet: FactSheet, action: ChangeAction, rec: Recommendation, llm: LlmCall,
                     generator: str, result: ExplainResult) -> Explanation | None:
    facts = sheet.by_label()
    keys = key_labels(sheet)
    reply = llm(SYSTEM_PROMPT, build_prompt(sheet, action, rec.text, keys), response_schema(list(facts)))

    kept: dict[str, list[GroundedClaim]] = {"claim": [], "uncertainty": []}
    covered: set[str] = set()
    for part, key in (("claim", "claims"), ("uncertainty", "uncertainties")):
        for raw in reply.get(key) or []:
            text = str(raw.get("text", "")).strip()
            cited = [str(c) for c in raw.get("cite") or []]
            verdict = check_sentence(text, cited, facts) if text else Verdict(False, ["empty sentence"])
            result.checks.append(SentenceCheck(part, text, cited, verdict))
            if verdict.supported:
                kept[part].append(_grounded(text, cited, facts))
                covered.update(cited)

    summary = str(reply.get("summary", "")).strip()
    summary_verdict = (check_sentence(summary, [], facts, require_citation=False) if summary
                       else Verdict(False, ["empty summary"]))
    # "Blocked" means "do not go ahead" only for removal; for MODIFY it means "keep them working".
    if summary and rec.blockers and action is not ChangeAction.MODIFY and contradicts_block(summary):
        summary_verdict = Verdict(False, [*summary_verdict.reasons,
                                          "contradicts the recommendation (change is blocked)"])
    result.checks.append(SentenceCheck("summary", summary, [], summary_verdict))
    if not summary_verdict.supported:
        summary = template_summary(sheet, action)
        result.notes.append("summary replaced by template")

    if not kept["claim"]:
        return None
    for label in rec.blockers:   # a blocker is never hidden, whatever the model chose to mention
        if label not in covered:
            kept["claim"].append(_grounded(facts[label].text, [label], facts))
            result.notes.append(f"key fact {label} added from template")
    for fact in sheet.facts:
        if fact.kind is FactKind.UNCERTAINTY and fact.label not in covered:
            kept["uncertainty"].append(_grounded(fact.text, [fact.label], facts))
            result.notes.append(f"uncertainty {fact.label} added from template")

    return Explanation(
        component_id=sheet.component_id, action=action, summary=summary, claims=kept["claim"],
        uncertainties=kept["uncertainty"], recommendation=rec.text, checklist=rec.checklist,
        generator=generator, validated=True,
    )


def explain(evidence: list[EvidenceItem], action: ChangeAction, settings: Settings,
            risk: RiskAssessment | None = None, use_llm: bool = True,
            llm: LlmCall | None = None) -> ExplainResult:
    started = time.perf_counter()
    sheet = build_fact_sheet(evidence, settings, risk)
    values = {e.evidence_id: e.value for e in evidence}
    rec = recommend(sheet, action, values, risk.risk_class if risk else None)
    result = ExplainResult(template_explanation(sheet, action, rec), sheet, rec)

    if use_llm:
        generator = f"ollama:{settings.ollama_model}"
        try:
            explanation = _llm_explanation(sheet, action, rec, llm or ollama_call(settings), generator, result)
            if explanation is None:
                result.fell_back = True
                result.notes.append("no LLM claim passed the checker; template used")
            else:
                result.explanation = explanation
        except LlmError as exc:
            result.fell_back = True
            result.notes.append(f"LLM unavailable; template used ({exc})")

    result.seconds = time.perf_counter() - started
    return result
