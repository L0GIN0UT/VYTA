"""Moderation of catalog foods (admin-only callers: api/v1/admin_foods.py, see ADR-0010).

Each function runs inside the caller's transaction and does not commit. Every decision names
the `updated_at` the moderator reviewed; if the food changed since (or changed hands), it is
refused with `ModerationConflict` (409). Invalid values are `ModerationError` (422). A decision
that does not change the status is a no-op: no new sequence number, no `updated_at` bump.
Decisions win over imports: hidden/rejected off rows are never resurrected by a refresh, and a
hand-fixed row is
`locked` against refresh. A decision on a user's own food also takes a new per-user sequence
number so that the author's next `pull` receives the new status.
"""

import math
import uuid
from collections.abc import Awaitable, Callable, Mapping
from datetime import datetime, timedelta

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import DomainError, FoodNotFound, ModerationConflict
from app.core.text import strip_unsafe
from app.models import Food, FoodSource, FoodStatus, LookupOutcome
from app.models.recipe import MAX_NAME_LENGTH
from app.services.catalog.store import record_lookup, to_ms
from app.services.catalog.visibility import is_unseen_by_admin
from app.services.sync.nutrients import violation
from app.services.sync.seq import allocate_seq, lock_sync_state

PER100_FIELDS = ("kcal", "protein", "fat", "carbs", "fiber", "sugar", "salt")
REQUIRED_FIELDS = PER100_FIELDS[:4]


# Called right after the author's counter row and the food are locked, before any conflict
# check: lets the caller validate its own state (e.g. the acting admin) in the lock order
# sync_state -> food -> users.
AfterLock = Callable[[AsyncSession], Awaitable[None]]


class ModerationError(DomainError):
    status, code, title = 422, "moderation_invalid", "Moderation change is not allowed"


async def _load(
    session: AsyncSession,
    food_id: uuid.UUID,
    expected_updated_at: int,
    after_lock: AfterLock | None,
) -> Food:
    """Lock the food in the same order as sync push: the author's counter row, then the food.
    Refuses (conflict) when the owner or `updated_at` differ from what the moderator reviewed.

    The owner is read unlocked first only to know which counter to lock; it is re-checked.
    """
    owner = await session.scalar(select(Food.created_by).where(Food.id == food_id))
    if owner is not None:
        await lock_sync_state(session, owner)
    food = await session.scalar(
        select(Food)
        .where(Food.id == food_id)
        .with_for_update()
        .execution_options(populate_existing=True)
    )
    if food is None:
        raise FoodNotFound
    if after_lock is not None:
        await after_lock(session)
    if food.created_by != owner or food.updated_at != expected_updated_at:
        raise ModerationConflict
    # Private foods are invisible to admins (ADR-0013). Checked after the version: a food the
    # moderator reviewed and the author then withdrew has a newer `updated_at` (409, see above).
    if is_unseen_by_admin(food):
        raise FoodNotFound
    return food


def _require_reviewed_status(food: Food, expected_status: FoodStatus) -> None:
    """A decision on a user food leaves `updated_at` alone, so the status is the second half of
    the reviewed version: two moderators who saw the same pending food must not overwrite each
    other. Callers skip this check when the food already has the target status (a repeat)."""
    if food.status is not expected_status:
        raise ModerationConflict


def _per100(food: Food) -> dict[str, float | None]:
    return {name: getattr(food, name) for name in PER100_FIELDS}


async def _set_status(session: AsyncSession, food: Food, status: FoodStatus, now: datetime) -> bool:
    """Apply the decision; False (and no write at all) when the food already has that status."""
    if food.status is status:
        return False
    food.status = status
    if food.source is FoodSource.USER and food.created_by is not None:
        # updated_at is the author's LWW clock and stays; the new server_seq delivers the status.
        food.server_seq = await allocate_seq(session, food.created_by)
        food.server_updated_at = now
    else:
        food.updated_at = max(food.updated_at + 1, to_ms(now))
    return True


async def _forget_cached_draft(
    session: AsyncSession, food: Food, now: datetime, negative_ttl: timedelta
) -> None:
    """A rejected/hidden off food turns its cached lookup (maybe a needs_review draft) into
    "not found" for `negative_ttl` (CATALOG_NOT_FOUND_TTL_H)."""
    if food.source is FoodSource.OFF and food.gtin14 is not None:
        await record_lookup(session, food.gtin14, LookupOutcome.NOT_FOUND, now, negative_ttl)


async def approve(
    session: AsyncSession,
    food_id: uuid.UUID,
    expected_updated_at: int,
    expected_status: FoodStatus,
    now: datetime,
    after_lock: AfterLock | None = None,
) -> bool:
    """Approve; returns whether anything changed."""
    food = await _load(session, food_id, expected_updated_at, after_lock)
    if food.status is FoodStatus.APPROVED:
        return False
    _require_reviewed_status(food, expected_status)
    rule = violation(_per100(food))
    if rule is not None:
        raise ModerationError(f"values are implausible ({rule}); fix them first")
    return await _set_status(session, food, FoodStatus.APPROVED, now)


async def reject(
    session: AsyncSession,
    food_id: uuid.UUID,
    expected_updated_at: int,
    expected_status: FoodStatus,
    now: datetime,
    negative_ttl: timedelta,
    after_lock: AfterLock | None = None,
) -> bool:
    """Reject; returns whether anything changed."""
    food = await _load(session, food_id, expected_updated_at, after_lock)
    if food.status is not FoodStatus.REJECTED:
        _require_reviewed_status(food, expected_status)
    if not await _set_status(session, food, FoodStatus.REJECTED, now):
        return False
    await _forget_cached_draft(session, food, now, negative_ttl)
    return True


async def hide(
    session: AsyncSession,
    food_id: uuid.UUID,
    expected_updated_at: int,
    expected_status: FoodStatus,
    now: datetime,
    negative_ttl: timedelta,
    after_lock: AfterLock | None = None,
) -> bool:
    """Hide; returns whether anything changed."""
    food = await _load(session, food_id, expected_updated_at, after_lock)
    if food.status is not FoodStatus.HIDDEN:
        _require_reviewed_status(food, expected_status)
    if not await _set_status(session, food, FoodStatus.HIDDEN, now):
        return False
    await _forget_cached_draft(session, food, now, negative_ttl)
    return True


async def lock_and_fix(
    session: AsyncSession,
    food_id: uuid.UUID,
    expected_updated_at: int,
    expected_status: FoodStatus,
    fixes: Mapping[str, str | float | None],
    now: datetime,
    after_lock: AfterLock | None = None,
) -> None:
    """Correct an imported or curated food by hand, approve it and protect it from refresh.

    `fixes` may hold `name`, `brand` and the per-100 fields. Users' own foods are not editable
    here: their author owns the content.
    """
    food = await _load(session, food_id, expected_updated_at, after_lock)
    _require_reviewed_status(food, expected_status)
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
    food.updated_at = max(food.updated_at + 1, now_ms)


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
    try:
        number = float(value)
    except (TypeError, ValueError, OverflowError) as exc:
        raise ModerationError(f"{field} must be a number") from exc
    if not math.isfinite(number) or number < 0:
        raise ModerationError(f"{field} must be a non-negative number")
    return number
