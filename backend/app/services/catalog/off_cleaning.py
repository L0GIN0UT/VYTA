"""Turns an untrusted Open Food Facts product into VYTA's per-100 g food (pure, no I/O).

OFF is crowd-sourced: values can be missing, in the wrong unit, per serving, or plain wrong. A
product is `approved` (visible to every user) only if the four required nutrients are present,
physically plausible and consistent with the declared energy; otherwise it is quarantined for
review and the flags say why. Only as-sold `*_100g` values are used, never `*_prepared_*` or
`*_serving`.
"""

import html
import math
import re
from collections.abc import Mapping
from dataclasses import dataclass
from typing import Any

from app.core.text import strip_unsafe
from app.models.food import MAX_UNIT_GRAMS
from app.models.recipe import MAX_NAME_LENGTH
from app.services.sync.nutrients import violation

KJ_PER_KCAL = 4.184  # thermochemical calorie
# Energy conversion factors, kcal/g (EU Regulation 1169/2011 Annex XIV): protein 4, fat 9,
# carbohydrate (excluding polyols) 4, fibre 2, alcohol 7, polyols 2.4. EU "carbohydrate" includes
# polyols, so the polyol share is priced at 2.4 instead of 4, never both.
KCAL_PER_G_PROTEIN = 4.0
KCAL_PER_G_FAT = 9.0
KCAL_PER_G_CARBS = 4.0
KCAL_PER_G_FIBER = 2.0
KCAL_PER_G_ALCOHOL = 7.0
KCAL_PER_G_POLYOLS = 2.4
# OFF's alcohol_100g is % vol; grams of ethanol per 100 ml = %vol x density (0.789 g/ml at 20 C).
ETHANOL_DENSITY_G_PER_ML = 0.789
# OFF's last_modified_t is epoch seconds; anything beyond 2^31 (year 2038) is treated as garbage.
MAX_LAST_MODIFIED_S = 2**31
# Declared energy must be within max(15 %, 20 kcal) of the Atwater sum. Empirical threshold (not a
# legal tolerance): wide enough for rounded labels and factor differences, narrow enough to catch
# kJ/kcal mix-ups; the absolute floor covers near-zero products.
ENERGY_TOLERANCE_REL = 0.15
ENERGY_TOLERANCE_ABS_KCAL = 20.0
# Prefer the "fibre is inside carbohydrates" reading only if it fits clearly better (label values
# are rounded, so a 1-2 kcal difference is noise).
FIBER_FIT_MARGIN_KCAL = 2.0
# Salt = sodium x 2.5 (EU Regulation 1169/2011 Annex I footnote). Disagreement of declared salt and
# sodium above 10 % (and 0.05 g, to ignore trace noise) is flagged.
SALT_PER_SODIUM = 2.5
SALT_INCONSISTENCY_REL = 0.10
SALT_INCONSISTENCY_ABS_G = 0.05
# Countries whose labels count fibre inside total carbohydrate (US FDA, Health Canada).
FIBER_IN_CARBS_COUNTRIES = frozenset({"en:united-states", "en:canada"})
VOLUME_UNITS = frozenset({"ml", "cl", "l"})
MASS_OR_VOLUME_UNITS = frozenset({"", "g", "ml"})

UNIT_SERVING = "порция"
UNIT_PACKAGE = "упаковка"

REQUIRED = ("kcal", "protein", "fat", "carbs")
_OPTIONAL = ("fiber", "sugar", "salt")
_MARKUP = re.compile(r"<[^>]*>")


@dataclass(frozen=True)
class CleanedUnit:
    name: str
    grams: float


@dataclass(frozen=True)
class CleanedProduct:
    name: str | None
    brand: str | None
    per100: dict[str, float | None]
    units: tuple[CleanedUnit, ...]
    flags: tuple[str, ...]
    off_last_modified: int | None
    approved: bool

    @property
    def storable(self) -> bool:
        """Can be kept as a (quarantined) catalog row: the NOT NULL columns have values."""
        return self.name is not None and all(self.per100[k] is not None for k in REQUIRED)


def _number(value: object) -> float | None:
    if isinstance(value, bool) or not isinstance(value, int | float | str):
        return None
    try:
        number = float(value)
    except (ValueError, OverflowError):
        return None
    return number if math.isfinite(number) and number >= 0 else None


def _text(value: object) -> str | None:
    if not isinstance(value, str):
        return None
    text = _MARKUP.sub(" ", html.unescape(value))
    text = strip_unsafe(text)
    return text[:MAX_NAME_LENGTH].strip() or None


def _first_brand(value: object) -> str | None:
    if not isinstance(value, str):
        return None
    for part in value.split(","):
        brand = _text(part)
        if brand:
            return brand
    return None


def _name(product: Mapping[str, Any]) -> str | None:
    for key in ("product_name_ru", "product_name", "generic_name_ru"):
        name = _text(product.get(key))
        if name:
            return name
    return None


def _atwater(
    per100: Mapping[str, float | None],
    extras: Mapping[str, float | None],
    *,
    carbs: float | None = None,
    fiber_kcal_per_g: float = KCAL_PER_G_FIBER,
) -> float:
    """Energy implied by the macros. `carbs` includes polyols (EU labels)."""
    total_carbs = per100["carbs"] if carbs is None else carbs
    polyols = extras["polyols"] or 0.0
    alcohol_g = (extras["alcohol"] or 0.0) * ETHANOL_DENSITY_G_PER_ML
    return (
        KCAL_PER_G_PROTEIN * (per100["protein"] or 0.0)
        + KCAL_PER_G_FAT * (per100["fat"] or 0.0)
        + KCAL_PER_G_CARBS * max(0.0, (total_carbs or 0.0) - polyols)
        + KCAL_PER_G_POLYOLS * polyols
        + fiber_kcal_per_g * (per100["fiber"] or 0.0)
        + KCAL_PER_G_ALCOHOL * alcohol_g
    )


def _energy(nutriments: Mapping[str, Any], flags: list[str]) -> float | None:
    kcal = _number(nutriments.get("energy-kcal_100g"))
    if kcal is not None:
        return kcal
    kj = _number(nutriments.get("energy-kj_100g"))
    if kj is None:
        kj = _number(nutriments.get("energy_100g"))  # OFF's generic energy is kJ
    if kj is None:
        return None
    flags.append("energy_from_kj")
    return kj / KJ_PER_KCAL


def _salt(nutriments: Mapping[str, Any], flags: list[str]) -> float | None:
    salt = _number(nutriments.get("salt_100g"))
    sodium = _number(nutriments.get("sodium_100g"))
    expected = None if sodium is None else sodium * SALT_PER_SODIUM
    if salt is None:
        if expected is not None:
            flags.append("salt_from_sodium")
        return expected
    if expected is not None:
        gap = abs(salt - expected)
        if gap > SALT_INCONSISTENCY_ABS_G and gap > SALT_INCONSISTENCY_REL * max(salt, expected):
            flags.append("salt_inconsistent")
    return salt


def _countries(product: Mapping[str, Any]) -> set[str]:
    tags = product.get("countries_tags")
    return {t for t in tags if isinstance(t, str)} if isinstance(tags, list) else set()


def _fiber_adjusted_carbs(
    per100: Mapping[str, float | None],
    extras: Mapping[str, float | None],
    countries: set[str],
    flags: list[str],
) -> float | None:
    """Carbs without fibre if the label counts fibre inside carbohydrate, else None."""
    carbs, fiber = per100["carbs"], per100["fiber"]
    if carbs is None or not fiber:
        return None
    adjusted = max(0.0, carbs - fiber)
    if countries and countries <= FIBER_IN_CARBS_COUNTRIES:
        return adjusted
    if countries and not countries & FIBER_IN_CARBS_COUNTRIES:
        return None
    # Unknown or mixed origin: let the declared energy decide which reading fits.
    kcal = per100["kcal"]
    if kcal is None or per100["protein"] is None or per100["fat"] is None:
        return None
    separate = abs(kcal - _atwater(per100, extras))  # EU: fibre on top of carbohydrate
    inside_at_2 = abs(kcal - _atwater(per100, extras, carbs=adjusted))
    inside_at_4 = abs(kcal - _atwater(per100, extras, fiber_kcal_per_g=0.0))
    best_inside = min(inside_at_2, inside_at_4)
    if best_inside + FIBER_FIT_MARGIN_KCAL < separate:
        return adjusted
    if best_inside < separate + FIBER_FIT_MARGIN_KCAL:
        flags.append("carbs_fiber_ambiguous")  # kept as declared, but the data cannot tell
    return None


def _units(product: Mapping[str, Any]) -> tuple[CleanedUnit, ...]:
    units: list[CleanedUnit] = []
    for name, qty_key, unit_key in (
        (UNIT_SERVING, "serving_quantity", "serving_quantity_unit"),
        (UNIT_PACKAGE, "product_quantity", "product_quantity_unit"),
    ):
        grams = _number(product.get(qty_key))
        unit = product.get(unit_key)
        unit_ok = unit is None or (isinstance(unit, str) and unit.lower() in MASS_OR_VOLUME_UNITS)
        if grams is not None and 0 < grams <= MAX_UNIT_GRAMS and unit_ok:
            units.append(CleanedUnit(name, grams))
    return tuple(units)


def _per_100ml(product: Mapping[str, Any]) -> bool:
    return any(
        isinstance(u, str) and u.lower() in VOLUME_UNITS
        for u in (product.get("product_quantity_unit"), product.get("serving_quantity_unit"))
    )


def _modified(product: Mapping[str, Any]) -> int | None:
    value = _number(product.get("last_modified_t"))
    return None if value is None else int(min(value, MAX_LAST_MODIFIED_S))


def clean_product(product: Mapping[str, Any]) -> CleanedProduct:
    raw = product.get("nutriments")
    nutriments: Mapping[str, Any] = raw if isinstance(raw, dict) else {}
    flags: list[str] = []
    per100: dict[str, float | None] = {
        "kcal": _energy(nutriments, flags),
        "protein": _number(nutriments.get("proteins_100g")),
        "fat": _number(nutriments.get("fat_100g")),
        "carbs": _number(nutriments.get("carbohydrates_100g")),
        "fiber": _number(nutriments.get("fiber_100g")),
        "sugar": _number(nutriments.get("sugars_100g")),
        "salt": _salt(nutriments, flags),
    }
    extras = {
        "alcohol": _number(nutriments.get("alcohol_100g")),
        "polyols": _number(nutriments.get("polyols_100g")),
    }
    adjusted = _fiber_adjusted_carbs(per100, extras, _countries(product), flags)
    if adjusted is not None:
        per100["carbs"] = adjusted
        flags.append("carbs_fiber_adjusted")
    per_100ml = _per_100ml(product)
    if per_100ml:
        flags.append("per_100ml")

    name = _name(product)
    problems = [f"missing_{k}" for k in REQUIRED if per100[k] is None]
    if name is None:
        problems.append("missing_name")
    if not problems and not per_100ml and _all_zero(per100):
        problems.append("all_zero")  # an empty label is far more likely missing data than reality
    if not problems:
        rule = violation(per100)
        if rule is not None:
            problems.append(f"implausible_{rule}")
        elif _energy_mismatch(per100, extras):
            problems.append("energy_mismatch")
    flags = [*flags, *problems]
    return CleanedProduct(
        name=name,
        brand=_first_brand(product.get("brands")),
        per100=per100,
        units=_units(product),
        flags=tuple(flags),
        off_last_modified=_modified(product),
        approved=not problems,
    )


def _all_zero(per100: Mapping[str, float | None]) -> bool:
    return all(per100[k] == 0.0 for k in REQUIRED)


def _energy_mismatch(
    per100: Mapping[str, float | None], extras: Mapping[str, float | None]
) -> bool:
    kcal = per100["kcal"] or 0.0
    tolerance = max(ENERGY_TOLERANCE_REL * kcal, ENERGY_TOLERANCE_ABS_KCAL)
    return abs(kcal - _atwater(per100, extras)) > tolerance
