"""Talks to a local Ollama server (free, offline, no API key).

Only the standard library is used. The model is asked for JSON that matches a
schema; the `cite` field is restricted to the fact labels that actually exist, so
the model cannot even spell an invented evidence ID (Ollama structured outputs).
The checker still re-verifies everything — the schema limits form, not truth.
"""

import json
import urllib.error
import urllib.request
from collections.abc import Callable

from app.config import Settings
from app.explain.facts import FactSheet, simple_name
from app.schema import ChangeAction

# (system prompt, user prompt, JSON schema) -> parsed JSON reply
LlmCall = Callable[[str, str, dict], dict]

SYSTEM_PROMPT = """You explain the evidence about one software component to a developer who wants to change it.
Rules you must follow:
1. Use ONLY the numbered facts given. Add no outside knowledge about the code, the project or Java.
2. Every claim and every uncertainty must list, in "cite", the labels (like "E3") of the facts it is based on.
3. Copy numbers exactly as they appear in the cited facts. Never calculate new numbers (no sums, averages or percentages).
4. Never say the component is safe to remove, unused, or risk-free. Missing evidence means "unknown", not "zero".
5. "claims": 2 to 6 sentences. Always cover every fact marked KEY first, then other SIGNAL or RISK facts.
   State what the fact says; do not speculate about what it "suggests".
6. "uncertainties": one sentence for each UNCERTAINTY fact.
7. "summary": 1 or 2 plain-English sentences WITHOUT any numbers, consistent with the recommended next step.
Reply with JSON only."""


def build_prompt(sheet: FactSheet, action: ChangeAction, recommendation: str,
                 key_labels: set[str] = frozenset()) -> str:
    lines = [
        f"Component: {simple_name(sheet.component_id)} ({sheet.component_id})",
        f"Proposed change: {action.value}",
        "Facts:",
        *(f"[{f.label}] ({f.source}, {f.kind.value}{', KEY' if f.label in key_labels else ''}) {f.text}"
          for f in sheet.facts),
        "",
        f"Recommended next step (decided by rules; do not contradict it): {recommendation}",
    ]
    return "\n".join(lines)


def response_schema(labels: list[str]) -> dict:
    sentence = {
        "type": "object",
        "properties": {
            "text": {"type": "string"},
            "cite": {"type": "array", "items": {"type": "string", "enum": labels}, "minItems": 1},
        },
        "required": ["text", "cite"],
    }
    return {
        "type": "object",
        "properties": {
            "summary": {"type": "string"},
            "claims": {"type": "array", "items": sentence},
            "uncertainties": {"type": "array", "items": sentence},
        },
        "required": ["summary", "claims", "uncertainties"],
    }


class LlmError(RuntimeError):
    pass


def ollama_call(settings: Settings) -> LlmCall:
    def call(system: str, user: str, schema: dict) -> dict:
        body = {
            "model": settings.ollama_model,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
            "stream": False,
            "format": schema,
            "options": {"temperature": settings.llm_temperature, "seed": settings.llm_seed},
        }
        request = urllib.request.Request(
            f"{settings.ollama_url.rstrip('/')}/api/chat", data=json.dumps(body).encode("utf-8"),
            headers={"Content-Type": "application/json"},
        )
        try:
            with urllib.request.urlopen(request, timeout=settings.llm_timeout_seconds) as response:
                reply = json.loads(response.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:   # server up, request failed (e.g. out of memory)
            detail = exc.read().decode("utf-8", errors="replace")[:200]
            raise LlmError(f"Ollama returned HTTP {exc.code} for '{settings.ollama_model}': {detail}") from exc
        except (urllib.error.URLError, TimeoutError) as exc:
            raise LlmError(f"Ollama not reachable at {settings.ollama_url} ({exc}); "
                           f"is it running and is '{settings.ollama_model}' pulled?") from exc
        content = reply.get("message", {}).get("content", "")
        try:
            return json.loads(content)
        except json.JSONDecodeError as exc:
            raise LlmError(f"model did not return valid JSON: {content[:200]!r}") from exc

    return call
