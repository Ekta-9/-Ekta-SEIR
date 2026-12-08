"""Explainer: facts, checker, rule-based recommendations, LLM safety nets (fake LLM, no Ollama)."""

import pytest

from app.config import Settings
from app.explain import build_fact_sheet, explain
from app.explain.checker import check_sentence
from app.explain.facts import FactKind
from app.explain.llm import LlmError
from app.schema import ChangeAction, EvidenceItem, RiskAssessment

SHA = "a" * 40
CID = "com.shop.payment.LegacyPaymentService"
SETTINGS = Settings()


def item(source, evidence_type, value, availability="AVAILABLE", **extra) -> EvidenceItem:
    data = {
        "repo_id": "acme/shop", "snapshot": SHA, "component_id": CID, "source": source,
        "evidence_type": evidence_type, "value": value, "availability": availability,
        "as_of": "2026-09-01T00:00:00Z", "extraction_method": "test@0",
        "provenance": {"commits": [SHA]} if availability == "AVAILABLE" else {},
    }
    if extra.get("window_days"):
        data["window"] = {"start": "2026-06-03T00:00:00Z", "end": "2026-09-01T00:00:00Z"}
    if "files" in extra:
        data["provenance"] = {"files": extra["files"]}
    if "note" in extra:
        data["provenance"] = {**data["provenance"], "note": extra["note"]}
    return EvidenceItem.model_validate(data)


def evidence(with_config_ref=True) -> list[EvidenceItem]:
    items = [
        item("GIT", "recent_commit_count", 2, window_days=True),
        item("GIT", "days_since_last_change", 12),
        item("GIT", "co_change_count", 2, note="partners changed together >= 2 times: "
                                               "com.shop.Billing (5), com.shop.Invoice (2)"),
        item("CONFIG", "config_reference_count", 1 if with_config_ref else 0),
    ]
    if with_config_ref:
        items.append(item("CONFIG", "config_reference", "RUNTIME",
                          files=[{"path": "src/main/resources/application.yml", "line": 42}]))
    return items


def labels_of(sheet, evidence_type):
    return [f.label for f in sheet.of_type(evidence_type)]


# ---- facts -------------------------------------------------------------------

def test_missing_sources_become_explicit_uncertainties():
    sheet = build_fact_sheet(evidence(), SETTINGS)
    gaps = {f.source for f in sheet.facts if f.kind is FactKind.UNCERTAINTY}
    assert gaps == {"STATIC", "RUNTIME", "EXTERNAL"}
    assert all(g.value is None and g.availability == "UNAVAILABLE" for g in sheet.gap_items)


def test_unknown_value_is_never_described_as_zero():
    sheet = build_fact_sheet([item("GIT", "recent_commit_count", None, availability="UNKNOWN")], SETTINGS)
    fact = sheet.facts[0]
    assert fact.kind is FactKind.UNCERTAINTY and "0 " not in fact.text


def test_fact_sheet_is_deterministic_and_labelled_in_order():
    first = build_fact_sheet(evidence(), SETTINGS)
    second = build_fact_sheet(list(reversed(evidence())), SETTINGS)
    assert first == second
    assert [f.label for f in first.facts] == [f"E{i}" for i in range(1, len(first.facts) + 1)]


def test_fact_sheet_rejects_mixed_components():
    other = item("GIT", "days_since_last_change", 1).model_copy(update={"component_id": "com.shop.Other"})
    with pytest.raises(ValueError):
        build_fact_sheet([*evidence(), other], SETTINGS)


def test_risk_output_is_phrased_as_a_model_score_when_uncalibrated():
    risk = RiskAssessment(repo_id="acme/shop", component_id=CID, action="DELETE", risk_class="HIGH",
                          class_scores={"LOW": 0.1, "MEDIUM": 0.2, "HIGH": 0.7}, is_calibrated=False,
                          top_features=[{"feature": "git_recent_commit_count", "value": 2, "contribution": 0.3}],
                          model_version="xgb@1")
    sheet = build_fact_sheet(evidence(), SETTINGS, risk)
    texts = [f.text for f in sheet.facts if f.kind is FactKind.RISK]
    assert "HIGH" in texts[0] and "not a calibrated probability" in texts[0]
    assert "raises the risk" in texts[1]


# ---- checker -----------------------------------------------------------------

@pytest.fixture
def facts():
    return build_fact_sheet(evidence(), SETTINGS).by_label()


def test_checker_accepts_copied_numbers(facts):
    label = next(lb for lb, f in facts.items() if f.evidence_type == "recent_commit_count")
    assert check_sentence("It changed 2 times in the last 90 days.", [label], facts).supported


@pytest.mark.parametrize("text, cite, reason", [
    ("It changed 7 times recently.", "recent_commit_count", "numbers not in any evidence"),
    ("It was last changed 12 days ago.", "recent_commit_count", "numbers from uncited evidence"),
    ("It changed recently.", None, "cites no evidence"),
    ("It is definitely safe to delete.", "recent_commit_count", "overclaim"),
    ("The class is unused.", "recent_commit_count", "overclaim"),
])
def test_checker_rejects_unsupported(facts, text, cite, reason):
    cited = [lb for lb, f in facts.items() if f.evidence_type == cite][:1]
    verdict = check_sentence(text, cited, facts)
    assert not verdict.supported and any(reason in r for r in verdict.reasons)


def test_checker_rejects_unknown_label(facts):
    assert not check_sentence("Something.", ["E99"], facts).supported


def test_checker_allows_cautious_wording_and_identifiers(facts):
    label = next(lb for lb, f in facts.items() if f.evidence_type == "recent_commit_count")
    assert check_sentence("It is not safe to delete Base64Codec yet [E1].", [label], facts).supported


# ---- recommendations -----------------------------------------------------------

def test_delete_with_runtime_config_reference_is_blocked():
    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, use_llm=False)
    assert result.explanation.recommendation.startswith("Do not delete it yet")
    assert any("application.yml line 42" in c for c in result.explanation.checklist)


def test_delete_without_blockers_still_names_missing_evidence():
    result = explain(evidence(with_config_ref=False), ChangeAction.DELETE, SETTINGS, use_llm=False)
    assert "no blocking references" in result.explanation.recommendation
    assert "runtime" in result.explanation.recommendation


def test_modify_points_to_co_change_partners():
    result = explain(evidence(), ChangeAction.MODIFY, SETTINGS, use_llm=False)
    assert "co-change partners" in result.explanation.recommendation
    assert any("Billing" in c for c in result.explanation.checklist)


def test_template_explanation_cites_only_real_or_gap_evidence():
    items = evidence()
    result = explain(items, ChangeAction.DELETE, SETTINGS, use_llm=False)
    known = {e.evidence_id for e in items} | {g.evidence_id for g in result.sheet.gap_items}
    for claim in result.explanation.claims + result.explanation.uncertainties:
        assert set(claim.evidence_ids) <= known
    assert result.explanation.generator.startswith("template")


# ---- LLM path (fake model) -------------------------------------------------------

def fake_llm(reply):
    def call(system, user, schema):
        call.prompt = user
        return reply(schema) if callable(reply) else reply
    return call


def test_llm_supported_claims_kept_and_bad_ones_dropped():
    sheet = build_fact_sheet(evidence(), SETTINGS)
    recent = labels_of(sheet, "recent_commit_count")[0]
    ref = labels_of(sheet, "config_reference")[0]
    llm = fake_llm({
        "summary": "Configuration still refers to it, so check before deleting.",
        "claims": [
            {"text": "It changed 2 times in the last 90 days.", "cite": [recent]},
            {"text": "application.yml line 42 refers to it.", "cite": [ref]},
            {"text": "It changed 40 times last year.", "cite": [recent]},       # invented number
        ],
        "uncertainties": [],
    })
    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=llm)
    exp = result.explanation
    assert exp.generator == f"ollama:{SETTINGS.ollama_model}" and not result.fell_back
    assert [c.text for c in exp.claims] == ["It changed 2 times in the last 90 days.",
                                            "application.yml line 42 refers to it."]
    assert sum(not c.verdict.supported for c in result.checks) == 1
    # uncertainties the model skipped are added back, so gaps are never hidden
    assert len(exp.uncertainties) == 3
    assert "[E" in llm.prompt and "Do not delete it yet" in llm.prompt


def test_llm_summary_with_invented_number_is_replaced():
    sheet = build_fact_sheet(evidence(), SETTINGS)
    recent = labels_of(sheet, "recent_commit_count")[0]
    llm = fake_llm({"summary": "It is used by 57 services.",
                    "claims": [{"text": "It changed 2 times.", "cite": [recent]}], "uncertainties": []})
    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=llm)
    assert "57" not in result.explanation.summary
    assert "summary replaced by template" in result.notes


def test_llm_with_no_supported_claim_falls_back_to_template():
    llm = fake_llm({"summary": "x", "claims": [{"text": "It is unused.", "cite": ["E1"]}], "uncertainties": []})
    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=llm)
    assert result.fell_back and result.explanation.generator.startswith("template")


def test_llm_down_falls_back_to_template():
    def broken(system, user, schema):
        raise LlmError("connection refused")
    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=broken)
    assert result.fell_back and result.explanation.claims


def test_schema_restricts_citations_to_existing_labels():
    seen = {}

    def capture(schema):
        seen["enum"] = schema["properties"]["claims"]["items"]["properties"]["cite"]["items"]["enum"]
        return {"summary": "", "claims": [], "uncertainties": []}

    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=fake_llm(capture))
    assert seen["enum"] == [f.label for f in result.sheet.facts]


def test_summary_that_contradicts_a_blocked_delete_is_replaced():
    sheet = build_fact_sheet(evidence(), SETTINGS)
    recent = labels_of(sheet, "recent_commit_count")[0]
    llm = fake_llm({"summary": "Delete the component, then clean up the configuration.",
                    "claims": [{"text": "It changed 2 times.", "cite": [recent]}], "uncertainties": []})
    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=llm)
    summary_check = next(c for c in result.checks if c.part == "summary")
    assert any("contradicts" in r for r in summary_check.verdict.reasons)
    assert result.explanation.summary.startswith("Before you delete")


def test_blocker_the_model_skipped_is_added_back():
    sheet = build_fact_sheet(evidence(), SETTINGS)
    recent = labels_of(sheet, "recent_commit_count")[0]
    llm = fake_llm({"summary": "Do not delete it yet.",
                    "claims": [{"text": "It changed 2 times.", "cite": [recent]}], "uncertainties": []})
    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=llm)
    assert any("application.yml" in c.text for c in result.explanation.claims)
    assert any("key fact" in n for n in result.notes)


# ---- evaluation scoring (scripts/evaluate_explanations.py) ---------------------------

def test_scores_are_computed_on_raw_llm_output_before_safety_nets():
    from scripts.evaluate_explanations import score

    sheet = build_fact_sheet(evidence(), SETTINGS)
    recent = labels_of(sheet, "recent_commit_count")[0]
    llm = fake_llm({"summary": "Do not delete it yet.", "claims": [
        {"text": "It changed 2 times in the last 90 days.", "cite": [recent]},
        {"text": "It changed 9 times.", "cite": [recent]},                      # hallucinated number
        {"text": "It is unused.", "cite": [recent]},                            # overclaim
    ], "uncertainties": []})
    result = explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=llm)
    s = score(result, is_llm=True)
    assert s["supported_rate"] == pytest.approx(1 / 3)
    assert s["hallucination_rate"] == pytest.approx(1 / 3)
    assert s["overclaim_rate"] == pytest.approx(1 / 3)
    assert s["uncertainty_coverage"] == 0          # the model skipped all three gaps ...
    assert len(result.explanation.uncertainties) == 3   # ... even though the safety net restored them
    keys = len([f for f in sheet.facts if f.important and f.kind in (FactKind.SIGNAL, FactKind.RISK)])
    assert s["evidence_coverage"] == pytest.approx(1 / keys)


def test_llm_that_never_replied_is_not_scored_as_perfect():
    from scripts.evaluate_explanations import score

    def broken(system, user, schema):
        raise LlmError("down")
    s = score(explain(evidence(), ChangeAction.DELETE, SETTINGS, llm=broken), is_llm=True)
    assert s["evidence_coverage"] is None and s["supported_rate"] is None


def test_modify_summary_that_keeps_blockers_working_is_not_a_contradiction():
    sheet = build_fact_sheet(evidence(), SETTINGS)
    recent = labels_of(sheet, "recent_commit_count")[0]
    llm = fake_llm({"summary": "Modify it and keep the configuration reference working.",
                    "claims": [{"text": "It changed 2 times.", "cite": [recent]}], "uncertainties": []})
    result = explain(evidence(), ChangeAction.MODIFY, SETTINGS, llm=llm)
    assert result.explanation.summary == "Modify it and keep the configuration reference working."
