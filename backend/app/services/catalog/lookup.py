"""Barcode lookup: caller's own foods, approved catalog, negative cache, then Open Food Facts.

No database connection is held while waiting for OFF: every DB step uses its own short session.
Concurrent lookups of one GTIN share a single OFF request (single-flight). Transient upstream
failures raise `UpstreamUnavailable` and are never cached.
"""

import uuid
from dataclasses import dataclass
from datetime import timedelta
from typing import Any

import structlog
from sqlalchemy import case, select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.clock import Clock
from app.core.config import Settings
from app.core.errors import UpstreamUnavailable
from app.core.gtin import Gtin
from app.models import BarcodeLookup, Food, FoodSource, FoodStatus, FoodUnit, LookupOutcome
from app.services.catalog.off_cleaning import clean_product
from app.services.catalog.off_client import OffClient, OffFound, OffNotFound, OffUnavailable
from app.services.catalog.singleflight import SingleFlight
from app.services.catalog.store import (
    OffMissing,
    OffReview,
    OffStored,
    StoreOutcome,
    defer_refresh,
    record_lookup,
    store_off_product,
)
from app.services.catalog.visibility import visible_to
from app.services.catalog.wire import load_units

log = structlog.get_logger()

# After a failed refresh the stale (still valid) row keeps serving; retry no sooner than this.
REFRESH_RETRY = timedelta(hours=24)
# Source priority when several visible foods share a GTIN: own first, then moderator-curated,
# then imported, then other users' approved foods.
_OWN, _ADMIN, _OFF, _OTHERS = 0, 1, 2, 3


@dataclass(frozen=True)
class Found:
    food: Food
    units: list[FoodUnit]
    refresh_due: bool = False


@dataclass(frozen=True)
class NeedsReview:
    payload: dict[str, Any]


@dataclass(frozen=True)
class NotFound:
    pass


LookupResult = Found | NeedsReview | NotFound


@dataclass(frozen=True)
class _Unavailable:
    retry_after_s: int


_Fetched = StoreOutcome | _Unavailable


class CatalogLookup:
    def __init__(
        self,
        sessionmaker: async_sessionmaker[AsyncSession],
        settings: Settings,
        off: OffClient,
        clock: Clock,
    ) -> None:
        self._sessions = sessionmaker
        self._settings = settings
        self._off = off
        self._clock = clock
        self._flights: SingleFlight[_Fetched] = SingleFlight()

    def _ttl(self) -> timedelta:
        return timedelta(days=self._settings.CATALOG_REFRESH_DAYS)

    def _not_found_ttl(self) -> timedelta:
        return timedelta(hours=self._settings.CATALOG_NOT_FOUND_TTL_H)

    async def by_gtin(self, user_id: uuid.UUID, gtin: Gtin) -> LookupResult:
        if not gtin.lookup_in_off:
            return NotFound()
        local = await self._local(user_id, gtin.gtin14)
        if local is not None:
            return local
        cached = await self._cached_negative(gtin.gtin14)
        if cached is not None:
            return cached
        if not self._settings.OFF_ENABLED:
            return NotFound()
        fetched = await self._flights.run(gtin.gtin14, lambda: self._fetch_and_store(gtin))
        match fetched:
            case _Unavailable(retry_after_s=retry_after):
                raise UpstreamUnavailable(retry_after)
            case OffReview(payload=payload):
                return NeedsReview(payload)
            case OffStored(food_id=food_id):
                found = await self._by_id(user_id, food_id)
                return found if found is not None else NotFound()
            case _:
                return NotFound()

    async def refresh(self, gtin: Gtin) -> None:
        """Background refresh of a stale approved row; failures only defer the next attempt."""
        fetched = await self._flights.run(gtin.gtin14, lambda: self._fetch_and_store(gtin))
        if isinstance(fetched, _Unavailable):
            until = self._clock() + max(REFRESH_RETRY, timedelta(seconds=fetched.retry_after_s))
            await defer_refresh(self._sessions, gtin.gtin14, until)

    async def _local(self, user_id: uuid.UUID, gtin14: str) -> Found | None:
        rank = case(
            (Food.created_by == user_id, _OWN),
            (Food.source == FoodSource.ADMIN, _ADMIN),
            (Food.source == FoodSource.OFF, _OFF),
            else_=_OTHERS,
        )
        async with self._sessions() as session:
            food = await session.scalar(
                select(Food)
                .where(Food.gtin14 == gtin14, visible_to(user_id))
                .order_by(rank, Food.created_at.desc(), Food.id)
                .limit(1)
            )
            if food is None:
                return None
            units = (await load_units(session, [food.id])).get(food.id, [])
            return Found(food, list(units), await self._refresh_due(session, food, gtin14))

    async def _refresh_due(self, session: AsyncSession, food: Food, gtin14: str) -> bool:
        if (
            food.source is not FoodSource.OFF
            or food.status is not FoodStatus.APPROVED
            or food.locked_at is not None
            or food.fetched_at is None
            or not self._settings.OFF_ENABLED
        ):
            return False
        now = self._clock()
        if now - food.fetched_at < self._ttl():
            return False
        next_attempt = await session.scalar(
            select(BarcodeLookup.next_attempt_at).where(BarcodeLookup.gtin14 == gtin14)
        )
        return next_attempt is None or next_attempt <= now

    async def _by_id(self, user_id: uuid.UUID, food_id: uuid.UUID) -> Found | None:
        async with self._sessions() as session:
            food = await session.scalar(select(Food).where(Food.id == food_id, visible_to(user_id)))
            if food is None:
                return None
            units = (await load_units(session, [food.id])).get(food.id, [])
            return Found(food, list(units))

    async def _cached_negative(self, gtin14: str) -> LookupResult | None:
        async with self._sessions() as session:
            row = await session.scalar(
                select(BarcodeLookup).where(
                    BarcodeLookup.gtin14 == gtin14,
                    BarcodeLookup.next_attempt_at > self._clock(),
                    BarcodeLookup.outcome.in_(
                        (LookupOutcome.NOT_FOUND, LookupOutcome.NEEDS_REVIEW)
                    ),
                )
            )
        if row is None:
            return None
        if row.outcome is LookupOutcome.NEEDS_REVIEW and row.payload is not None:
            return NeedsReview(row.payload)
        return NotFound()

    async def _fetch_and_store(self, gtin: Gtin) -> _Fetched:
        result = await self._off.fetch(gtin)
        now = self._clock()
        match result:
            case OffUnavailable(retry_after_s=retry_after):
                return _Unavailable(retry_after)
            case OffNotFound():
                async with self._sessions() as session, session.begin():
                    await record_lookup(
                        session, gtin.gtin14, LookupOutcome.NOT_FOUND, now, self._not_found_ttl()
                    )
                log.info("off_lookup", gtin=gtin.gtin14, outcome="not_found")
                return OffMissing()
            case OffFound(product=product):
                stored = await store_off_product(
                    self._sessions,
                    gtin.gtin14,
                    clean_product(product),
                    now,
                    self._ttl(),
                    self._not_found_ttl(),
                )
                log.info("off_lookup", gtin=gtin.gtin14, outcome=type(stored).__name__)
                return stored
