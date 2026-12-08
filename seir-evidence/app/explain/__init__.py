"""Evidence-grounded explanation and recommendation (Member 5, report §7).

    from app.explain import explain
    result = explain(evidence_items, ChangeAction.DELETE, settings)
    result.explanation   # Explanation contract, every claim cites evidence IDs
"""

from app.explain.explainer import ExplainResult, explain, template_explanation
from app.explain.facts import FactSheet, build_fact_sheet
from app.explain.recommend import Recommendation, recommend

__all__ = ["ExplainResult", "FactSheet", "Recommendation", "build_fact_sheet", "explain",
           "recommend", "template_explanation"]
