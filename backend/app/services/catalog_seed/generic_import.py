"""Imports the curated generic foods (source = reference) into the shared catalog.

Idempotent: rows are keyed by `external_id` ("usda:<fdc_id>"). A re-run changes only rows whose
content differs. Moderator decisions win: a hidden/rejected row is never resurrected and a row
fixed by hand (`locked_at`) is never overwritten. Rows that fail the sanity checks are skipped
and reported, never stored.
"""

import uuid
from collections.abc import Sequence
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any

import structlog
from sqlalchemy import select, text
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.ids import uuid7
from app.models import Food, FoodSource, FoodStatus
from app.services.catalog.store import to_ms
from app.services.catalog_seed.mapping import SeedRow
from app.services.catalog_seed.units import sync_units
from app.services.catalog_seed.usda import UsdaNutrients

log = structlog.get_logger()

CHUNK_SIZE = 500
PER100_COLUMNS = ("kcal", "protein", "fat", "carbs", "fiber", "sugar", "salt")
NUMBER_PRECISION = 2  # 0.01 g is far below any label's precision; keeps re-imports byte-stable


@dataclass
class ImportReport:
    inserted: int = 0
    updated: int = 0
    unchanged: int = 0
    protected: int = 0  # hidden / rejected / hand-fixed rows left alone
    missing: list[str] = field(default_factory=list)  # in the mapping, not in the dataset
    rejected: list[tuple[str, str]] = field(default_factory=list)  # (external_id, reason)
    # In the database but no longer in the mapping (removed or renamed id); `--prune` hides them.
    orphans: list[str] = field(default_factory=list)
    pruned: int = 0

    @property
    def skipped(self) -> int:
        return len(self.missing) + len(self.rejected)


def _round(value: float | None) -> float | None:
    return None if value is None else round(value, NUMBER_PRECISION)


def _values(row: SeedRow, nutrients: UsdaNutrients) -> dict[str, Any]:
    per100 = nutrients.per100()
    return {
        "name": row.name_ru,
        "synonyms": row.stored_synonyms,
        **{c: _round(per100[c]) for c in PER100_COLUMNS},
    }


def _differs(food: Food, values: dict[str, Any]) -> bool:
    return any(getattr(food, column) != value for column, value in values.items())


async def _import_chunk(
    session: AsyncSession,
    chunk: Sequence[tuple[SeedRow, dict[str, Any]]],
    now: datetime,
    report: ImportReport,
) -> None:
    now_ms = to_ms(now)
    existing = {
        f.external_id: f
        for f in await session.scalars(
            select(Food)
            .where(
                Food.source == FoodSource.REFERENCE,
                Food.external_id.in_([row.external_id for row, _ in chunk]),
            )
            .with_for_update()
        )
    }
    units: dict[uuid.UUID, dict[str, float]] = {}
    for row, values in chunk:
        wanted_units = {u.name: u.grams for u in row.units}
        food = existing.get(row.external_id)
        if food is None:
            food_id = await session.scalar(
                insert(Food)
                .values(
                    id=uuid7(),
                    source=FoodSource.REFERENCE,
                    status=FoodStatus.APPROVED,
                    external_id=row.external_id,
                    created_at=now_ms,
                    updated_at=now_ms,
                    **values,
                )
                # A literal predicate: with a bound parameter Postgres cannot match the partial
                # index once the statement switches to a generic plan (after ~5 executions).
                .on_conflict_do_nothing(
                    index_elements=[Food.external_id], index_where=text("source = 'reference'")
                )
                .returning(Food.id)
            )
            if food_id is None:  # a concurrent import inserted it first: leave it to the next run
                report.protected += 1
                continue
            report.inserted += 1
            units[food_id] = wanted_units
        elif food.status is not FoodStatus.APPROVED or food.locked_at is not None:
            report.protected += 1
        else:
            if _differs(food, values):
                for column, value in values.items():
                    setattr(food, column, value)
                food.updated_at = max(food.updated_at + 1, now_ms)
                report.updated += 1
            else:
                report.unchanged += 1
            units[food.id] = wanted_units
    await session.flush()
    await sync_units(session, units, now_ms)


async def import_generic(
    sessionmaker: async_sessionmaker[AsyncSession],
    rows: Sequence[SeedRow],
    nutrients: dict[str, UsdaNutrients],
    now: datetime,
    *,
    prune: bool = False,
) -> ImportReport:
    """Upsert every mapped food that is present in `nutrients` and passes the sanity checks."""
    report = ImportReport()
    accepted: list[tuple[SeedRow, dict[str, Any]]] = []
    for row in rows:
        found = nutrients.get(row.source_id)
        if found is None:
            report.missing.append(row.external_id)
            log.warning("seed_missing", external_id=row.external_id)
            continue
        reason = found.rejection()
        if reason is not None:
            report.rejected.append((row.external_id, reason))
            log.warning("seed_rejected", external_id=row.external_id, reason=reason)
            continue
        accepted.append((row, _values(row, found)))
    await upsert_rows(sessionmaker, accepted, now, report)
    await find_orphans(
        sessionmaker,
        {row.external_id for row in rows},
        {f"{row.source}:" for row in rows},
        now,
        prune,
        report,
    )
    log.info(
        "seed_generic_done",
        inserted=report.inserted,
        updated=report.updated,
        unchanged=report.unchanged,
        protected=report.protected,
        skipped=report.skipped,
        orphans=len(report.orphans),
        pruned=report.pruned,
    )
    return report


async def upsert_rows(
    sessionmaker: async_sessionmaker[AsyncSession],
    accepted: Sequence[tuple[SeedRow, dict[str, Any]]],
    now: datetime,
    report: ImportReport,
) -> None:
    """Write already checked rows in chunks, one short transaction each."""
    for start in range(0, len(accepted), CHUNK_SIZE):
        async with sessionmaker() as session, session.begin():
            await _import_chunk(session, accepted[start : start + CHUNK_SIZE], now, report)


async def find_orphans(
    sessionmaker: async_sessionmaker[AsyncSession],
    mapped: set[str],
    prefixes: set[str],
    now: datetime,
    prune: bool,
    report: ImportReport,
) -> None:
    """Reference rows of the given id prefixes that the current input no longer has."""
    async with sessionmaker() as session, session.begin():
        stored = await session.scalars(select(Food).where(Food.source == FoodSource.REFERENCE))
        for food in stored:
            ext = food.external_id or ""
            if not ext.startswith(tuple(prefixes)) or ext in mapped:
                continue
            report.orphans.append(ext)
            if prune and food.status is FoodStatus.APPROVED and food.locked_at is None:
                food.status = FoodStatus.HIDDEN
                food.updated_at = max(food.updated_at + 1, to_ms(now))
                report.pruned += 1
