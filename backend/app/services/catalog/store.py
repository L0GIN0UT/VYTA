"""Persists a cleaned Open Food Facts product (catalog row, units, lookup record).

One short transaction per call, never held across a network call. There is at most one off row
per GTIN-14 (partial unique index); concurrent writers are serialized by locking that row.
Moderator decisions win over upstream data: hidden/rejected rows are never resurrected and
rows fixed by hand (`locked_at`) are never overwritten.
"""

import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Any

from sqlalchemy import select, text
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.gtin import display_gtin
from app.core.ids import uuid7
from app.models import BarcodeLookup, Food, FoodSource, FoodStatus, FoodUnit, LookupOutcome
from app.services.catalog.off_cleaning import CleanedProduct

_MS = 1000


@dataclass(frozen=True)
class OffStored:
    """An approved off food is in the catalog."""

    food_id: uuid.UUID


@dataclass(frozen=True)
class OffReview:
    """Upstream data failed the checks; `payload` is the draft served to the scanning user."""

    payload: dict[str, Any]


@dataclass(frozen=True)
class OffMissing:
    """Not at OFF, or a moderator blocked the row."""


StoreOutcome = OffStored | OffReview | OffMissing


def review_payload(cleaned: CleanedProduct) -> dict[str, Any]:
    return {
        "name": cleaned.name,
        "brand": cleaned.brand,
        "per100": dict(cleaned.per100),
        "flags": list(cleaned.flags),
    }


def to_ms(moment: datetime) -> int:
    return int(moment.timestamp() * _MS)


async def record_lookup(
    session: AsyncSession,
    gtin14: str,
    outcome: LookupOutcome,
    now: datetime,
    ttl: timedelta,
    *,
    food_id: uuid.UUID | None = None,
    payload: dict[str, Any] | None = None,
) -> None:
    values = {
        "outcome": outcome,
        "food_id": food_id,
        "payload": payload,
        "fetched_at": now,
        "next_attempt_at": now + ttl,
    }
    stmt = insert(BarcodeLookup).values(gtin14=gtin14, attempts=1, **values)
    stmt = stmt.on_conflict_do_update(
        index_elements=[BarcodeLookup.gtin14],
        set_={**values, "attempts": BarcodeLookup.attempts + 1},
    )
    await session.execute(stmt)


async def defer_refresh(
    sessionmaker: async_sessionmaker[AsyncSession], gtin14: str, now: datetime, until: datetime
) -> None:
    """After a failed refresh: do not try again before `until` (the stale row keeps serving).

    Upserts: a food inserted or imported without a lookup row still gets its back-off.
    """
    async with sessionmaker() as session, session.begin():
        food_id = await session.scalar(
            select(Food.id).where(Food.gtin14 == gtin14, Food.source == FoodSource.OFF)
        )
        stmt = insert(BarcodeLookup).values(
            gtin14=gtin14,
            outcome=LookupOutcome.FOUND,
            food_id=food_id,
            fetched_at=now,
            next_attempt_at=until,
            attempts=1,
        )
        await session.execute(
            stmt.on_conflict_do_update(
                index_elements=[BarcodeLookup.gtin14],
                set_={
                    "outcome": LookupOutcome.FOUND,
                    "food_id": food_id,
                    "fetched_at": now,
                    "next_attempt_at": until,
                    "attempts": BarcodeLookup.attempts + 1,
                },
            )
        )


async def store_not_found(
    sessionmaker: async_sessionmaker[AsyncSession],
    gtin14: str,
    now: datetime,
    ttl: timedelta,
    negative_ttl: timedelta,
) -> None:
    """OFF does not know the code. An approved row we already serve is kept (and its refresh
    pushed out); only a code with no usable row becomes a negative-cache entry."""
    async with sessionmaker() as session, session.begin():
        row = await _lock_off_row(session, gtin14)
        if row is not None and row.status is FoodStatus.APPROVED:
            row.fetched_at = now
            await record_lookup(session, gtin14, LookupOutcome.FOUND, now, ttl, food_id=row.id)
        else:
            await record_lookup(session, gtin14, LookupOutcome.NOT_FOUND, now, negative_ttl)


def _row_values(cleaned: CleanedProduct, status: FoodStatus, now: datetime) -> dict[str, Any]:
    return {
        "name": cleaned.name,
        "brand": cleaned.brand,
        "status": status,
        "quality_flags": list(cleaned.flags),
        "fetched_at": now,
        "off_last_modified": cleaned.off_last_modified,
        "updated_at": to_ms(now),
        **cleaned.per100,
    }


async def _lock_off_row(session: AsyncSession, gtin14: str) -> Food | None:
    return await session.scalar(
        select(Food)
        .where(Food.gtin14 == gtin14, Food.source == FoodSource.OFF)
        .with_for_update()
        .execution_options(populate_existing=True)
    )


async def _insert_off_row(
    session: AsyncSession, gtin14: str, cleaned: CleanedProduct, status: FoodStatus, now: datetime
) -> Food | None:
    now_ms = to_ms(now)
    stmt = (
        insert(Food)
        .values(
            id=uuid7(),
            gtin=display_gtin(gtin14),
            source=FoodSource.OFF,
            created_at=now_ms,
            **_row_values(cleaned, status, now),
        )
        .on_conflict_do_nothing(index_elements=[Food.gtin14], index_where=text("source = 'off'"))
        .returning(Food.id)
    )
    food_id = (await session.execute(stmt)).scalar_one_or_none()
    return None if food_id is None else await session.get(Food, food_id)


async def _replace_units(
    session: AsyncSession, food: Food, cleaned: CleanedProduct, now: datetime
) -> None:
    """Sync the OFF-owned units to `cleaned`, keeping the ids of units that still exist.

    Clients cache units by id (diary entries reference them), so a refresh matches by name,
    updates grams in place and only deletes/inserts units that disappeared/appeared.
    """
    existing = {
        u.name: u
        for u in await session.scalars(
            select(FoodUnit).where(FoodUnit.food_id == food.id, FoodUnit.owner_id.is_(None))
        )
    }
    wanted = {unit.name: unit for unit in cleaned.units}
    for name, unit in existing.items():
        if name not in wanted:
            await session.delete(unit)
        elif unit.grams != wanted[name].grams:
            unit.grams = wanted[name].grams
            unit.updated_at = to_ms(now)
    session.add_all(
        FoodUnit(
            id=uuid7(),
            food_id=food.id,
            owner_id=None,
            name=name,
            grams=unit.grams,
            updated_at=to_ms(now),
        )
        for name, unit in wanted.items()
        if name not in existing
    )


_BLOCKED = (FoodStatus.HIDDEN, FoodStatus.REJECTED)


class _LostInsertRace:
    """Another transaction inserted the row first: decide again with its row."""


async def store_off_product(
    sessionmaker: async_sessionmaker[AsyncSession],
    gtin14: str,
    cleaned: CleanedProduct,
    now: datetime,
    ttl: timedelta,
    negative_ttl: timedelta,
) -> StoreOutcome:
    async with sessionmaker() as session, session.begin():
        row = await _lock_off_row(session, gtin14)
        outcome = await _decide(session, row, gtin14, cleaned, now, ttl, negative_ttl)
        if isinstance(outcome, _LostInsertRace):
            # Waits for the winner's commit, then applies the same rules on top of its row.
            row = await _lock_off_row(session, gtin14)
            outcome = await _decide(session, row, gtin14, cleaned, now, ttl, negative_ttl)
        if isinstance(outcome, _LostInsertRace):
            raise RuntimeError("off row vanished during upsert")
        return outcome


async def _decide(
    session: AsyncSession,
    row: Food | None,
    gtin14: str,
    cleaned: CleanedProduct,
    now: datetime,
    ttl: timedelta,
    negative_ttl: timedelta,
) -> StoreOutcome | _LostInsertRace:
    """The one place that decides what an upstream product does to the catalog."""
    if row is not None and row.status in _BLOCKED:  # a moderator's decision wins over imports
        await record_lookup(session, gtin14, LookupOutcome.NOT_FOUND, now, negative_ttl)
        return OffMissing()
    if row is not None and row.status is FoodStatus.APPROVED:
        # Refresh: keep hand-fixed rows and never replace good data with bad data.
        if row.locked_at is None and cleaned.approved:
            await _apply(session, row, cleaned, FoodStatus.APPROVED, now)
        else:
            row.fetched_at = now
        await record_lookup(session, gtin14, LookupOutcome.FOUND, now, ttl, food_id=row.id)
        return OffStored(row.id)
    status = FoodStatus.APPROVED if cleaned.approved else FoodStatus.PENDING
    food = row
    if cleaned.storable:
        if row is None:
            food = await _insert_off_row(session, gtin14, cleaned, status, now)
            if food is None:
                return _LostInsertRace()
            await _replace_units(session, food, cleaned, now)
        else:
            await _apply(session, row, cleaned, status, now)
    if cleaned.approved:
        assert food is not None  # noqa: S101  (approved implies storable)
        await record_lookup(session, gtin14, LookupOutcome.FOUND, now, ttl, food_id=food.id)
        return OffStored(food.id)
    payload = review_payload(cleaned)
    await record_lookup(
        session,
        gtin14,
        LookupOutcome.NEEDS_REVIEW,
        now,
        negative_ttl,
        food_id=None if food is None else food.id,
        payload=payload,
    )
    return OffReview(payload)


async def _apply(
    session: AsyncSession, food: Food, cleaned: CleanedProduct, status: FoodStatus, now: datetime
) -> None:
    for column, value in _row_values(cleaned, status, now).items():
        setattr(food, column, value)
    await session.flush()
    await _replace_units(session, food, cleaned, now)
