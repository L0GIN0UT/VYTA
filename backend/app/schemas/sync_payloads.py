"""Per-entity push payloads: exactly the shapes the client freezes in PayloadGoldenTest.kt.

Validation is strict (no coercion) and mirrors the client's local CHECKs; unknown keys are
ignored (e.g. the client's `source`/`status`/`created_by` for foods are never trusted).
Failures carry the offending field name only, never the value (see app/services/sync/push.py).
"""

import datetime as dt
import re
import uuid
from typing import Annotated, Literal

from pydantic import AfterValidator, BaseModel, BeforeValidator, ConfigDict, Field, model_validator
from pydantic_core import PydanticCustomError

from app.core.text import is_clean_text
from app.models.diary import (
    MAX_ENTRY_GRAMS,
    MAX_MEAL_SLOT_KEY,
    MAX_MEAL_SLOT_NAME,
    MAX_MINUTE_OF_DAY,
    MAX_WATER_ML,
)
from app.models.food import MAX_GTIN_LENGTH, MAX_UNIT_GRAMS
from app.models.goals import (
    MAX_AGE_YEARS,
    MAX_BMR_KCAL,
    MAX_DATE_AHEAD_DAYS,
    MAX_EFFECTIVE_RATE_KG_WEEK,
    MAX_G_PER_KG,
    MAX_HEIGHT_CM,
    MAX_KCAL_TARGET,
    MAX_MACRO_G,
    MAX_RATE_KG_WEEK,
    MAX_TDEE_KCAL,
    MAX_WEIGHT_KG,
    MIN_AGE_YEARS,
    MIN_HEIGHT_CM,
    MIN_KCAL_TARGET,
    MIN_PLAUSIBLE_DATE,
    MIN_RATE_KG_WEEK,
    MIN_WEIGHT_KG,
)
from app.models.recipe import MAX_COOKED_WEIGHT_G, MAX_NAME_LENGTH
from app.services.sync import nutrients

MAX_EPOCH_MS = 2**53  # far beyond any real timestamp; keeps values inside JS-safe integers
MAX_SORT_ORDER = 1_000_000

EpochMs = Annotated[int, Field(ge=0, le=MAX_EPOCH_MS)]
NonNegPer100 = Annotated[float, Field(ge=0, allow_inf_nan=False)]
# Upper bounds depend on the entry's grams and are checked in DiaryEntryPayload.
SnapshotValue = Annotated[float, Field(ge=0, allow_inf_nan=False)]


def invalid(detail: str) -> PydanticCustomError:
    """A validation failure whose message is just the field name (never a value)."""
    return PydanticCustomError("sync_invalid", detail)


_CANONICAL_UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")


def _canonical_uuid(value: object) -> object:
    """Ids are lowercase hyphenated UUID strings; anything else is rejected, not normalised."""
    if not isinstance(value, str) or not _CANONICAL_UUID.match(value):
        raise invalid("uuid")
    return value


Uid = Annotated[uuid.UUID, BeforeValidator(_canonical_uuid)]


def _clean_text(value: str) -> str:
    """No control, bidi-override or surrogate characters (see app/core/text.py)."""
    if not is_clean_text(value):
        raise invalid("text")
    return value


Clean = AfterValidator(_clean_text)


def _not_blank(value: str) -> str:
    if not value.strip():
        raise invalid("blank")
    return value


Name = Annotated[
    str, Field(min_length=1, max_length=MAX_NAME_LENGTH), Clean, AfterValidator(_not_blank)
]
SlotName = Annotated[
    str, Field(min_length=1, max_length=MAX_MEAL_SLOT_NAME), Clean, AfterValidator(_not_blank)
]


class SyncPayload(BaseModel):
    model_config = ConfigDict(extra="ignore", strict=True, frozen=True)

    updated_at: EpochMs


class TombstonePayload(SyncPayload):
    deleted_at: EpochMs | None = None


class Per100(BaseModel):
    model_config = ConfigDict(extra="ignore", strict=True, frozen=True)

    kcal: NonNegPer100
    protein: NonNegPer100
    fat: NonNegPer100
    carbs: NonNegPer100
    fiber: NonNegPer100 | None = None
    sugar: NonNegPer100 | None = None
    salt: NonNegPer100 | None = None


class Snapshot(BaseModel):
    """Absolute nutrient amounts for the entry's grams, frozen at logging time."""

    model_config = ConfigDict(extra="ignore", strict=True, frozen=True)

    kcal: SnapshotValue
    protein: SnapshotValue
    fat: SnapshotValue
    carbs: SnapshotValue
    fiber: SnapshotValue | None = None
    sugar: SnapshotValue | None = None
    salt: SnapshotValue | None = None


class FoodPayload(SyncPayload):
    id: Uid
    gtin: Annotated[str, Field(max_length=MAX_GTIN_LENGTH), Clean] | None = None
    name: Name
    brand: Annotated[str, Field(max_length=MAX_NAME_LENGTH), Clean] | None = None
    per100: Per100
    created_at: EpochMs
    # null/absent keeps the stored flag (false for a new food). Strict: "true" and 1 are rejected.
    share_requested: bool | None = None

    @model_validator(mode="after")
    def _check(self) -> "FoodPayload":
        if self.updated_at < self.created_at:
            raise invalid("updated_at")
        problem = nutrients.violation(self.per100.model_dump())
        if problem is not None:
            raise invalid(problem if problem in {"macros", "sugar"} else f"per100.{problem}")
        return self


class FoodUnitPayload(TombstonePayload):
    id: Uid
    food_id: Uid
    name: Name
    grams: Annotated[float, Field(gt=0, le=MAX_UNIT_GRAMS, allow_inf_nan=False)]


class FavoritePayload(TombstonePayload):
    food_id: Uid


class RecipePayload(TombstonePayload):
    id: Uid
    name: Name
    cooked_weight_g: Annotated[float, Field(gt=0, le=MAX_COOKED_WEIGHT_G, allow_inf_nan=False)]
    created_at: EpochMs

    @model_validator(mode="after")
    def _check(self) -> "RecipePayload":
        if self.updated_at < self.created_at:
            raise invalid("updated_at")
        return self


class RecipeItemPayload(TombstonePayload):
    id: Uid
    recipe_id: Uid
    food_id: Uid
    grams: Annotated[float, Field(gt=0, le=MAX_ENTRY_GRAMS, allow_inf_nan=False)]


class DiaryEntryPayload(TombstonePayload):
    id: Uid
    date: dt.date
    meal_slot: Annotated[str, Field(min_length=1, max_length=MAX_MEAL_SLOT_KEY), Clean]
    food_id: Uid | None = None
    recipe_id: Uid | None = None
    unit_id: Uid | None = None
    grams: Annotated[float, Field(gt=0, le=MAX_ENTRY_GRAMS, allow_inf_nan=False)]
    nutrients_snapshot: Snapshot | None = None
    status: Literal["draft", "recognizing", "confirmed"]
    created_at: EpochMs

    @model_validator(mode="after")
    def _check(self) -> "DiaryEntryPayload":
        if self.food_id is not None and self.recipe_id is not None:
            raise invalid("recipe_id")
        if self.updated_at < self.created_at:
            raise invalid("updated_at")
        if self.status == "confirmed":
            if self.food_id is None and self.recipe_id is None:
                raise invalid("food_id")
            if self.nutrients_snapshot is None:
                raise invalid("nutrients_snapshot")
        if self.nutrients_snapshot is not None:
            problem = nutrients.snapshot_violation(self.nutrients_snapshot.model_dump(), self.grams)
            if problem is not None:
                raise invalid(
                    "nutrients_snapshot"
                    if problem == nutrients.MACROS
                    else f"nutrients_snapshot.{problem}"
                )
        return self


class DiaryDayPayload(SyncPayload):
    date: dt.date
    completed: bool


class WaterEntryPayload(TombstonePayload):
    id: Uid
    date: dt.date
    ml: Annotated[int, Field(ge=1, le=MAX_WATER_ML)]
    created_at: EpochMs

    @model_validator(mode="after")
    def _check(self) -> "WaterEntryPayload":
        if self.updated_at < self.created_at:
            raise invalid("updated_at")
        return self


def _plausible_date(value: dt.date) -> dt.date:
    """2000-01-01 .. today + a little skew (UTC), so a wrong clock cannot plant far dates."""
    latest = dt.datetime.now(dt.UTC).date() + dt.timedelta(days=MAX_DATE_AHEAD_DAYS)
    if not MIN_PLAUSIBLE_DATE <= value <= latest:
        raise ValueError("date out of range")
    return value


PlausibleDate = Annotated[dt.date, AfterValidator(_plausible_date)]


class ProfilePayload(SyncPayload):
    """The singleton body profile (entity_id "self"); the key is not part of the payload."""

    sex: Literal["male", "female"]
    age_years: Annotated[int, Field(ge=MIN_AGE_YEARS, le=MAX_AGE_YEARS)]
    age_recorded_on: PlausibleDate
    height_cm: Annotated[float, Field(ge=MIN_HEIGHT_CM, le=MAX_HEIGHT_CM, allow_inf_nan=False)]
    weight_kg: Annotated[float, Field(ge=MIN_WEIGHT_KG, le=MAX_WEIGHT_KG, allow_inf_nan=False)]
    activity: Literal["sedentary", "light", "moderate", "high", "very_high"]


class GoalPlanPayload(SyncPayload):
    id: Uid
    valid_from: PlausibleDate
    goal_type: Literal["cut", "maintain", "gain"]
    rate_kg_week: Annotated[
        float, Field(ge=MIN_RATE_KG_WEEK, le=MAX_RATE_KG_WEEK, allow_inf_nan=False)
    ]
    effective_rate_kg_week: Annotated[
        float,
        Field(ge=-MAX_EFFECTIVE_RATE_KG_WEEK, le=MAX_EFFECTIVE_RATE_KG_WEEK, allow_inf_nan=False),
    ]
    protein_g_kg: Annotated[float, Field(gt=0, le=MAX_G_PER_KG, allow_inf_nan=False)]
    fat_g_kg: Annotated[float, Field(gt=0, le=MAX_G_PER_KG, allow_inf_nan=False)]
    bmr: Annotated[float, Field(gt=0, le=MAX_BMR_KCAL, allow_inf_nan=False)]
    tdee: Annotated[float, Field(gt=0, le=MAX_TDEE_KCAL, allow_inf_nan=False)]
    kcal_target: Annotated[int, Field(ge=MIN_KCAL_TARGET, le=MAX_KCAL_TARGET)]
    protein_g: Annotated[int, Field(ge=0, le=MAX_MACRO_G)]
    fat_g: Annotated[int, Field(ge=0, le=MAX_MACRO_G)]
    carb_g: Annotated[int, Field(ge=0, le=MAX_MACRO_G)]
    below_floor_confirmed: bool
    target_weight_kg: (
        Annotated[float, Field(ge=MIN_WEIGHT_KG, le=MAX_WEIGHT_KG, allow_inf_nan=False)] | None
    ) = None
    created_at: EpochMs

    @model_validator(mode="after")
    def _check(self) -> "GoalPlanPayload":
        # The sign of the rate must agree with the goal type.
        agrees = (
            (self.goal_type == "cut" and self.rate_kg_week < 0)
            or (self.goal_type == "maintain" and self.rate_kg_week == 0)
            or (self.goal_type == "gain" and self.rate_kg_week > 0)
        )
        if not agrees:
            raise invalid("rate_kg_week")
        if self.goal_type == "maintain" and self.target_weight_kg is not None:
            raise invalid("target_weight_kg")
        if self.updated_at < self.created_at:
            raise invalid("updated_at")
        return self


class WeightEntryPayload(TombstonePayload):
    """One weigh-in per day; the key is the date, so it is also the entity_id."""

    date: PlausibleDate
    weight_kg: Annotated[float, Field(ge=MIN_WEIGHT_KG, le=MAX_WEIGHT_KG, allow_inf_nan=False)]
    created_at: EpochMs

    @model_validator(mode="after")
    def _check(self) -> "WeightEntryPayload":
        if self.updated_at < self.created_at:
            raise invalid("updated_at")
        return self


class MealSlotPayload(SyncPayload):
    key: Annotated[str, Field(min_length=1, max_length=MAX_MEAL_SLOT_KEY), Clean]
    name: SlotName
    sort_order: Annotated[int, Field(ge=0, le=MAX_SORT_ORDER)]
    default_minute: Annotated[int, Field(ge=0, le=MAX_MINUTE_OF_DAY)]
    hidden: bool
