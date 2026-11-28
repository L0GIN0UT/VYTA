"""Extract, validate and normalize untrusted model output."""

from __future__ import annotations

import json
import math
import re
from typing import Any

from pydantic import ValidationError

from worker.schemas import (
    MAX_DISH_LEN,
    MAX_GRAMS,
    MAX_NAME_LEN,
    MIN_GRAMS,
    RecognitionResult,
)


class ParseError(ValueError):
    """Model output could not be turned into a valid RecognitionResult."""


_WS_RE = re.compile(r"\s+")
_PUNCT_RE = re.compile(r"[^\w\s]", re.UNICODE)


def normalize_name(name: str) -> str:
    """Matching key: casefold, yo->ye, no punctuation, collapsed whitespace."""
    s = name.casefold().replace("ё", "е")
    s = _PUNCT_RE.sub(" ", s)
    return _WS_RE.sub(" ", s).strip()


def extract_json(text: str) -> Any:
    """Find the first JSON object in text (plain, fenced, or surrounded by prose)."""
    decoder = json.JSONDecoder()
    start = text.find("{")
    while start != -1:
        try:
            obj, _ = decoder.raw_decode(text[start:])
        except json.JSONDecodeError:
            start = text.find("{", start + 1)
            continue
        if isinstance(obj, dict):
            return obj
        start = text.find("{", start + 1)
    raise ParseError("no JSON object found in model output")


def _clamp(value: float, lo: float, hi: float) -> float:
    return max(lo, min(hi, value))


def _num(value: Any) -> float | None:
    if isinstance(value, bool) or not isinstance(value, int | float):
        return None
    f = float(value)
    return f if math.isfinite(f) else None


def _normalize(raw: Any) -> dict[str, Any]:
    if not isinstance(raw, dict):
        raise ParseError("top-level JSON value is not an object")
    comps = raw.get("components")
    if not isinstance(comps, list):
        raise ParseError("'components' missing or not a list")

    merged: dict[str, dict[str, Any]] = {}
    for item in comps:
        if not isinstance(item, dict):
            raise ParseError("component is not an object")
        extra = set(item) - {"name", "grams", "confidence"}
        if extra:
            raise ParseError(f"unknown component fields: {sorted(extra)}")
        name = item.get("name")
        grams = _num(item.get("grams"))
        conf = _num(item.get("confidence"))
        if not isinstance(name, str) or grams is None or conf is None:
            raise ParseError("component has invalid name/grams/confidence")
        name = _WS_RE.sub(" ", name).strip()[:MAX_NAME_LEN].strip()
        if not name:
            raise ParseError("component has empty name")
        if grams <= 0:
            continue  # zero/negative weight carries no information
        conf = _clamp(conf, 0.0, 1.0)
        key = normalize_name(name) or name.casefold()
        if key in merged:
            m = merged[key]
            m["grams"] += grams
            m["confidence"] = max(m["confidence"], conf)
        else:
            merged[key] = {"name": name, "grams": grams, "confidence": conf}

    components = [
        {**m, "grams": round(_clamp(m["grams"], MIN_GRAMS, MAX_GRAMS), 1)} for m in merged.values()
    ]
    dish = raw.get("dish")
    if isinstance(dish, str):
        dish = _WS_RE.sub(" ", dish).strip()[:MAX_DISH_LEN].strip()
    return {**raw, "dish": dish, "components": components}


def parse_recognition(text: str) -> RecognitionResult:
    """Full pipeline: extract -> normalize/clamp -> strict validate.

    Numeric values are clamped (grams 1..2000, confidence 0..1); entries with
    non-positive grams are dropped; duplicate names (case/punctuation-insensitive)
    are merged by summing grams. Unknown fields, too many components or an empty
    result raise ParseError.
    """
    normalized = _normalize(extract_json(text))
    try:
        return RecognitionResult.model_validate(normalized)
    except ValidationError as e:
        raise ParseError(f"schema validation failed: {e.error_count()} error(s): {e}") from e
