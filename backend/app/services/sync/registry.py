"""Synced entities: which table, payload model, key and wire shape each one has.

Entity names are the client's `OutboxEntity.dbValue` strings. Wire shapes of `to_wire` equal the
push payloads (plus server-side values such as a food's `source`/`status`), with null keys
omitted, so the client can decode pulled rows with the serializers it uses for the outbox.
"""

import datetime as dt
import uuid
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any

from sqlalchemy.ext.asyncio import AsyncSession

from app.models import (
    DiaryDay,
    DiaryEntry,
    Favorite,
    Food,
    FoodUnit,
    GoalPlan,
    MealSlot,
    Recipe,
    RecipeItem,
    UserProfile,
    WaterEntry,
    WeightEntry,
)
from app.schemas import sync_payloads as p
from app.schemas.sync import PullChange
from app.services.sync import catalog

Authorize = Callable[[AsyncSession, uuid.UUID, Any, Any], Awaitable[None]]
Extras = Callable[[uuid.UUID, Any, dict[str, Any]], dict[str, Any]]

PER_USER_KEY_COLUMN = "user_id"
SINGLETON_ID = "self"


@dataclass(frozen=True)
class EntitySpec:
    name: str
    model: type[Any]
    payload: type[p.SyncPayload]
    # Column that scopes the row to a user: the pull filter (never a client-supplied id).
    owner_column: str
    # Payload -> columns written on insert/update (includes key columns).
    values: Callable[[Any], dict[str, Any]]
    # Payload -> the primary key columns after user_id (or the sole PK for global tables).
    key: Callable[[Any], tuple[Any, ...]]
    # Payload / stored row -> the `entity_id` string the client uses.
    payload_entity_id: Callable[[Any], str]
    row_entity_id: Callable[[Any], str]
    to_wire: Callable[[Any], dict[str, Any]]
    tombstones: bool = True
    # Favorites are a set keyed by food: plain LWW, a newer add revives a tombstone.
    revivable: bool = False
    per_user: bool = True
    # How `entity_id` parses into the key: a UUID, an ISO date, free text, or the fixed
    # `SINGLETON_ID` for one-row-per-user entities (their key tuple is empty).
    key_kind: str = "uuid"
    authorize: Authorize | None = None
    extras: Extras | None = None

    def identity(self, user_id: uuid.UUID, key: tuple[Any, ...]) -> Any:
        """Primary-key value for `session.get`: (user_id, *key), the bare user id for singletons,
        or the sole key for global tables."""
        if not self.per_user:
            return key[0]
        return (user_id, *key) if key else user_id

    @property
    def has_created_at(self) -> bool:
        return "created_at" in self.payload.model_fields


def _compact(data: dict[str, Any]) -> dict[str, Any]:
    return {k: v for k, v in data.items() if v is not None}


def _s(value: uuid.UUID | None) -> str | None:
    return None if value is None else str(value)


def _per100(row: Food) -> dict[str, Any]:
    return _compact(
        {k: getattr(row, k) for k in ("kcal", "protein", "fat", "carbs", "fiber", "sugar", "salt")}
    )


def _food_values(x: p.FoodPayload) -> dict[str, Any]:
    # share_requested None = keep the stored flag (resolved by catalog.food_extras).
    return {
        "id": x.id,
        "gtin": x.gtin,
        "name": x.name,
        "brand": x.brand,
        "share_requested": x.share_requested,
        **x.per100.model_dump(),
    }


def _food_wire(r: Food) -> dict[str, Any]:
    return _compact(
        {
            "id": str(r.id),
            "gtin": r.gtin,
            "name": r.name,
            "brand": r.brand,
            "per100": _per100(r),
            "source": r.source.value,
            "status": r.status.value,
            "share_requested": r.share_requested,
            "created_at": r.created_at,
            "updated_at": r.updated_at,
        }
    )


def _entry_values(x: p.DiaryEntryPayload) -> dict[str, Any]:
    snapshot = x.nutrients_snapshot
    return {
        "id": x.id,
        "date": x.date,
        "meal_slot": x.meal_slot,
        "food_id": x.food_id,
        "recipe_id": x.recipe_id,
        "unit_id": x.unit_id,
        "grams": x.grams,
        "nutrients_snapshot": snapshot.model_dump(exclude_none=True) if snapshot else None,
        "status": x.status,
    }


def _entry_wire(r: DiaryEntry) -> dict[str, Any]:
    return _compact(
        {
            "id": str(r.id),
            "date": r.date.isoformat(),
            "meal_slot": r.meal_slot,
            "food_id": _s(r.food_id),
            "recipe_id": _s(r.recipe_id),
            "unit_id": _s(r.unit_id),
            "grams": r.grams,
            "nutrients_snapshot": r.nutrients_snapshot,
            "status": r.status,
            "created_at": r.created_at,
            "updated_at": r.updated_at,
            "deleted_at": r.deleted_at,
        }
    )


def _id_key(x: Any) -> tuple[Any, ...]:
    return (x.id,)


def _id_str(x: Any) -> str:
    return str(x.id)


_PLAN_COLUMNS = (
    "id",
    "valid_from",
    "goal_type",
    "rate_kg_week",
    "effective_rate_kg_week",
    "protein_g_kg",
    "fat_g_kg",
    "bmr",
    "tdee",
    "kcal_target",
    "protein_g",
    "fat_g",
    "carb_g",
    "below_floor_confirmed",
    "target_weight_kg",
)


def _plan_values(x: p.GoalPlanPayload) -> dict[str, Any]:
    return {column: getattr(x, column) for column in _PLAN_COLUMNS}


def _plan_wire(r: GoalPlan) -> dict[str, Any]:
    data = {column: getattr(r, column) for column in _PLAN_COLUMNS}
    data["id"] = str(r.id)
    data["valid_from"] = r.valid_from.isoformat()
    return _compact({**data, "created_at": r.created_at, "updated_at": r.updated_at})


SPECS: tuple[EntitySpec, ...] = (
    EntitySpec(
        name="food",
        model=Food,
        payload=p.FoodPayload,
        owner_column="created_by",
        values=_food_values,
        key=_id_key,
        payload_entity_id=_id_str,
        row_entity_id=_id_str,
        to_wire=_food_wire,
        tombstones=False,
        per_user=False,
        authorize=catalog.authorize_food,
        extras=catalog.food_extras,
    ),
    EntitySpec(
        name="food_unit",
        model=FoodUnit,
        payload=p.FoodUnitPayload,
        owner_column="owner_id",
        values=lambda x: {"id": x.id, "food_id": x.food_id, "name": x.name, "grams": x.grams},
        key=_id_key,
        payload_entity_id=_id_str,
        row_entity_id=_id_str,
        to_wire=lambda r: _compact(
            {
                "id": str(r.id),
                "food_id": str(r.food_id),
                "name": r.name,
                "grams": r.grams,
                "updated_at": r.updated_at,
                "deleted_at": r.deleted_at,
            }
        ),
        per_user=False,
        authorize=catalog.authorize_unit,
        extras=catalog.unit_extras,
    ),
    EntitySpec(
        name="favorite",
        model=Favorite,
        payload=p.FavoritePayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=lambda x: {"food_id": x.food_id},
        key=lambda x: (x.food_id,),
        payload_entity_id=lambda x: str(x.food_id),
        row_entity_id=lambda r: str(r.food_id),
        to_wire=lambda r: _compact(
            {"food_id": str(r.food_id), "updated_at": r.updated_at, "deleted_at": r.deleted_at}
        ),
        revivable=True,
    ),
    EntitySpec(
        name="recipe",
        model=Recipe,
        payload=p.RecipePayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=lambda x: {"id": x.id, "name": x.name, "cooked_weight_g": x.cooked_weight_g},
        key=_id_key,
        payload_entity_id=_id_str,
        row_entity_id=_id_str,
        to_wire=lambda r: _compact(
            {
                "id": str(r.id),
                "name": r.name,
                "cooked_weight_g": r.cooked_weight_g,
                "created_at": r.created_at,
                "updated_at": r.updated_at,
                "deleted_at": r.deleted_at,
            }
        ),
    ),
    EntitySpec(
        name="recipe_item",
        model=RecipeItem,
        payload=p.RecipeItemPayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=lambda x: {
            "id": x.id,
            "recipe_id": x.recipe_id,
            "food_id": x.food_id,
            "grams": x.grams,
        },
        key=_id_key,
        payload_entity_id=_id_str,
        row_entity_id=_id_str,
        to_wire=lambda r: _compact(
            {
                "id": str(r.id),
                "recipe_id": str(r.recipe_id),
                "food_id": str(r.food_id),
                "grams": r.grams,
                "updated_at": r.updated_at,
                "deleted_at": r.deleted_at,
            }
        ),
    ),
    EntitySpec(
        name="diary_entry",
        model=DiaryEntry,
        payload=p.DiaryEntryPayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=_entry_values,
        key=_id_key,
        payload_entity_id=_id_str,
        row_entity_id=_id_str,
        to_wire=_entry_wire,
    ),
    EntitySpec(
        name="diary_day",
        model=DiaryDay,
        payload=p.DiaryDayPayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=lambda x: {"date": x.date, "completed": x.completed},
        key=lambda x: (x.date,),
        payload_entity_id=lambda x: x.date.isoformat(),
        row_entity_id=lambda r: r.date.isoformat(),
        to_wire=lambda r: {
            "date": r.date.isoformat(),
            "completed": r.completed,
            "updated_at": r.updated_at,
        },
        tombstones=False,
        key_kind="date",
    ),
    EntitySpec(
        name="water_entry",
        model=WaterEntry,
        payload=p.WaterEntryPayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=lambda x: {"id": x.id, "date": x.date, "ml": x.ml},
        key=_id_key,
        payload_entity_id=_id_str,
        row_entity_id=_id_str,
        to_wire=lambda r: _compact(
            {
                "id": str(r.id),
                "date": r.date.isoformat(),
                "ml": r.ml,
                "created_at": r.created_at,
                "updated_at": r.updated_at,
                "deleted_at": r.deleted_at,
            }
        ),
    ),
    EntitySpec(
        name="meal_slot",
        model=MealSlot,
        payload=p.MealSlotPayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=lambda x: {
            "key": x.key,
            "name": x.name,
            "sort_order": x.sort_order,
            "default_minute": x.default_minute,
            "hidden": x.hidden,
        },
        key=lambda x: (x.key,),
        payload_entity_id=lambda x: x.key,
        row_entity_id=lambda r: r.key,
        to_wire=lambda r: {
            "key": r.key,
            "name": r.name,
            "sort_order": r.sort_order,
            "default_minute": r.default_minute,
            "hidden": r.hidden,
            "updated_at": r.updated_at,
        },
        tombstones=False,
        key_kind="text",
    ),
    EntitySpec(
        name="profile",
        model=UserProfile,
        payload=p.ProfilePayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=lambda x: {
            "sex": x.sex,
            "age_years": x.age_years,
            "age_recorded_on": x.age_recorded_on,
            "height_cm": x.height_cm,
            "weight_kg": x.weight_kg,
            "activity": x.activity,
        },
        key=lambda x: (),
        payload_entity_id=lambda x: SINGLETON_ID,
        row_entity_id=lambda r: SINGLETON_ID,
        to_wire=lambda r: {
            "sex": r.sex,
            "age_years": r.age_years,
            "age_recorded_on": r.age_recorded_on.isoformat(),
            "height_cm": r.height_cm,
            "weight_kg": r.weight_kg,
            "activity": r.activity,
            "updated_at": r.updated_at,
        },
        tombstones=False,
        key_kind="singleton",
    ),
    EntitySpec(
        name="goal_plan",
        model=GoalPlan,
        payload=p.GoalPlanPayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=_plan_values,
        key=lambda x: (x.valid_from,),
        payload_entity_id=lambda x: x.valid_from.isoformat(),
        row_entity_id=lambda r: r.valid_from.isoformat(),
        to_wire=_plan_wire,
        tombstones=False,
        key_kind="date",
    ),
    EntitySpec(
        name="weight_entry",
        model=WeightEntry,
        payload=p.WeightEntryPayload,
        owner_column=PER_USER_KEY_COLUMN,
        values=lambda x: {"date": x.date, "weight_kg": x.weight_kg},
        key=lambda x: (x.date,),
        payload_entity_id=lambda x: x.date.isoformat(),
        row_entity_id=lambda r: r.date.isoformat(),
        to_wire=lambda r: _compact(
            {
                "date": r.date.isoformat(),
                "weight_kg": r.weight_kg,
                "created_at": r.created_at,
                "updated_at": r.updated_at,
                "deleted_at": r.deleted_at,
            }
        ),
        # The key is a day, not an id: weighing again after deleting that day's weigh-in must win.
        revivable=True,
        key_kind="date",
    ),
)

REGISTRY: dict[str, EntitySpec] = {spec.name: spec for spec in SPECS}


def to_change(spec: EntitySpec, row: Any) -> PullChange:
    """A stored row in the shape pull (and a stale push result) delivers it."""
    return PullChange(
        entity=spec.name,
        entity_id=spec.row_entity_id(row),
        op_id=row.last_op_id,
        data=spec.to_wire(row),
    )


def parse_entity_key(spec: EntitySpec, entity_id: str) -> tuple[Any, ...] | None:
    """Key tuple (after user_id) for a client `entity_id`, or None if it does not parse."""
    try:
        if spec.key_kind == "singleton":
            return () if entity_id == SINGLETON_ID else None
        if spec.key_kind == "date":
            return (dt.date.fromisoformat(entity_id),)
        if spec.key_kind == "text":
            return (entity_id,)
        return (uuid.UUID(entity_id),)
    except ValueError:
        return None
