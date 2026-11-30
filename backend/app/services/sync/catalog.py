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


# Columns whose change sends a shared food back to moderation (the content a moderator reviewed).
CONTENT_COLUMNS = (
    "gtin",
    "name",
    "brand",
    "kcal",
    "protein",
    "fat",
    "carbs",
    "fiber",
    "sugar",
    "salt",
)


def derive_user_food_status(row: Food | None, *, changed: bool, share: bool) -> FoodStatus:
    """The status of a user's food after a push (ADR-0013); the client mirrors this rule and both
    sides are tested against contracts/catalog/share-transitions.json.

    `row` is the stored food (None for a new one), `changed` whether the reviewed content differs
    from it and `share` the effective share_requested flag after the push.
    """
    if row is None:
        return FoodStatus.PENDING if share else FoodStatus.PRIVATE
    if row.status is FoodStatus.HIDDEN:  # a moderator's decision is sticky
        return FoodStatus.HIDDEN
    if not share:
        return FoodStatus.PRIVATE
    if row.status is FoodStatus.PRIVATE or not row.share_requested or changed:
        return FoodStatus.PENDING
    return row.status


def food_extras(user_id: uuid.UUID, row: Food | None, values: dict[str, Any]) -> dict[str, Any]:
    """Server-controlled columns. Client-sent source/status/created_by are never read; a null
    (absent) share_requested keeps the stored flag, and is false for a new food."""
    requested = values.get("share_requested")
    if row is None:
        share = bool(requested)
        status = derive_user_food_status(None, changed=False, share=share)
        return {
            "source": FoodSource.USER,
            "status": status,
            "share_requested": share,
            "created_by": user_id,
        }
    share = row.share_requested if requested is None else requested
    changed = any(
        getattr(row, column) != values[column] for column in CONTENT_COLUMNS if column in values
    )
    status = derive_user_food_status(row, changed=changed, share=share)
    return {
        "source": row.source,
        "status": status,
        "share_requested": share,
        "created_by": row.created_by,
    }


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
