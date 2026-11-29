"""Benchmark metrics (docs/ml/benchmark-plan.md section 2).

Name matching: `names_match` is a normalized exact match (casefold, yo->ye, punctuation
stripped, whitespace collapsed). Catalog-based matching will replace it later.
"""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass

from worker.parsing import normalize_name


def names_match(a: str, b: str) -> bool:
    na, nb = normalize_name(a), normalize_name(b)
    return na != "" and na == nb


def _check(pred: Sequence[float], true: Sequence[float]) -> None:
    if len(pred) != len(true) or not pred:
        raise ValueError("need equal-length non-empty sequences")


def mae(pred: Sequence[float], true: Sequence[float]) -> float:
    _check(pred, true)
    return sum(abs(p - t) for p, t in zip(pred, true, strict=True)) / len(pred)


def mape(pred: Sequence[float], true: Sequence[float]) -> float:
    """Mean absolute percentage error as a fraction (0.25 == 25%). true must be > 0."""
    _check(pred, true)
    if any(t <= 0 for t in true):
        raise ValueError("true values must be positive for MAPE")
    return sum(abs(p - t) / t for p, t in zip(pred, true, strict=True)) / len(pred)


def share_within_abs(pred: Sequence[float], true: Sequence[float], tol: float) -> float:
    """Fraction of items with |pred - true| <= tol."""
    _check(pred, true)
    return sum(abs(p - t) <= tol for p, t in zip(pred, true, strict=True)) / len(pred)


def share_within_rel(pred: Sequence[float], true: Sequence[float], tol: float) -> float:
    """Fraction of items with |pred - true| <= tol * true."""
    _check(pred, true)
    return sum(abs(p - t) <= tol * t for p, t in zip(pred, true, strict=True)) / len(pred)


@dataclass(frozen=True)
class NamedGrams:
    name: str
    grams: float


@dataclass(frozen=True)
class ComponentScore:
    recall: float
    precision: float
    matched: int
    grams_mae: float | None
    grams_mape: float | None


def match_components(
    pred: Sequence[NamedGrams], true: Sequence[NamedGrams]
) -> list[tuple[NamedGrams, NamedGrams]]:
    """One-to-one greedy matching by name; each truth item is used at most once."""
    used: set[int] = set()
    pairs: list[tuple[NamedGrams, NamedGrams]] = []
    for p in pred:
        for i, t in enumerate(true):
            if i not in used and names_match(p.name, t.name):
                used.add(i)
                pairs.append((p, t))
                break
    return pairs


def score_components(pred: Sequence[NamedGrams], true: Sequence[NamedGrams]) -> ComponentScore:
    pairs = match_components(pred, true)
    n = len(pairs)
    recall = n / len(true) if true else 1.0
    precision = n / len(pred) if pred else (1.0 if not true else 0.0)
    gm: float | None = None
    gp: float | None = None
    if pairs:
        gm = mae([p.grams for p, _ in pairs], [t.grams for _, t in pairs])
        gp = mape([p.grams for p, _ in pairs], [t.grams for _, t in pairs])
    return ComponentScore(recall, precision, n, gm, gp)
