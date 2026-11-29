"""Plausibility of per-100 g values for user-created foods.

Mirrors the client's NutrientPlausibility.violation
(apps/android/shared/src/commonMain/kotlin/app/vyta/shared/food/NutrientPlausibility.kt):
every value finite and >= 0; kcal <= 902; each of protein/fat/carbs/fiber/sugar/salt <= 100 g;
protein + fat + carbs (+ fiber when known) <= 100.5 g ("macros"); sugar <= carbs + 0.5.
The same limits are CHECK constraints on `foods` (see app/models/food.py). Keep the three in sync.
"""

from collections.abc import Mapping

from app.models.food import MAX_GRAMS_PER_100G, MAX_KCAL_PER_100G, SUM_EPSILON_G

MACROS = "macros"
SUGAR = "sugar"
_GRAM_FIELDS = ("protein", "fat", "carbs", "fiber", "sugar", "salt")


def violation(per100: Mapping[str, float | None]) -> str | None:
    """Name of the first violated rule (a field name, "macros" or "sugar"), or None.

    Finiteness and non-negativity are enforced earlier by the payload model; this covers the
    upper bounds and cross-field sums.
    """
    kcal = per100.get("kcal")
    if kcal is not None and kcal > MAX_KCAL_PER_100G:
        return "kcal"
    for name in _GRAM_FIELDS:
        value = per100.get(name)
        if value is not None and value > MAX_GRAMS_PER_100G:
            return name
    protein, fat, carbs = (per100.get(k) or 0.0 for k in ("protein", "fat", "carbs"))
    fiber = per100.get("fiber") or 0.0
    if protein + fat + carbs + fiber > MAX_GRAMS_PER_100G + SUM_EPSILON_G:
        return MACROS
    sugar = per100.get("sugar")
    if sugar is not None and sugar > carbs + SUM_EPSILON_G:
        return SUGAR
    return None


# Snapshot = absolute amounts for the entry's grams. A food's kcal density is at most 9.02/g
# (pure fat) and no nutrient exceeds its own mass. The relative slack absorbs float rounding of
# the client's scaling; the absolute slack absorbs display rounding on tiny portions.
SNAPSHOT_REL_SLACK = 1e-9
SNAPSHOT_MACRO_SUM_REL = 1.005
SNAPSHOT_ABS_SLACK = 0.5
KCAL_PER_G_MAX = MAX_KCAL_PER_100G / 100.0


def snapshot_violation(snapshot: Mapping[str, float | None], grams: float) -> str | None:
    """First violated bound of an entry's nutrient snapshot (a field name or "macros"), or None.

    Unlike per-100 g values there is no sugar <= carbs rule: the client scales and may round
    each field independently.
    """
    kcal = snapshot.get("kcal")
    kcal_cap = KCAL_PER_G_MAX * grams * (1 + SNAPSHOT_REL_SLACK) + SNAPSHOT_ABS_SLACK
    if kcal is not None and kcal > kcal_cap:
        return "kcal"
    gram_cap = grams * (1 + SNAPSHOT_REL_SLACK) + SNAPSHOT_ABS_SLACK
    for name in _GRAM_FIELDS:
        value = snapshot.get(name)
        if value is not None and value > gram_cap:
            return name
    protein, fat, carbs = (snapshot.get(k) or 0.0 for k in ("protein", "fat", "carbs"))
    total = protein + fat + carbs + (snapshot.get("fiber") or 0.0)
    # Same 100.5 g per 100 g as the per-100 rule, scaled to the entry (101.0 at 100 g).
    if total > grams * (MAX_GRAMS_PER_100G + SUM_EPSILON_G) / 100.0 + SNAPSHOT_ABS_SLACK:
        return MACROS
    return None
