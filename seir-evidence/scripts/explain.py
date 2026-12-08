"""Explain one component from an analyzed snapshot (output of scripts.run_analysis).

Run from seir-evidence/:
    python -m scripts.explain data/spring-projects__spring-petclinic/7080682d3e2a OwnerController --action DELETE
    python -m scripts.explain <snapshot dir> <class> --template          # no LLM (deterministic baseline)
    python -m scripts.explain <snapshot dir> <class> --risk risk.json    # include Member 3's RiskAssessment

The class may be given as a simple name (OwnerController) or fully qualified.
Writes <snapshot dir>/explanations/<class>__<action>.json (Explanation contract).
"""

import argparse
import json
import sys
from pathlib import Path

from app.config import load_settings
from app.explain import explain
from app.schema import ChangeAction, EvidenceItem, RiskAssessment


def load_evidence(snapshot_dir: Path) -> list[EvidenceItem]:
    path = snapshot_dir / "evidence.json"
    if not path.exists():
        sys.exit(f"{path} not found; run scripts.run_analysis first")
    return [EvidenceItem.model_validate(e) for e in json.loads(path.read_text(encoding="utf-8"))]


def resolve_component(evidence: list[EvidenceItem], name: str) -> str:
    ids = sorted({e.component_id for e in evidence})
    if name in ids:
        return name
    matches = [c for c in ids if c.rsplit(".", 1)[-1] == name]
    if len(matches) != 1:
        hint = matches or [c for c in ids if name.lower() in c.lower()][:10]
        sys.exit(f"'{name}' matches {len(matches)} components. Candidates: {hint}")
    return matches[0]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("snapshot_dir", type=Path)
    parser.add_argument("component")
    parser.add_argument("--action", default="DELETE", choices=[a.value for a in ChangeAction])
    parser.add_argument("--template", action="store_true", help="skip the LLM")
    parser.add_argument("--risk", type=Path, help="RiskAssessment JSON for this component")
    parser.add_argument("--show-facts", action="store_true", help="print the facts given to the LLM")
    args = parser.parse_args()

    settings = load_settings()
    evidence = load_evidence(args.snapshot_dir)
    component = resolve_component(evidence, args.component)
    mine = [e for e in evidence if e.component_id == component]
    risk = RiskAssessment.model_validate_json(args.risk.read_text(encoding="utf-8")) if args.risk else None

    result = explain(mine, ChangeAction(args.action), settings, risk, use_llm=not args.template)
    exp = result.explanation

    if args.show_facts:
        print("FACTS")
        for f in result.sheet.facts:
            print(f"  [{f.label}] {f.kind.value:<11} {f.text}")
        print()
    print(f"{component}  -  {exp.action.value}  ({exp.generator}, {result.seconds:.1f}s)")
    print(f"\nSUMMARY\n  {exp.summary}")
    print("\nEVIDENCE")
    for c in exp.claims:
        print(f"  - {c.text}  {c.evidence_ids}")
    print("\nUNCERTAINTIES")
    for c in exp.uncertainties:
        print(f"  - {c.text}  {c.evidence_ids}")
    print(f"\nRECOMMENDATION\n  {exp.recommendation}")
    print("\nCHECKLIST")
    for item in exp.checklist:
        print(f"  [ ] {item}")
    rejected = [c for c in result.checks if not c.verdict.supported]
    if result.checks:
        print(f"\nCHECKER  {len(result.checks) - len(rejected)}/{len(result.checks)} LLM sentences supported")
        for c in rejected:
            print(f"  dropped {c.part}: {c.text!r} -> {'; '.join(c.verdict.reasons)}")
    for note in result.notes:
        print(f"  note: {note}")

    out = args.snapshot_dir / "explanations" / f"{component.rsplit('.', 1)[-1]}__{exp.action.value}.json"
    out.parent.mkdir(exist_ok=True)
    out.write_text(exp.model_dump_json(indent=2), encoding="utf-8")
    print(f"\nwritten   {out}")


if __name__ == "__main__":
    main()
