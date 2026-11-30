"""Plausibility gate shared by the offline imports (pure, no I/O).

A seeded row becomes visible to every user the moment it is approved, so it must pass the same
bounds as every other catalog row (the `foods` CHECKs) and its declared energy must agree with the
macros (Atwater factors, same tolerance as Open Food Facts cleaning).
"""

from collections.abc import Mapping

from app.services.catalog.off_cleaning import ETHANOL_DENSITY_G_PER_ML, energy_mismatch
from app.services.sync.nutrients import violation

ENERGY_MISMATCH = "energy_mismatch"
REQUIRED = ("kcal", "protein", "fat", "carbs")
FIELDS = (*REQUIRED, "fiber", "sugar", "salt")


def check_per100(per100: Mapping[str, float | None], *, alcohol_g: float = 0.0) -> str | None:
    """Reason a food must not be imported (a rule name), or None when it is fine."""
    per100 = {name: per100.get(name) for name in FIELDS}
    for name in REQUIRED:
        if per100[name] is None:
            return f"missing_{name}"
    rule = violation(per100)
    if rule is not None:
        return f"implausible_{rule}"
    extras = {"alcohol": alcohol_g / ETHANOL_DENSITY_G_PER_ML, "polyols": 0.0}
    if energy_mismatch(per100, extras):
        return ENERGY_MISMATCH
    return None
