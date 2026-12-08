"""Evidence checker: decides, mechanically, whether a sentence is supported.

A claim is SUPPORTED only if all three hold:
  1. it cites at least one fact label, and every label exists        (no invented evidence)
  2. every number in the sentence appears in the cited facts         (no invented figures;
                                                                      a number from an UNcited fact
                                                                      is reported as a wrong citation)
  3. it does not overclaim ("definitely safe", "unused", ...)        (report §7.3: never claim
                                                                      a component is definitely safe)
This is deliberately strict and simple: it cannot judge meaning, but every rejection
has a concrete, explainable reason — which is what the evaluation (report §19) needs.
"""

import re
from dataclasses import dataclass, field

from app.explain.facts import Fact

# A number that is not part of an identifier (so "Base64" or "E3" do not count).
_NUMBER = re.compile(r"(?<![\w.])\d+(?:\.\d+)?(?![\w])")
_LABEL = re.compile(r"\[?\bE\d+\b\]?")

_OVERCLAIMS = [
    re.compile(p, re.IGNORECASE) for p in (
        r"\bdefinitely\b", r"\bcertainly\b", r"\bguarantee", r"\b100\s*%",
        r"\bunused\b", r"\bnever used\b", r"\bnot used\b", r"\bnobody uses\b", r"\bno one uses\b",
        r"(?<!not )(?<!never )\bsafe to (delete|remove)\b", r"\bno risk\b", r"\bzero risk\b",
    )
]


# Words that show a summary holds back instead of telling the reader to go ahead.
_HOLD_BACK = re.compile(r"(\bnot\b|n't\b|\bavoid|\bhold\b|\bwait\b|\bfirst\b|\buntil\b|\bunless\b|\bcaution|"
                        r"\bcareful|\bblocked\b|\bbefore (deleting|removing|deprecating|it is (deleted|removed)))",
                        re.IGNORECASE)


@dataclass(frozen=True)
class Verdict:
    supported: bool
    reasons: list[str] = field(default_factory=list)


def numbers_in(text: str) -> set[float]:
    return {round(float(n), 2) for n in _NUMBER.findall(_LABEL.sub(" ", text))}


def check_sentence(text: str, cited: list[str], facts: dict[str, Fact],
                   require_citation: bool = True) -> Verdict:
    reasons: list[str] = []
    if require_citation and not cited:
        reasons.append("cites no evidence")
    unknown = [label for label in cited if label not in facts]
    if unknown:
        reasons.append(f"cites unknown evidence {unknown}")

    pool = [facts[label] for label in cited if label in facts] if require_citation else list(facts.values())
    allowed = set().union(*(numbers_in(f.text) for f in pool)) if pool else set()
    missing = numbers_in(text) - allowed
    anywhere = set().union(*(numbers_in(f.text) for f in facts.values())) if facts else set()
    if missing - anywhere:
        reasons.append(f"numbers not in any evidence: {sorted(missing - anywhere)}")
    if missing & anywhere:
        reasons.append(f"numbers from uncited evidence: {sorted(missing & anywhere)}")

    for pattern in _OVERCLAIMS:
        match = pattern.search(text)
        if match:
            reasons.append(f"overclaim: '{match.group(0)}'")
    return Verdict(not reasons, reasons)


def contradicts_block(summary: str) -> bool:
    """True if the rules say 'do not do it yet' but the summary has no hold-back wording."""
    return not _HOLD_BACK.search(summary)
