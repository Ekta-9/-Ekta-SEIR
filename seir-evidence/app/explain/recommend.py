"""Rule-based recommendation + investigation checklist.

Deliberately NOT written by the LLM: the decision of what to do next must be
reproducible and testable. Every checklist line is triggered by a specific fact,
and `cited` records which facts, so a recommendation is as traceable as a claim.

Rules (action-aware):
  blocker   = runtime config reference, direct dependents, or observed runtime use.
              -> DELETE: "do not delete yet"; DEPRECATE: "keep it until they are gone".
  co-change = classes that historically change together with it -> review/test them.
  active    = changed recently -> coordinate with its current contributors.
  gaps      = runtime / static / external evidence missing -> verify by hand.
  risk      = HIGH risk-model rating -> stated first.
"""

from dataclasses import dataclass, field

from app.explain.facts import Fact, FactKind, FactSheet
from app.schema import ChangeAction
from app.schema.common import RiskClass


@dataclass(frozen=True)
class Recommendation:
    text: str
    checklist: list[str] = field(default_factory=list)
    cited: list[str] = field(default_factory=list)   # fact labels the rules fired on
    blockers: list[str] = field(default_factory=list)  # labels of facts that block the change


def _value_of(fact: Fact, sheet_values: dict[str, object]) -> object:
    return sheet_values.get(fact.evidence_ids[0])


def recommend(sheet: FactSheet, action: ChangeAction, values: dict[str, object],
              risk_class: RiskClass | None = None) -> Recommendation:
    """`values` maps evidence_id -> raw value (facts only hold text)."""
    checklist: list[str] = []
    cited: list[str] = []
    blockers: list[str] = []
    blocker_labels: list[str] = []

    def first(evidence_type: str) -> Fact | None:
        found = sheet.of_type(evidence_type)
        return found[0] if found else None

    def num(fact: Fact | None) -> float:
        value = _value_of(fact, values) if fact else None
        return value if isinstance(value, (int, float)) and not isinstance(value, bool) else 0

    # --- blockers -------------------------------------------------------------
    runtime_refs = [f for f in sheet.of_type("config_reference") if f.kind is FactKind.SIGNAL]
    for ref in runtime_refs:
        location = ref.text.split("file ", 1)[-1].split(" references")[0]
        checklist.append(f"Review the configuration reference in {location} [{ref.label}]")
        cited.append(ref.label)
    blocker_labels += [ref.label for ref in runtime_refs]
    if runtime_refs:
        blockers.append(f"{len(runtime_refs)} runtime configuration reference(s)")

    dependents = first("dependent_count")
    if dependents and num(dependents) > 0:
        n = int(num(dependents))
        checklist.append(f"Update or re-test the {n} classes that depend on it directly [{dependents.label}]")
        cited.append(dependents.label)
        blocker_labels.append(dependents.label)
        blockers.append(f"{n} direct dependent(s)")

    observed = first("observed_use")
    if observed and _value_of(observed, values) is True:
        checklist.append(f"Find out who calls it at runtime before changing its behaviour [{observed.label}]")
        cited.append(observed.label)
        blocker_labels.append(observed.label)
        blockers.append("observed runtime use")

    # --- co-change / activity --------------------------------------------------
    co_change = first("co_change_count")
    if co_change and num(co_change) > 0:
        partners = co_change.text.split("most often ", 1)[-1].rstrip(".")
        verb = "Plan to update and test" if action is ChangeAction.MODIFY else "Check"
        checklist.append(f"{verb} the classes that usually change with it: {partners} [{co_change.label}]")
        cited.append(co_change.label)

    recent = first("recent_commit_count")
    if recent and num(recent) > 0:
        checklist.append(f"It is still actively changed; coordinate with its recent contributors "
                         f"[{recent.label}]")
        cited.append(recent.label)

    # --- uncertainties -----------------------------------------------------------
    gap_actions = {
        "RUNTIME": "Check production logs or traces for calls to it",
        "STATIC": "Search the codebase for callers (dependency analysis was not available)",
        "EXTERNAL": "Confirm that no external service or client calls it",
    }
    unknown_sources: list[str] = []
    for fact in sheet.facts:
        if fact.kind is FactKind.UNCERTAINTY and fact.source in gap_actions:
            if action is ChangeAction.MODIFY and fact.source == "RUNTIME":
                continue  # runtime usage matters for removal, much less for an internal edit
            cited.append(fact.label)
            if fact.source.lower() in unknown_sources:
                continue  # one checklist line per source, however many unknowns it has
            checklist.append(f"{gap_actions[fact.source]} [{fact.label}]")
            unknown_sources.append(fact.source.lower())

    # --- headline ----------------------------------------------------------------
    risk_prefix = ""
    risk_fact = first("risk_class")
    if risk_class is RiskClass.HIGH and risk_fact:
        risk_prefix = "The risk model rates this change as high risk. "
        cited.append(risk_fact.label)

    unknown = ", ".join(dict.fromkeys(unknown_sources))
    if action is ChangeAction.DELETE:
        if blockers:
            text = (f"Do not delete it yet: first resolve the {' and '.join(blockers)}, "
                    f"then re-run the analysis.")
        elif unknown:
            text = (f"The collected evidence shows no blocking references, but {unknown} evidence "
                    f"is missing or incomplete; verify it before deleting.")
        else:
            text = "The collected evidence shows no blocking references; delete it with a normal review and test run."
    elif action is ChangeAction.DEPRECATE:
        text = ("Mark it deprecated and keep it until the " + " and ".join(blockers) + " are removed."
                if blockers else
                "Mark it deprecated, point users to the replacement, and confirm nothing still uses it before removal.")
    else:  # MODIFY
        text = ("Modify it together with its usual co-change partners and run their tests."
                if co_change and num(co_change) > 0 else
                "Modify it with a normal review; its history shows no strongly coupled classes.")
        if blockers:
            text += f" Keep the {' and '.join(blockers)} working."

    return Recommendation(risk_prefix + text, checklist, list(dict.fromkeys(cited)), blocker_labels)

