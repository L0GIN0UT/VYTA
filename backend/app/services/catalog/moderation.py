"""Moderation of catalog foods (admin-only callers; no HTTP surface yet, see ADR-0010).

Each function runs inside the caller's transaction and does not commit. Decisions made here win
over imports: hidden/rejected off rows are never resurrected by a refresh, and a hand-fixed row is
`locked` against refresh. A decision on a user's own food also takes a new per-user sequence
number so that the author's next `pull` receives the new status.
"""

import math
import uuid
from collections.abc import Mapping
from datetime import datetime

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import DomainError, FoodNotFound
from app.core.text import strip_unsafe
from app.models import Food, FoodSource, FoodStatus
from app.models.recipe import MAX_NAME_LENGTH
from app.services.catalog.store import to_ms
from app.services.sync.nutrients import violation
from app.services.sync.seq import allocate_seq

PER100_FIELDS = ("kcal", "protein", "fat", "carbs", "fiber", "sugar", "salt")
REQUIRED_FIELDS = PER100_FIELDS[:4]


class ModerationError(DomainError):
    status, code, title = 422, "moderation_invalid", "Moderation change is not allowed"


async def _load(session: AsyncSession, food_id: uuid.UUID) -> Food:
    food = await session.scalar(select(Food).where(Food.id == food_id).with_for_update())
    if food is None:
        raise FoodNotFound
    return food


def _per100(food: Food) -> dict[str, float | None]:
    return {name: getattr(food, name) for name in PER100_FIELDS}


async def _set_status(session: AsyncSession, food: Food, status: FoodStatus) -> None:
    food.status = status
    if food.source is FoodSource.USER and food.created_by is not None:
        food.server_seq = await allocate_seq(session, food.created_by)
        food.server_updated_at = func.now()


async def approve(session: AsyncSession, food_id: uuid.UUID) -> None:
    food = await _load(session, food_id)
    rule = violation(_per100(food))
    if rule is not None:
        raise ModerationError(f"values are implausible ({rule}); fix them first")
    await _set_status(session, food, FoodStatus.APPROVED)


async def reject(session: AsyncSession, food_id: uuid.UUID) -> None:
    await _set_status(session, await _load(session, food_id), FoodStatus.REJECTED)


async def hide(session: AsyncSession, food_id: uuid.UUID) -> None:
    await _set_status(session, await _load(session, food_id), FoodStatus.HIDDEN)


async def lock_and_fix(
    session: AsyncSession,
    food_id: uuid.UUID,
    fixes: Mapping[str, str | float | None],
    now: datetime,
) -> None:
    """Correct an imported or curated food by hand, approve it and protect it from refresh.

    `fixes` may hold `name`, `brand` and the per-100 fields. Users' own foods are not editable
    here: their author owns the content.
    """
    food = await _load(session, food_id)
    if food.source is FoodSource.USER:
        raise ModerationError("user foods are edited by their author")
    unknown = set(fixes) - {"name", "brand", *PER100_FIELDS}
    if unknown:
        raise ModerationError(f"unknown fields: {sorted(unknown)}")
    for field, value in fixes.items():
        setattr(food, field, _checked(field, value))
    rule = violation(_per100(food))
    if rule is not None:
        raise ModerationError(f"values are implausible ({rule})")
    now_ms = to_ms(now)
    food.status = FoodStatus.APPROVED
    food.locked_at = now_ms
    food.updated_at = max(food.updated_at, now_ms)


def _checked(field: str, value: str | float | None) -> str | float | None:
    if field in ("name", "brand"):
        text = None if value is None else strip_unsafe(str(value))[:MAX_NAME_LENGTH]
        if field == "name" and not text:
            raise ModerationError("name must not be empty")
        return text or None
    if value is None:
        if field in REQUIRED_FIELDS:
            raise ModerationError(f"{field} is required")
        return None
    number = float(value)
    if not math.isfinite(number) or number < 0:
        raise ModerationError(f"{field} must be a non-negative number")
    return number
