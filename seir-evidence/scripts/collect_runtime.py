"""Turn OpenTelemetry trace files into RUNTIME evidence for an analyzed snapshot.

Run from seir-evidence/:
    python -m scripts.collect_runtime data/spring-projects__spring-petclinic/818c4136ea97 traces.log \
        --coverage PARTIAL --workload "scripted: owners, pets, visits, vets"
    ... --expected experiments/runtime/petclinic_expected.yaml     # precision / recall (report §7.4)

Writes runtime_evidence.json and runtime_stats.json next to evidence.json, and merges the
RUNTIME items into evidence.json (replacing earlier ones) so scripts.explain uses them.
"""

import argparse
import json
import sys
from pathlib import Path

import yaml

from app.collectors.runtime_traces import build_runtime_evidence, is_observable, observe, read_spans
from app.config import load_settings
from app.schema import RuntimeCoverage, Source


def score(observed: set[str], instrumentable: set[str], used_hidden: set[str]) -> dict:
    """Ground truth = every class the workload uses (instrumentable or not).

    precision              observed classes that really were used / observed classes
    recall_instrumentable  of the classes the tracer CAN see, how many it saw (collector quality)
    recall_all_used        of ALL classes the workload used, how many tracing saw (tracing's reach)
    """
    used = instrumentable | used_hidden

    def ratio(n, d):
        return round(n / d, 3) if d else None

    def short(ids):
        return sorted(c.rsplit(".", 1)[-1] for c in ids)

    return {
        "used_classes": len(used), "instrumentable_used": len(instrumentable), "observed": len(observed),
        "precision": ratio(len(observed & used), len(observed)),
        "recall_instrumentable": ratio(len(observed & instrumentable), len(instrumentable)),
        "recall_all_used": ratio(len(observed & used), len(used)),
        "false_positives": short(observed - used),
        "missed_instrumentable": short(instrumentable - observed),
        "missed_not_instrumentable": short(used_hidden - observed),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("snapshot_dir", type=Path)
    parser.add_argument("traces", type=Path, nargs="+")
    parser.add_argument("--coverage", default="PARTIAL", choices=[c.value for c in RuntimeCoverage])
    parser.add_argument("--workload", default="", help="what the traced run exercised")
    parser.add_argument("--expected", type=Path, help="YAML: expected_components (ground truth)")
    args = parser.parse_args()

    settings = load_settings()
    components = json.loads((args.snapshot_dir / "components.json").read_text(encoding="utf-8"))
    if not components:
        sys.exit("components.json is empty")
    repo_id, snapshot = components[0]["repo_id"], components[0]["snapshot"]
    component_ids = [c["component_id"] for c in components]

    bad_lines: list[str] = []
    obs = observe(read_spans(args.traces, bad_lines), component_ids)
    runtime = build_runtime_evidence(obs, component_ids, repo_id, snapshot, RuntimeCoverage(args.coverage),
                                     settings, args.workload)

    evidence_path = args.snapshot_dir / "evidence.json"
    existing = json.loads(evidence_path.read_text(encoding="utf-8"))
    merged = [e for e in existing if e["source"] != Source.RUNTIME.value] + [e.model_dump(mode="json") for e in runtime]
    evidence_path.write_text(json.dumps(merged, indent=2), encoding="utf-8")
    (args.snapshot_dir / "runtime_evidence.json").write_text(
        json.dumps([e.model_dump(mode="json") for e in runtime], indent=2), encoding="utf-8")

    observable = {c for c in component_ids if is_observable(c, settings)}
    stats = {
        "spans": obs.span_count, "window": [obs.window_start.isoformat(), obs.window_end.isoformat()],
        "coverage": args.coverage, "workload": args.workload,
        "components": len(component_ids), "observable_components": len(observable),
        "observed_components": {c.rsplit(".", 1)[-1]: n for c, n in obs.counts.most_common()},
        "unmapped_span_names": dict(obs.unmapped.most_common(15)),
        "runtime_evidence_items": len(runtime),
        "unparsed_trace_lines": len(bad_lines),   # > 0 means spans were lost (e.g. process killed mid-write)
    }
    if args.expected:
        spec = yaml.safe_load(args.expected.read_text(encoding="utf-8"))
        by_simple = {c.rsplit(".", 1)[-1]: c for c in component_ids}
        expected = {by_simple.get(name, name) for name in spec["expected_components"]}
        used_hidden = {by_simple.get(n, n) for n in spec.get("used_but_not_instrumentable", [])}
        unknown = (expected | used_hidden) - set(component_ids)
        if unknown:
            sys.exit(f"ground-truth classes not in this snapshot: {sorted(unknown)}")
        stats["evaluation"] = score(obs.observed, expected, used_hidden)
        # Used classes the tracer cannot see must be UNKNOWN, never "not used" (report §7.2).
        status = {e.component_id: e.availability.value for e in runtime if e.evidence_type == "observed_use"}
        stats["evaluation"]["observed_use_of_hidden_classes"] = {
            c.rsplit(".", 1)[-1]: status.get(c, "MISSING") for c in sorted(used_hidden)}
    (args.snapshot_dir / "runtime_stats.json").write_text(json.dumps(stats, indent=2), encoding="utf-8")

    print(json.dumps(stats, indent=2))
    print(f"\nwritten   {args.snapshot_dir / 'runtime_evidence.json'} (and merged into evidence.json)")


if __name__ == "__main__":
    main()
