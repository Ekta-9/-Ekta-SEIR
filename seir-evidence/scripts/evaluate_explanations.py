"""Evaluate the evidence-grounded explainer (Data & Evolution report §19, Full report §7.5).

Run from seir-evidence/ (Ollama running, models pulled):
    python -m scripts.evaluate_explanations
    python -m scripts.evaluate_explanations --models template llama3.2:3b qwen2.5:3b --repeats 2
    python -m scripts.evaluate_explanations --models qwen2.5:7b --limit 6 --repeats 1     # slow model

Sample: fixed, stratified, seeded (no cherry-picking). From each analyzed snapshot it takes
components in three strata — runtime config reference / co-change partners only / neither —
and alternates DELETE and MODIFY. Test classes are excluded.

Every metric is computed on the RAW model output, BEFORE the safety nets repair it:
  evidence coverage     key facts cited by a supported sentence / key facts
  supported-claim rate  supported claim+uncertainty sentences / all such sentences
  hallucination rate    sentences with a number/citation found in NO evidence / all sentences
  wrong-citation rate   sentences using a real number from a fact they did not cite / all sentences
  copy rate             supported sentences that are near-verbatim copies of a fact (>= 0.9 similar)
  overclaim rate        sentences that overclaim ("unused", "definitely safe") / all sentences
  uncertainty coverage  uncertainty facts cited by a supported sentence / uncertainty facts
  bad summary rate      summaries rejected (invented number, overclaim, contradicts a block)
  consistency           repeat runs on the same input: same cited-fact set (Jaccard) / same text
  fallback rate         cases where nothing usable came back and the template was used
Results are appended per case to results.jsonl, so an interrupted run resumes where it stopped.
Also writes human_rating.csv: a blind sheet for teammates to rate usefulness 1-5 (§19 step 7).
"""

import argparse
import csv
import json
import random
import statistics
from difflib import SequenceMatcher
from dataclasses import replace
from pathlib import Path

from app.config import load_settings
from app.explain import explain
from app.explain.explainer import key_labels
from app.explain.facts import FactKind
from app.schema import ChangeAction, EvidenceItem

DEFAULT_SNAPSHOTS = [
    "spring-projects__spring-petclinic/7080682d3e2a",
    "spring-petclinic__spring-petclinic-microservices/aefaf7fa9eb0",
    "apache__commons-lang/29624cdb50ec",
]
DEFAULT_MODELS = ["template", "llama3.2:3b", "qwen2.5:3b"]
PER_STRATUM = 2
SEED = 42
TEST_SUFFIXES = ("Test", "Tests", "IT", "TestCase")
HALLUCINATION_MARKERS = ("numbers not in any evidence", "cites unknown evidence")
MISCITE_MARKERS = ("numbers from uncited evidence",)
# A sentence this similar to its cited fact is a copy, not an explanation.
COPY_SIMILARITY = 0.9


# ---- sample ------------------------------------------------------------------

def _stratum(items: list[EvidenceItem]) -> str:
    if any(e.evidence_type == "config_reference" and e.value == "RUNTIME" for e in items):
        return "config_ref"
    if any(e.evidence_type == "co_change_count" and (e.value or 0) > 0 for e in items):
        return "co_change"
    return "quiet"


def build_sample(data_dir: Path, snapshots: list[str], per_stratum: int) -> list[dict]:
    rng = random.Random(SEED)
    cases = []
    for snap in snapshots:
        raw = json.loads((data_dir / snap / "evidence.json").read_text(encoding="utf-8"))
        by_component: dict[str, list[EvidenceItem]] = {}
        for record in raw:
            item = EvidenceItem.model_validate(record)
            by_component.setdefault(item.component_id, []).append(item)
        strata: dict[str, list[str]] = {}
        for cid in sorted(by_component):
            if cid.rsplit(".", 1)[-1].endswith(TEST_SUFFIXES):
                continue  # "delete this test class" is not a meaningful change-risk question
            strata.setdefault(_stratum(by_component[cid]), []).append(cid)
        for name in ("config_ref", "co_change", "quiet"):
            members = strata.get(name, [])
            for i, cid in enumerate(rng.sample(members, min(per_stratum, len(members)))):
                action = ChangeAction.DELETE if i % 2 == 0 else ChangeAction.MODIFY
                cases.append({"case_id": f"{snap.split('/')[0]}:{cid.rsplit('.', 1)[-1]}:{action.value}",
                              "snapshot": snap, "component_id": cid, "stratum": name,
                              "action": action.value, "evidence": by_component[cid]})
    return cases


# ---- scoring -----------------------------------------------------------------

def _is_copy(check, sheet) -> bool:
    facts = sheet.by_label()
    return any(SequenceMatcher(None, check.text.lower(), facts[label].text.lower()).ratio() >= COPY_SIMILARITY
               for label in check.cited if label in facts)


def score(result, is_llm: bool) -> dict:
    sheet = result.sheet
    keys = key_labels(sheet)
    uncertain = {f.label for f in sheet.facts if f.kind is FactKind.UNCERTAINTY}
    sentences = [c for c in result.checks if c.part in ("claim", "uncertainty")]
    summary = next((c for c in result.checks if c.part == "summary"), None)
    supported_labels = {label for c in sentences if c.verdict.supported for label in c.cited}

    def rate(n, d):
        return n / d if d else None

    def any_reason(check, markers):
        return any(m in r for r in check.verdict.reasons for m in markers)

    if is_llm and not result.checks:  # LLM never replied: no output to judge (counted as fallback)
        return {"sentences": 0, "evidence_coverage": None, "supported_rate": None, "hallucination_rate": None,
                "miscite_rate": None, "overclaim_rate": None, "copy_rate": None,
                "uncertainty_coverage": None, "bad_summary": None, "cited": []}
    if not result.checks:  # template: score the final output
        cited = {lb for lb, f in sheet.by_label().items()
                 for c in result.explanation.claims + result.explanation.uncertainties
                 if set(f.evidence_ids) & set(c.evidence_ids)}
        return {"sentences": len(result.explanation.claims) + len(result.explanation.uncertainties),
                "evidence_coverage": rate(len(keys & cited), len(keys)),
                "supported_rate": 1.0, "hallucination_rate": 0.0, "miscite_rate": 0.0,
                "overclaim_rate": 0.0, "copy_rate": 1.0,
                "uncertainty_coverage": rate(len(uncertain & cited), len(uncertain)),
                "bad_summary": False, "cited": sorted(cited)}
    return {
        "sentences": len(sentences),
        "evidence_coverage": rate(len(keys & supported_labels), len(keys)),
        "supported_rate": rate(sum(c.verdict.supported for c in sentences), len(sentences)),
        "hallucination_rate": rate(sum(any_reason(c, HALLUCINATION_MARKERS) for c in sentences), len(sentences)),
        "miscite_rate": rate(sum(any_reason(c, MISCITE_MARKERS) for c in sentences), len(sentences)),
        "overclaim_rate": rate(sum(any_reason(c, ("overclaim",)) for c in sentences), len(sentences)),
        "copy_rate": rate(sum(_is_copy(c, sheet) for c in sentences if c.verdict.supported),
                          sum(c.verdict.supported for c in sentences)),
        "uncertainty_coverage": rate(len(uncertain & supported_labels), len(uncertain)),
        "bad_summary": bool(summary and not summary.verdict.supported),
        "cited": sorted(supported_labels),
    }


def run_case(case: dict, model: str, run: int, settings) -> dict:
    use_llm = model != "template"
    cfg = replace(settings, ollama_model=model) if use_llm else settings
    result = explain(case["evidence"], ChangeAction(case["action"]), cfg, use_llm=use_llm)
    return {
        "case_id": case["case_id"], "stratum": case["stratum"], "model": model, "run": run,
        "fell_back": result.fell_back, "seconds": round(result.seconds, 2), "notes": result.notes,
        "rejected": [{"part": c.part, "text": c.text, "cited": c.cited, "reasons": c.verdict.reasons}
                     for c in result.checks if not c.verdict.supported],
        "explanation": result.explanation.model_dump(mode="json"),
        **score(result, use_llm),
    }


# ---- report ------------------------------------------------------------------

def _mean(values):
    values = [v for v in values if v is not None]
    return statistics.mean(values) if values else None


def _jaccard(a, b):
    a, b = set(a), set(b)
    return len(a & b) / len(a | b) if a | b else 1.0


def summarize(rows: list[dict], models: list[str]) -> str:
    def pct(v):
        return "-" if v is None else f"{v:.0%}"

    lines = [
        "| Generator | Cases | Sentences / case | Evidence coverage | Supported | Hallucination | Wrong citation | "
        "Overclaim | Uncertainty coverage | Bad summary | Copied | Fallback | Consistency (facts / text) | Mean time |",
        "|---|---|---|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    for model in models:
        mine = [r for r in rows if r["model"] == model]
        first = [r for r in mine if r["run"] == 1]
        if not first:
            continue
        pairs = [(r1, r2) for r1 in first for r2 in mine if r2["run"] == 2 and r2["case_id"] == r1["case_id"]]
        consistency = "-" if not pairs else (
            f"{_mean([_jaccard(a['cited'], b['cited']) for a, b in pairs]):.2f} / "
            f"{_mean([a['explanation'] == b['explanation'] for a, b in pairs]):.0%}")
        lines.append(
            f"| {model} | {len(first)} | {_mean([r['sentences'] for r in first]):.1f} | "
            f"{pct(_mean([r['evidence_coverage'] for r in first]))} | "
            f"{pct(_mean([r['supported_rate'] for r in first]))} | "
            f"{pct(_mean([r['hallucination_rate'] for r in first]))} | "
            f"{pct(_mean([r['miscite_rate'] for r in first]))} | "
            f"{pct(_mean([r['overclaim_rate'] for r in first]))} | "
            f"{pct(_mean([r['uncertainty_coverage'] for r in first]))} | "
            f"{pct(_mean([r['bad_summary'] for r in first]))} | {pct(_mean([r['copy_rate'] for r in first]))} | "
            f"{pct(_mean([r['fell_back'] for r in first]))} | "
            f"{consistency} | {_mean([r['seconds'] for r in first]):.1f}s |")

    rejected = [(r["model"], x) for r in rows if r["run"] == 1 for x in r["rejected"]]
    lines += ["", f"Rejected sentences (first runs): {len(rejected)}", ""]
    reasons: dict[str, int] = {}
    for _, x in rejected:
        for reason in x["reasons"]:
            key = reason.split(":")[0]
            reasons[key] = reasons.get(key, 0) + 1
    lines += [f"- {k}: {v}" for k, v in sorted(reasons.items(), key=lambda kv: -kv[1])]
    lines += ["", "Examples:"]
    lines += [f"- `{m}` {x['part']}: \"{x['text']}\" -> {'; '.join(x['reasons'])}" for m, x in rejected[:12]]
    return "\n".join(lines)


def write_rating_sheet(rows: list[dict], path: Path) -> None:
    """Blind sheet: generator hidden behind a letter, order shuffled with a fixed seed."""
    first = [r for r in rows if r["run"] == 1]
    random.Random(SEED).shuffle(first)
    key = {}
    with path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(["item", "case", "summary", "claims", "uncertainties", "recommendation",
                         "useful_1_to_5", "rater_note"])
        for i, r in enumerate(first, start=1):
            e = r["explanation"]
            key[i] = r["model"]
            writer.writerow([i, r["case_id"], e["summary"], " | ".join(c["text"] for c in e["claims"]),
                             " | ".join(c["text"] for c in e["uncertainties"]), e["recommendation"], "", ""])
    path.with_name("human_rating_key.json").write_text(json.dumps(key, indent=2), encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--models", nargs="+", default=DEFAULT_MODELS)
    parser.add_argument("--snapshots", nargs="+", default=DEFAULT_SNAPSHOTS)
    parser.add_argument("--per-stratum", type=int, default=PER_STRATUM)
    parser.add_argument("--repeats", type=int, default=2, help="runs per case (2 = consistency check)")
    parser.add_argument("--limit", type=int, help="only the first N cases (for slow models)")
    parser.add_argument("--out", type=Path, help="default: data/explanation_eval")
    args = parser.parse_args()

    settings = load_settings()
    out = args.out or settings.data_dir / "explanation_eval"
    out.mkdir(parents=True, exist_ok=True)
    results_path = out / "results.jsonl"
    rows = ([json.loads(line) for line in results_path.read_text(encoding="utf-8").splitlines() if line]
            if results_path.exists() else [])
    done = {(r["case_id"], r["model"], r["run"]) for r in rows}

    cases = build_sample(settings.data_dir, args.snapshots, args.per_stratum)
    print(f"{len(cases)} cases: " + ", ".join(
        f"{s}={sum(c['stratum'] == s for c in cases)}" for s in ("config_ref", "co_change", "quiet")))

    with results_path.open("a", encoding="utf-8") as sink:
        for model in args.models:
            repeats = 1 if model == "template" else args.repeats
            for case in cases[: args.limit]:
                for run in range(1, repeats + 1):
                    if (case["case_id"], model, run) in done:
                        continue
                    row = run_case(case, model, run, settings)
                    rows.append(row)
                    sink.write(json.dumps(row) + "\n")
                    sink.flush()
                    print(f"  {model:<14} run {run}  {case['case_id']:<70} "
                          f"cov={row['evidence_coverage'] if row['evidence_coverage'] is None else round(row['evidence_coverage'], 2)} "
                          f"halluc={row['hallucination_rate']}  {row['seconds']}s{'  FALLBACK' if row['fell_back'] else ''}")

    models = list(dict.fromkeys([*DEFAULT_MODELS, *args.models, *(r["model"] for r in rows)]))
    report = summarize(rows, models)
    (out / "summary.md").write_text(report + "\n", encoding="utf-8")
    write_rating_sheet(rows, out / "human_rating.csv")
    print("\n" + report)
    print(f"\nwritten   {out}")


if __name__ == "__main__":
    main()
