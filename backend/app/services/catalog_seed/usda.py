"""Reads per-100 g nutrients from a USDA FoodData Central CSV download (untrusted input).

`path` is the unpacked directory or the .zip of a dataset (SR Legacy, Foundation Foods) holding
`food_nutrient.csv`. The file is streamed once and only the wanted foods are kept. USDA values
are public domain (CC0 1.0); nothing here executes or evaluates the data.
"""

import csv
import io
import zipfile
from collections.abc import Collection, Iterator
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import TextIO

from app.services.catalog_seed.sanity import check_per100

FOOD_NUTRIENT_FILE = "food_nutrient.csv"
# Food-specific Atwater factors: conversion_factor ids per food, and the factors per id.
CONVERSION_FACTOR_FILE = "food_nutrient_conversion_factor.csv"
CALORIE_FACTOR_FILE = "food_calorie_conversion_factor.csv"
# FoodData_Central nutrient ids (nutrient.csv). Energy: SR Legacy uses 1008, Foundation Foods
# publishes Atwater energy (2047 general, 2048 specific factors) instead.
KCAL_IDS = (1008, 2047, 2048)
PROTEIN_ID = 1003
FAT_ID = 1004
CARBS_BY_DIFFERENCE_ID = 1005
FIBER_ID = 1079
SUGARS_IDS = (2000, 1063)  # "Sugars, Total" (SR Legacy / Foundation) and the NLEA variant
SODIUM_MG_ID = 1093
ALCOHOL_G_ID = 1018
# Salt = sodium x 2.5 (EU Regulation 1169/2011 Annex I footnote), sodium is in mg.
SALT_PER_SODIUM = 2.5
MG_PER_G = 1000.0
# USDA reports carbohydrate "by difference", fibre included; VYTA stores carbs without fibre
# (fibre is a separate field, as with Open Food Facts), so fibre is subtracted.


class UsdaFormatError(ValueError):
    """The dataset is not a FoodData Central CSV download."""


@dataclass(frozen=True)
class UsdaNutrients:
    kcal: float | None
    protein: float | None
    fat: float | None
    carbs_by_difference: float | None
    fiber: float | None
    sugar: float | None
    sodium_mg: float | None
    alcohol_g: float | None
    # (protein, fat, carbohydrate-by-difference) kcal/g of this food (USDA specific Atwater).
    atwater: tuple[float, float, float] | None = None

    def specific_kcal(self) -> float | None:
        if self.atwater is None or None in (self.protein, self.fat, self.carbs_by_difference):
            return None
        pf, ff, cf = self.atwater
        return (
            pf * (self.protein or 0.0)
            + ff * (self.fat or 0.0)
            + cf * (self.carbs_by_difference or 0.0)
        )

    def per100(self) -> dict[str, float | None]:
        """VYTA per-100 g values (carbs without fibre, sugar capped by carbs, salt from sodium)."""
        fiber = self.fiber
        carbs = self.carbs_by_difference
        if carbs is not None:
            carbs = max(0.0, carbs - (fiber or 0.0))
        sugar = self.sugar
        if sugar is not None and carbs is not None and sugar > carbs:
            sugar = carbs  # by-difference noise: the sub-total cannot exceed the total
        salt = None if self.sodium_mg is None else self.sodium_mg / MG_PER_G * SALT_PER_SODIUM
        return {
            "kcal": self.kcal,
            "protein": self.protein,
            "fat": self.fat,
            "carbs": carbs,
            "fiber": fiber,
            "sugar": sugar,
            "salt": salt,
        }

    def rejection(self) -> str | None:
        return check_per100(
            self.per100(), alcohol_g=self.alcohol_g or 0.0, specific_kcal=self.specific_kcal()
        )


@contextmanager
def _open_member(path: Path, name: str) -> Iterator[TextIO]:
    if path.is_dir():
        with (path / name).open(encoding="utf-8", newline="") as handle:
            yield handle
        return
    with zipfile.ZipFile(path) as archive:
        matches = [n for n in archive.namelist() if n == name or n.endswith("/" + name)]
        if not matches:
            raise UsdaFormatError(f"{name} not found in {path.name}")
        with archive.open(matches[0]) as raw:
            yield io.TextIOWrapper(raw, encoding="utf-8", newline="")


def _number(value: str) -> float | None:
    try:
        number = float(value)
    except ValueError:
        return None
    return number if number >= 0 else None


def _read_atwater(path: Path, wanted: set[str]) -> dict[str, tuple[float, float, float]]:
    """Specific factors of the wanted foods; empty when the dataset ships none."""
    try:
        with _open_member(path, CONVERSION_FACTOR_FILE) as handle:
            ids = {
                r["id"]: r["fdc_id"] for r in csv.DictReader(handle) if r.get("fdc_id") in wanted
            }
        with _open_member(path, CALORIE_FACTOR_FILE) as handle:
            factors: dict[str, tuple[float, float, float]] = {}
            for r in csv.DictReader(handle):
                fdc_id = ids.get(r.get("food_nutrient_conversion_factor_id", ""))
                values = [
                    _number(r.get(k, ""))
                    for k in ("protein_value", "fat_value", "carbohydrate_value")
                ]
                if fdc_id is not None and fdc_id not in factors and None not in values:
                    factors[fdc_id] = (values[0] or 0.0, values[1] or 0.0, values[2] or 0.0)
            return factors
    except (UsdaFormatError, FileNotFoundError):
        return {}


def read_usda_nutrients(path: Path, wanted: Collection[str]) -> dict[str, UsdaNutrients]:
    """Nutrients of the wanted fdc_ids (ids with no energy row are absent from the result)."""
    wanted_ids = set(wanted)
    found: dict[str, dict[int, float]] = {}
    with _open_member(path, FOOD_NUTRIENT_FILE) as handle:
        reader = csv.DictReader(handle)
        if reader.fieldnames is None or not {"fdc_id", "nutrient_id", "amount"} <= set(
            reader.fieldnames
        ):
            raise UsdaFormatError(f"{FOOD_NUTRIENT_FILE} has unexpected columns")
        for row in reader:
            fdc_id = row["fdc_id"]
            if fdc_id not in wanted_ids:
                continue
            amount = _number(row["amount"])
            if amount is None or not row["nutrient_id"].isdigit():
                continue
            found.setdefault(fdc_id, {})[int(row["nutrient_id"])] = amount
    atwater = _read_atwater(path, set(found))
    result: dict[str, UsdaNutrients] = {}
    for fdc_id, by_id in found.items():
        kcal = next((by_id[i] for i in KCAL_IDS if i in by_id), None)
        if kcal is None:
            continue
        result[fdc_id] = UsdaNutrients(
            kcal=kcal,
            protein=by_id.get(PROTEIN_ID),
            fat=by_id.get(FAT_ID),
            carbs_by_difference=by_id.get(CARBS_BY_DIFFERENCE_ID),
            fiber=by_id.get(FIBER_ID),
            sugar=next((by_id[i] for i in SUGARS_IDS if i in by_id), None),
            sodium_mg=by_id.get(SODIUM_MG_ID),
            alcohol_g=by_id.get(ALCOHOL_G_ID),
            atwater=atwater.get(fdc_id),
        )
    return result
