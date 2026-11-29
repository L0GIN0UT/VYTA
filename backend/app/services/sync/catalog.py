"""Ownership and moderation rules for user-created foods and their household units (D8).

Foods live in the shared catalog table, so unlike per-user rows an id collision across users is
possible: another user's food, or any off/admin catalog food, must look "not found" to the caller.
"""

import uuid
from typing import Any

from sqlalchemy.ext.asyncio import AsyncSession

from app.models import Food, FoodSource, FoodStatus, FoodUnit
from app.services.sync.errors import OpRejected

NOT_FOUND = "not_found"


def _owned_food(food: Food | None, user_id: uuid.UUID) -> bool:
    return food is not None and food.source is FoodSource.USER and food.created_by == user_id


async def authorize_food(_: AsyncSession, user_id: uuid.UUID, row: Food | None, __: Any) -> None:
    if row is not None and not _owned_food(row, user_id):
        raise OpRejected(NOT_FOUND)


def food_extras(user_id: uuid.UUID, row: Food | None, values: dict[str, Any]) -> dict[str, Any]:
    """Server-controlled columns. Client-sent source/status/created_by are never read."""
    if row is None:
        return {"source": FoodSource.USER, "status": FoodStatus.PENDING, "created_by": user_id}
    changed = any(getattr(row, column) != value for column, value in values.items())
    # Edits send an approved/rejected food back to moderation; a hidden one stays hidden.
    status = FoodStatus.PENDING if changed and row.status is not FoodStatus.HIDDEN else row.status
    return {"source": row.source, "status": status, "created_by": row.created_by}


async def authorize_unit(
    session: AsyncSession, user_id: uuid.UUID, row: FoodUnit | None, payload: Any
) -> None:
    if row is not None and row.owner_id != user_id:
        raise OpRejected(NOT_FOUND)
    parent = await session.get(Food, payload.food_id)
    if not _owned_food(parent, user_id):
        raise OpRejected(NOT_FOUND)


def unit_extras(user_id: uuid.UUID, _: FoodUnit | None, __: dict[str, Any]) -> dict[str, Any]:
    return {"owner_id": user_id}
