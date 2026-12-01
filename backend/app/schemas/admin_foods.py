"""Wire models of the admin moderation API (docs/api/admin.md)."""

import uuid
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

from app.models.recipe import MAX_NAME_LENGTH
from app.schemas.catalog import Per100, UnitDto

# Upper bounds are re-checked by the plausibility rules; this only keeps absurd numbers (and
# NaN/inf) out of the model.
MAX_FIX_VALUE = 100_000.0

# Statuses an admin can see or name. "private" is deliberately absent (ADR-0013): requests that
# mention it fail validation (422) instead of confirming that such foods exist.
AdminFoodStatus = Literal["pending", "approved", "rejected", "hidden"]


class AdminFoodAuthor(BaseModel):
    model_config = ConfigDict(frozen=True)

    id: uuid.UUID
    email: str


class AdminFood(BaseModel):
    model_config = ConfigDict(frozen=True)

    id: uuid.UUID
    name: str
    brand: str | None
    gtin: str | None
    per100: Per100
    source: Literal["off", "user", "admin", "reference"]
    status: AdminFoodStatus
    quality_flags: list[str]
    created_at: int
    updated_at: int
    locked: bool
    author: AdminFoodAuthor | None
    units: list[UnitDto]
    # Name of the first violated plausibility rule (kcal, protein, ..., macros, sugar), or null.
    plausibility: str | None


class AdminFoodPage(BaseModel):
    items: list[AdminFood]
    next_cursor: str | None


class DecisionRequest(BaseModel):
    """The version of the food the moderator reviewed (optimistic concurrency): `updated_at`
    and `status` together, because a decision on a user's food does not move `updated_at`."""

    model_config = ConfigDict(extra="forbid")

    expected_updated_at: int = Field(ge=0)
    expected_status: AdminFoodStatus


class FoodFixes(BaseModel):
    """Fields a moderator may correct. Absent = unchanged; null clears `brand`/optional values."""

    model_config = ConfigDict(extra="forbid")

    name: str | None = Field(default=None, max_length=MAX_NAME_LENGTH)
    brand: str | None = Field(default=None, max_length=MAX_NAME_LENGTH)
    kcal: float | None = Field(default=None, ge=0, le=MAX_FIX_VALUE, allow_inf_nan=False)
    protein: float | None = Field(default=None, ge=0, le=MAX_FIX_VALUE, allow_inf_nan=False)
    fat: float | None = Field(default=None, ge=0, le=MAX_FIX_VALUE, allow_inf_nan=False)
    carbs: float | None = Field(default=None, ge=0, le=MAX_FIX_VALUE, allow_inf_nan=False)
    fiber: float | None = Field(default=None, ge=0, le=MAX_FIX_VALUE, allow_inf_nan=False)
    sugar: float | None = Field(default=None, ge=0, le=MAX_FIX_VALUE, allow_inf_nan=False)
    salt: float | None = Field(default=None, ge=0, le=MAX_FIX_VALUE, allow_inf_nan=False)


class FixRequest(DecisionRequest):
    fixes: FoodFixes
