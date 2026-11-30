"""Moderation queue reads and decisions for the admin API (docs/api/admin.md).

Reads are plain queries; each decision runs in its own short transaction (new session) so a
conflict or a validation error leaves nothing behind. Admin identity is checked by the router.
"""

import uuid
from collections.abc import AsyncIterator, Callable, Mapping, Sequence
from contextlib import asynccontextmanager
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Literal

import structlog
from sqlalchemy import select, tuple_
from sqlalchemy.exc import DBAPIError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core import security
from app.core.errors import FoodNotFound, InvalidCursor, TemporarilyUnavailable
from app.db.errors import DEADLOCK, sqlstate_of
from app.models import Food, FoodSource, FoodStatus, FoodUnit, User
from app.services.admin.actor import require_active_admin
from app.services.catalog import moderation
from app.services.catalog.moderation import AfterLock
from app.services.catalog.visibility import is_unseen_by_admin, unseen_by_admin
from app.services.catalog.wire import load_units
from app.services.sync.nutrients import violation

log = structlog.get_logger()

Action = Literal["approve", "reject", "hide", "fix"]
CURSOR_VERSION = "v1"
MAX_CURSOR_MS = 2**63 - 1
DEFAULT_STATUS = FoodStatus.PENDING
RETRY_AFTER_S = 1


@dataclass(frozen=True)
class Reviewed:
    """The version of the food the moderator looked at (see moderation._load)."""

    updated_at: int
    status: FoodStatus


@dataclass(frozen=True)
class AdminFoodView:
    food: Food
    author: User | None
    units: list[FoodUnit]
    plausibility: str | None


@dataclass(frozen=True)
class AdminFoodPageResult:
    items: list[AdminFoodView]
    next_cursor: str | None


def encode_cursor(food: Food) -> str:
    return security.b64url_encode(f"{CURSOR_VERSION}:{food.created_at}:{food.id}")


def decode_cursor(cursor: str) -> tuple[int, uuid.UUID]:
    try:
        version, created, food_id = security.b64url_decode(cursor).split(":")
        created_at = int(created)
        if version != CURSOR_VERSION or not 0 <= created_at <= MAX_CURSOR_MS:
            raise ValueError("bad cursor")
        return created_at, uuid.UUID(food_id)
    except ValueError as exc:  # includes UnicodeDecodeError, binascii.Error, unpack errors
        raise InvalidCursor from exc


def parse_food_id(raw: str) -> uuid.UUID:
    """A malformed id is "no such food" (404), not a validation error."""
    try:
        return uuid.UUID(raw)
    except ValueError as exc:
        raise FoodNotFound from exc


def _plausibility(food: Food) -> str | None:
    return violation({n: getattr(food, n) for n in moderation.PER100_FIELDS})


async def _views(
    session: AsyncSession, rows: Sequence[tuple[Food, User | None]]
) -> list[AdminFoodView]:
    units = await load_units(session, (food.id for food, _ in rows))
    return [
        AdminFoodView(food, author, units[food.id], _plausibility(food)) for food, author in rows
    ]


class AdminFoodService:
    def __init__(
        self,
        sessionmaker: async_sessionmaker[AsyncSession],
        clock: Callable[[], datetime],
        negative_ttl: timedelta,
    ) -> None:
        self._sessionmaker = sessionmaker
        self._clock = clock
        self._negative_ttl = negative_ttl

    async def list_queue(
        self,
        *,
        status: FoodStatus = DEFAULT_STATUS,
        source: FoodSource | None,
        limit: int,
        cursor: str | None,
    ) -> AdminFoodPageResult:
        """Oldest first by (created_at, id): a keyset that is stable while foods are decided."""
        stmt = (
            select(Food, User)
            .outerjoin(User, User.id == Food.created_by)
            .where(Food.status == status, ~unseen_by_admin())
            .order_by(Food.created_at, Food.id)
            .limit(limit + 1)
        )
        if source is not None:
            stmt = stmt.where(Food.source == source)
        if cursor is not None:
            stmt = stmt.where(tuple_(Food.created_at, Food.id) > tuple_(*decode_cursor(cursor)))
        async with self._sessionmaker() as session:
            rows = [(food, author) for food, author in (await session.execute(stmt)).all()]
            page = rows[:limit]
            items = await _views(session, page)
        next_cursor = encode_cursor(page[-1][0]) if len(rows) > limit else None
        return AdminFoodPageResult(items=items, next_cursor=next_cursor)

    async def get(self, food_id: uuid.UUID) -> AdminFoodView:
        async with self._sessionmaker() as session:
            row = (
                await session.execute(
                    select(Food, User)
                    .outerjoin(User, User.id == Food.created_by)
                    .where(Food.id == food_id)
                )
            ).one_or_none()
            # A private food does not exist for admins (ADR-0013).
            if row is None or is_unseen_by_admin(row[0]):
                raise FoodNotFound
            return (await _views(session, [(row[0], row[1])]))[0]

    async def approve(
        self, admin_id: uuid.UUID, food_id: uuid.UUID, reviewed: Reviewed
    ) -> AdminFoodView:
        async with self._transaction() as (session, now):
            changed = await moderation.approve(
                session,
                food_id,
                reviewed.updated_at,
                reviewed.status,
                now,
                after_lock=self._actor_check(admin_id),
            )
        return await self._finish(admin_id, "approve", food_id, changed=changed)

    async def reject(
        self, admin_id: uuid.UUID, food_id: uuid.UUID, reviewed: Reviewed
    ) -> AdminFoodView:
        async with self._transaction() as (session, now):
            changed = await moderation.reject(
                session,
                food_id,
                reviewed.updated_at,
                reviewed.status,
                now,
                self._negative_ttl,
                after_lock=self._actor_check(admin_id),
            )
        return await self._finish(admin_id, "reject", food_id, changed=changed)

    async def hide(
        self, admin_id: uuid.UUID, food_id: uuid.UUID, reviewed: Reviewed
    ) -> AdminFoodView:
        async with self._transaction() as (session, now):
            changed = await moderation.hide(
                session,
                food_id,
                reviewed.updated_at,
                reviewed.status,
                now,
                self._negative_ttl,
                after_lock=self._actor_check(admin_id),
            )
        return await self._finish(admin_id, "hide", food_id, changed=changed)

    async def fix(
        self,
        admin_id: uuid.UUID,
        food_id: uuid.UUID,
        reviewed: Reviewed,
        fixes: Mapping[str, str | float | None],
    ) -> AdminFoodView:
        async with self._transaction() as (session, now):
            await moderation.lock_and_fix(
                session,
                food_id,
                reviewed.updated_at,
                reviewed.status,
                fixes,
                now,
                after_lock=self._actor_check(admin_id),
            )
        return await self._finish(admin_id, "fix", food_id, changed=True)

    @staticmethod
    def _actor_check(admin_id: uuid.UUID) -> AfterLock:
        """Re-check the acting admin after the food is locked (lock order: author's sync state,
        food, then the admin's user row; account deletion locks sync state before users too)."""

        async def check(session: AsyncSession) -> None:
            await require_active_admin(session, admin_id)

        return check

    @asynccontextmanager
    async def _transaction(self) -> AsyncIterator[tuple[AsyncSession, datetime]]:
        """One short write transaction; a deadlock (40P01) is a temporary failure, not a 500."""
        try:
            async with self._sessionmaker() as session, session.begin():
                yield session, self._clock()
        except DBAPIError as exc:
            if sqlstate_of(exc) != DEADLOCK:
                raise
            log.warning("admin_food_decision_deadlock")
            raise TemporarilyUnavailable(RETRY_AFTER_S) from exc

    async def _finish(
        self, admin_id: uuid.UUID, action: Action, food_id: uuid.UUID, *, changed: bool
    ) -> AdminFoodView:
        # Ids only: never the food's content or the author's data.
        log.info(
            "admin_action",
            admin_id=str(admin_id),
            action=action,
            food_id=str(food_id),
            changed=changed,
        )
        return await self.get(food_id)
