"""Streaming export bodies (JSON document, CSV datasets).

Every stream opens its own session in one REPEATABLE READ, READ ONLY transaction so all sections
come from a single consistent snapshot, with a statement timeout and `yield_per` batches so a
large account never sits in memory. A body that was cut off mid-way is detectable: the JSON
document only gets its `"end": {"complete": true}` member after every section was written.
"""

import csv
import io
import json
import time
import uuid
from collections.abc import AsyncIterator, Callable
from dataclasses import dataclass
from datetime import UTC, date, datetime
from decimal import ROUND_HALF_UP, Decimal
from typing import Any, cast

import structlog
from sqlalchemy import Select, select, text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker
from sqlalchemy.orm import aliased

from app.models import DiaryEntry, Food, MealSlot, Recipe, User, WaterEntry, WeightEntry
from app.services.catalog.visibility import visible_to
from app.services.export.sections import SECTIONS, ExportContext, ExportSection

log = structlog.get_logger()

EXPORT_FORMAT = "vyta-export"
EXPORT_VERSION = 1
BATCH_SIZE = 500
CSV_BOM = "﻿"
CSV_DELIMITER = ";"
# Spreadsheet applications evaluate cells starting with these characters as formulas.
FORMULA_PREFIXES = ("=", "+", "-", "@", "\t", "\r")
MS_PER_S = 1000

DIARY_HEADER = (
    "date",
    "meal_slot",
    "meal_name",
    "item_name",
    "grams",
    "kcal",
    "protein_g",
    "fat_g",
    "carbs_g",
    "fiber_g",
    "sugar_g",
    "salt_g",
    "status",
)
WATER_HEADER = ("date", "ml", "created_at")
WEIGHT_HEADER = ("date", "weight_kg")

# Decimal places per nutrient column: kcal whole, grams 0.1 g, salt 0.01 g (it is a small
# number: a pinch is ~0.3 g, and one decimal would hide most of it).
_ONE_DECIMAL = Decimal("0.1")
_TWO_DECIMALS = Decimal("0.01")
_WHOLE = Decimal(1)
_SNAPSHOT_COLUMNS: tuple[tuple[str, Decimal], ...] = (
    ("kcal", _WHOLE),
    ("protein", _ONE_DECIMAL),
    ("fat", _ONE_DECIMAL),
    ("carbs", _ONE_DECIMAL),
    ("fiber", _ONE_DECIMAL),
    ("sugar", _ONE_DECIMAL),
    ("salt", _TWO_DECIMALS),
)


@dataclass(frozen=True)
class ExportStreamConfig:
    sessionmaker: async_sessionmaker[AsyncSession]
    statement_timeout_ms: int
    idle_in_transaction_timeout_ms: int = 60_000
    max_duration_s: float = 600.0


class ExportDeadlineExceeded(RuntimeError):
    """The stream ran longer than allowed; the body is cut off (no "complete" marker)."""


def _check_deadline(deadline: float) -> None:
    if time.monotonic() > deadline:
        raise ExportDeadlineExceeded


async def _open_snapshot(session: AsyncSession, config: ExportStreamConfig) -> None:
    await session.connection(
        execution_options={"isolation_level": "REPEATABLE READ", "postgresql_readonly": True}
    )
    # LOCAL: reset when the transaction ends, never leaks into the pooled connection.
    await session.execute(text(f"SET LOCAL statement_timeout = {int(config.statement_timeout_ms)}"))
    await session.execute(
        text(
            "SET LOCAL idle_in_transaction_session_timeout = "
            f"{int(config.idle_in_transaction_timeout_ms)}"
        )
    )


def _dump(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"), default=_json_default)


def _json_default(value: Any) -> str:
    if isinstance(value, datetime | date):
        return value.isoformat()
    raise TypeError(f"not JSON serializable: {type(value).__name__}")


async def stream_json_export(
    config: ExportStreamConfig, user_id: uuid.UUID, now: datetime
) -> AsyncIterator[bytes]:
    ctx = ExportContext(user_id=user_id, now=now)
    async with config.sessionmaker() as session:
        await _open_snapshot(session, config)
        deadline = time.monotonic() + config.max_duration_s
        user = await session.get(User, user_id)
        if user is None:
            return  # account deleted meanwhile: an empty body, never a "complete" document
        head = {
            "format": EXPORT_FORMAT,
            "version": EXPORT_VERSION,
            "exported_at": now.astimezone(UTC).isoformat(),
            "user": {
                "id": str(user.id),
                "email": user.email,
                "role": user.role.value,
                "created_at": user.created_at.isoformat(),
            },
        }
        # Open the object and splice the head members in; sections follow member by member.
        yield (_dump(head)[:-1]).encode()
        counts: dict[str, int] = {}
        for section in SECTIONS:
            counts[section.name] = 0
            async for chunk in _section_chunks(session, section, ctx, counts, deadline):
                yield chunk
        end = {"row_counts": counts, "complete": True}
        yield f',"end":{_dump(end)}}}'.encode()


async def _section_chunks(
    session: AsyncSession,
    section: ExportSection,
    ctx: ExportContext,
    counts: dict[str, int],
    deadline: float,
) -> AsyncIterator[bytes]:
    yield f',"{section.name}":['.encode()
    stmt = section.statement(ctx.user_id).execution_options(yield_per=BATCH_SIZE)
    buffer: list[str] = []
    result = await session.stream_scalars(stmt)
    async for row in result:
        buffer.append(_dump(section.to_json(row, ctx)))
        counts[section.name] += 1
        if len(buffer) >= BATCH_SIZE:
            _check_deadline(deadline)
            yield _join(buffer, first=counts[section.name] == len(buffer))
            buffer = []
    if buffer:
        yield _join(buffer, first=counts[section.name] == len(buffer))
    yield b"]"


def _join(items: list[str], *, first: bool) -> bytes:
    body = ",".join(items)
    return (body if first else "," + body).encode()


# --- CSV -----------------------------------------------------------------------------------


def neutralize_formula(value: str) -> str:
    """Prefix a text cell that a spreadsheet would run as a formula (CSV injection)."""
    return "'" + value if value.startswith(FORMULA_PREFIXES) else value


def format_number(value: float, places: Decimal) -> str:
    """Round half up (not Python's banker's rounding) and print without exponent."""
    return format(Decimal(str(value)).quantize(places, rounding=ROUND_HALF_UP), "f")


class _CsvWriter:
    def __init__(self) -> None:
        self._buffer = io.StringIO()
        self._writer = csv.writer(
            self._buffer, delimiter=CSV_DELIMITER, quoting=csv.QUOTE_MINIMAL, lineterminator="\r\n"
        )

    def row(self, cells: tuple[str, ...]) -> bytes:
        self._writer.writerow(cells)
        data = self._buffer.getvalue().encode()
        self._buffer.seek(0)
        self._buffer.truncate()
        return data


def _diary_statement(user_id: uuid.UUID) -> Select[Any]:
    recipe = aliased(Recipe)
    slot = aliased(MealSlot)
    return (
        select(
            DiaryEntry.date,
            DiaryEntry.meal_slot,
            slot.name.label("slot_name"),
            Food.name.label("food_name"),
            recipe.name.label("recipe_name"),
            DiaryEntry.grams,
            DiaryEntry.nutrients_snapshot,
            DiaryEntry.status,
        )
        .select_from(DiaryEntry)
        # The item name follows the catalog visibility rule: another user's private food
        # (reachable only through a stale reference) must not leak its name.
        .outerjoin(Food, (Food.id == DiaryEntry.food_id) & visible_to(user_id))
        .outerjoin(
            recipe, (recipe.id == DiaryEntry.recipe_id) & (recipe.user_id == DiaryEntry.user_id)
        )
        .outerjoin(slot, (slot.user_id == DiaryEntry.user_id) & (slot.key == DiaryEntry.meal_slot))
        .where(DiaryEntry.user_id == user_id, DiaryEntry.deleted_at.is_(None))
        .order_by(DiaryEntry.date, DiaryEntry.created_at, DiaryEntry.id)
    )


def _water_statement(user_id: uuid.UUID) -> Select[Any]:
    stmt = (
        select(WaterEntry.date, WaterEntry.ml, WaterEntry.created_at)
        .where(WaterEntry.user_id == user_id, WaterEntry.deleted_at.is_(None))
        .order_by(WaterEntry.date, WaterEntry.created_at, WaterEntry.id)
    )
    return cast("Select[Any]", stmt)


def _weight_statement(user_id: uuid.UUID) -> Select[Any]:
    stmt = (
        select(WeightEntry.date, WeightEntry.weight_kg)
        .where(WeightEntry.user_id == user_id, WeightEntry.deleted_at.is_(None))
        .order_by(WeightEntry.date)
    )
    return cast("Select[Any]", stmt)


def _diary_cells(row: Any) -> tuple[str, ...]:
    snapshot: dict[str, Any] = row.nutrients_snapshot or {}
    nutrients = tuple(
        format_number(snapshot[key], places) if snapshot.get(key) is not None else ""
        for key, places in _SNAPSHOT_COLUMNS
    )
    item_name = row.food_name or row.recipe_name or ""
    return (
        row.date.isoformat(),
        neutralize_formula(row.meal_slot),
        neutralize_formula(row.slot_name or row.meal_slot),
        neutralize_formula(item_name),
        format_number(row.grams, _ONE_DECIMAL),
        *nutrients,
        row.status,
    )


def _water_cells(row: Any) -> tuple[str, ...]:
    created = datetime.fromtimestamp(row.created_at / MS_PER_S, UTC).isoformat()
    return (row.date.isoformat(), str(row.ml), created)


def _weight_cells(row: Any) -> tuple[str, ...]:
    return (row.date.isoformat(), format_number(row.weight_kg, _ONE_DECIMAL))


CsvDataset = tuple[tuple[str, ...], Callable[[uuid.UUID], Select[Any]], Callable[[Any], Any]]
CSV_DATASETS: dict[str, CsvDataset] = {
    "diary": (DIARY_HEADER, _diary_statement, _diary_cells),
    "water": (WATER_HEADER, _water_statement, _water_cells),
    "weight": (WEIGHT_HEADER, _weight_statement, _weight_cells),
}


async def stream_csv_export(
    config: ExportStreamConfig, user_id: uuid.UUID, dataset: str
) -> AsyncIterator[bytes]:
    header, statement, to_cells = CSV_DATASETS[dataset]
    writer = _CsvWriter()
    async with config.sessionmaker() as session:
        await _open_snapshot(session, config)
        deadline = time.monotonic() + config.max_duration_s
        yield CSV_BOM.encode() + writer.row(header)
        result = await session.stream(statement(user_id).execution_options(yield_per=BATCH_SIZE))
        pending: list[bytes] = []
        async for row in result:
            pending.append(writer.row(to_cells(row)))
            if len(pending) >= BATCH_SIZE:
                _check_deadline(deadline)
                yield b"".join(pending)
                pending = []
        if pending:
            yield b"".join(pending)
