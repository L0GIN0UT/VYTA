"""Wire models of the catalog API (docs/api/catalog.md). Responses only; no request bodies."""

import uuid
from typing import Literal

from pydantic import BaseModel, ConfigDict

OFF_LICENSE = "ODbL-1.0"
OFF_LICENSE_URL = "https://opendatacommons.org/licenses/odbl/1-0/"


class Per100(BaseModel):
    model_config = ConfigDict(frozen=True)

    kcal: float
    protein: float
    fat: float
    carbs: float
    fiber: float | None = None
    sugar: float | None = None
    salt: float | None = None


class PrefillPer100(BaseModel):
    """Everything is nullable: a needs_review product may lack any nutrient."""

    model_config = ConfigDict(frozen=True)

    kcal: float | None = None
    protein: float | None = None
    fat: float | None = None
    carbs: float | None = None
    fiber: float | None = None
    sugar: float | None = None
    salt: float | None = None


class UnitDto(BaseModel):
    model_config = ConfigDict(frozen=True)

    id: uuid.UUID
    name: str
    grams: float


class Attribution(BaseModel):
    """Open Food Facts data is ODbL: clients must show the source."""

    model_config = ConfigDict(frozen=True)

    source: Literal["off"] = "off"
    license: str = OFF_LICENSE
    url: str = OFF_LICENSE_URL


class FoodDto(BaseModel):
    model_config = ConfigDict(frozen=True)

    id: uuid.UUID
    gtin: str | None
    name: str
    brand: str | None
    per100: Per100
    source: Literal["off", "user", "admin", "reference"]
    status: Literal["private", "pending", "approved", "rejected", "hidden"]
    owned: bool
    created_at: int
    updated_at: int
    units: list[UnitDto]
    attribution: Attribution | None = None
    # reference foods computed as the median of Open Food Facts products: how many (ADR-0014 D7)
    median_count: int | None = None


class FoodFound(BaseModel):
    result: Literal["found"] = "found"
    food: FoodDto


class Prefill(BaseModel):
    model_config = ConfigDict(frozen=True)

    name: str | None
    brand: str | None
    per100: PrefillPer100


class FoodNeedsReview(BaseModel):
    """OFF knows the code but its data failed our checks: a draft to confirm, not a food."""

    result: Literal["needs_review"] = "needs_review"
    gtin: str
    prefill: Prefill
    flags: list[str]
    attribution: Attribution = Attribution()


class FoodsByIds(BaseModel):
    foods: list[FoodDto]
    missing: list[uuid.UUID]


class FoodSearchResponse(BaseModel):
    foods: list[FoodDto]
    next_cursor: str | None
