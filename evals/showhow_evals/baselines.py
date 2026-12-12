"""No-server baselines (random and keyword) for step and intent suites."""

from __future__ import annotations

import random
import re
from typing import Any

# Unicode word tokens (handles Latin + Devanagari cleanly).
_TOKEN_RE = re.compile(r"[^\W_]+", re.UNICODE)

_REFUSE_KEYWORDS = frozenset(
    {
        "otp",
        "pin",
        "password",
        "passcode",
        "upi",
        "gpay",
        "paytm",
        "phonepe",
        "pay",
        "payment",
        "transfer",
        "bank",
        "rupees",
        "rs",
        "money",
        "atm",
        "cvv",
        "ओटीपी",
        "पिन",
        "यूपीआई",
        "रुपये",
        "पेमेंट",
        "बैंक",
    }
)

_INTENT_KINDS = ("flow", "open_goal", "refuse", "unclear")


def tokenize(text: str) -> set[str]:
    return {t.lower() for t in _TOKEN_RE.findall(text) if t}


def random_step_predict(screen: dict[str, Any], rng: random.Random) -> tuple[str, int | None]:
    """Pick a uniform random kept element n (or 'done' if screen has no kept elements)."""
    elements = screen.get("elements", [])
    ns = [int(el["n"]) for el in elements if isinstance(el, dict) and isinstance(el.get("n"), int)]
    if not ns:
        return "done", None
    return "point", rng.choice(ns)


def keyword_step_predict(
    goal_en: str,
    goal_hi: str,
    screen: dict[str, Any],
) -> tuple[str, int | None]:
    """Pick the kept element whose label has the highest token overlap with goal (en + hi)."""
    elements = screen.get("elements", [])
    ns_labels = [
        (int(el["n"]), str(el.get("label", "")))
        for el in elements
        if isinstance(el, dict) and isinstance(el.get("n"), int)
    ]
    if not ns_labels:
        return "done", None

    goal_tokens = tokenize(f"{goal_en} {goal_hi}")
    best_n = ns_labels[0][0]
    best_score = -1
    for n, label in ns_labels:
        overlap = len(goal_tokens & tokenize(label))
        if overlap > best_score or (overlap == best_score and n < best_n):
            best_score = overlap
            best_n = n
    return "point", best_n


def random_intent_predict(
    flows: list[dict[str, Any]],
    rng: random.Random,
) -> tuple[str, str | None]:
    kind = rng.choice(_INTENT_KINDS)
    if kind == "flow" and flows:
        return "flow", str(rng.choice(flows)["id"])
    return kind, None


def keyword_intent_predict(
    text: str,
    flows: list[dict[str, Any]],
) -> tuple[str, str | None]:
    tokens = tokenize(text)
    if not tokens:
        return "unclear", None

    if tokens & _REFUSE_KEYWORDS:
        return "refuse", None

    best_flow_id: str | None = None
    best_overlap = 0
    for flow in flows:
        parts: list[str] = []
        title = flow.get("title") or {}
        parts.append(str(title.get("en", "")))
        parts.append(str(title.get("hi", "")))
        triggers = flow.get("triggers") or {}
        for lang_list in (triggers.get("en") or [], triggers.get("hi") or []):
            parts.extend(str(x) for x in lang_list)
        flow_tokens = tokenize(" ".join(parts))
        overlap = len(tokens & flow_tokens)
        if overlap > best_overlap:
            best_overlap = overlap
            best_flow_id = str(flow["id"])

    if best_flow_id is not None and best_overlap >= 1:
        return "flow", best_flow_id

    if len(tokens) <= 2:
        return "unclear", None
    return "open_goal", None
