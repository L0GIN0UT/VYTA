"""Streams an Open Food Facts bulk export and imports the products sold in Russia (source = off).

Input is the official CSV (tab-separated, `.csv` or `.csv.gz`) or JSONL (`.jsonl` / `.jsonl.gz`)
export. Memory is bounded: the file is read row by row and written in chunks. Every product goes
through the same cleaning as a live barcode lookup (`clean_product`) and only products that are
approved by it (complete, plausible kcal / protein / fat / carbs per 100 g, energy consistent with
the macros) are stored; anything else is counted, not kept. Rows are keyed by GTIN-14, so the
import is idempotent; moderator decisions (hidden / rejected / hand-fixed) are never overridden.
Data: (c) Open Food Facts contributors, ODbL 1.0.

Differences between the CSV and the API shape the cleaning cannot see: the CSV has no
`product_quantity_unit` / `serving_quantity_unit` / `product_name_ru`, so a drink is recognised by
its `categories_tags` (-> `per_100ml` flag, as for live lookups) and the name is `product_name`.
A serving larger than the package is dropped (a data entry error). An existing row that is as new
as the dump's (`off_last_modified`) is left alone; a quarantined (`pending`) row whose data now
passes is promoted to `approved`.
"""

import csv
import dataclasses
import gzip
import json
import uuid
from collections import Counter
from collections.abc import Iterable, Iterator, Mapping
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Any, TextIO

import structlog
from sqlalchemy import select, text
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.gtin import GtinError, display_gtin, parse_gtin
from app.core.ids import uuid7
from app.models import Food, FoodSource, FoodStatus
from app.services.catalog.off_cleaning import (
    UNIT_PACKAGE,
    UNIT_SERVING,
    CleanedProduct,
    clean_product,
)
from app.services.catalog.store import to_ms
from app.services.catalog_seed.units import sync_units

log = structlog.get_logger()

RUSSIA_TAG = "en:russia"
CHUNK_SIZE = 500
PROGRESS_EVERY = 250_000
CSV_FIELD_LIMIT = 1 << 26  # OFF has very long ingredient texts; the importer never reads them
CSV_DELIMITER = "\t"
MAX_JSONL_LINE = 4 * 1024 * 1024  # a product is a few KiB; anything bigger is garbage or hostile
BAD_LINE = "bad_line"
# categories_tags that mean "sold by volume": nutrition is per 100 ml.
BEVERAGE_TAGS = frozenset(
    {
        "en:beverages",
        "en:waters",
        "en:milks",
        "en:juices-and-nectars",
        "en:fruit-juices",
        "en:sodas",
    }
)
# CSV columns that make up the product (everything else in the 200+ columns is ignored).
_NUTRIMENT_COLUMNS = (
    "energy-kcal_100g",
    "energy-kj_100g",
    "energy_100g",
    "proteins_100g",
    "fat_100g",
    "carbohydrates_100g",
    "fiber_100g",
    "sugars_100g",
    "salt_100g",
    "sodium_100g",
    "alcohol_100g",
    "polyols_100g",
)
_PLAIN_COLUMNS = (
    "product_name",
    "brands",
    "serving_quantity",
    "product_quantity",
    "last_modified_t",
)
_REQUIRED_COLUMNS = frozenset({"code", "countries_tags", *_NUTRIMENT_COLUMNS[:6]})
_ROW_COLUMNS = ("code", "countries_tags", "categories_tags", *_PLAIN_COLUMNS, *_NUTRIMENT_COLUMNS)


class OffDumpError(ValueError):
    """The file is not a recognisable Open Food Facts export."""


@dataclass
class OffImportReport:
    scanned: int = 0
    russian: int = 0
    qualifying: int = 0
    inserted: int = 0
    updated: int = 0
    unchanged: int = 0
    protected: int = 0  # hidden / rejected / hand-fixed rows left alone
    not_stored: Counter[str] = field(default_factory=Counter)  # reason -> products


def _open_text(path: Path) -> TextIO:
    if path.suffix == ".gz":
        return gzip.open(path, "rt", encoding="utf-8", errors="replace", newline="")
    return path.open(encoding="utf-8", errors="replace", newline="")


def _split_tags(value: str) -> list[str]:
    return [t for t in value.split(",") if t]


def _csv_products(handle: TextIO) -> Iterator[dict[str, Any]]:
    csv.field_size_limit(CSV_FIELD_LIMIT)
    reader = csv.reader(handle, delimiter=CSV_DELIMITER, quoting=csv.QUOTE_NONE)
    header = next(reader, None)
    if header is None or not _REQUIRED_COLUMNS <= set(header):
        raise OffDumpError("not an Open Food Facts CSV export (columns missing)")
    index = {name: header.index(name) for name in _ROW_COLUMNS if name in header}
    width = max(index.values()) + 1
    for row in reader:
        if len(row) < width:
            continue
        tags = row[index["countries_tags"]]
        if RUSSIA_TAG not in tags.split(","):
            yield {"code": row[index["code"]], "countries_tags": []}  # cheap: counted, skipped
            continue
        product: dict[str, Any] = {"code": row[index["code"]], "countries_tags": _split_tags(tags)}
        for name in _PLAIN_COLUMNS:
            if name in index and row[index[name]]:
                product[name] = row[index[name]]
        if "categories_tags" in index and BEVERAGE_TAGS & set(
            _split_tags(row[index["categories_tags"]])
        ):
            product["product_quantity_unit"] = "ml"
        product["nutriments"] = {
            name: row[index[name]]
            for name in _NUTRIMENT_COLUMNS
            if name in index and row[index[name]]
        }
        yield product


def _jsonl_products(handle: TextIO) -> Iterator[dict[str, Any]]:
    while line := handle.readline(MAX_JSONL_LINE + 1):
        if len(line) > MAX_JSONL_LINE:
            while line and not line.endswith("\n"):  # skip the rest of the oversized line
                line = handle.readline(MAX_JSONL_LINE)
            yield {BAD_LINE: True}
            continue
        try:
            product = json.loads(line)
        except (ValueError, RecursionError):
            yield {BAD_LINE: True}
            continue
        yield product if isinstance(product, dict) else {BAD_LINE: True}


def iter_off_products(path: Path) -> Iterator[dict[str, Any]]:
    """Products of an OFF export in the shape `clean_product` expects, plus their `code`."""
    name = path.name.removesuffix(".gz")
    with _open_text(path) as handle:
        if name.endswith(".csv"):
            yield from _csv_products(handle)
        elif name.endswith(".jsonl"):
            yield from _jsonl_products(handle)
        else:
            raise OffDumpError("expected a .csv, .csv.gz, .jsonl or .jsonl.gz file")


def _countries(product: Mapping[str, Any]) -> set[str]:
    tags = product.get("countries_tags")
    return {t for t in tags if isinstance(t, str)} if isinstance(tags, list) else set()


def qualify(product: Mapping[str, Any]) -> tuple[str, CleanedProduct] | str:
    """(gtin14, cleaned) of a product worth importing, else the reason it is not."""
    if product.get(BAD_LINE):
        return BAD_LINE
    if RUSSIA_TAG not in _countries(product):
        return "not_russia"
    code = product.get("code")
    try:
        gtin = parse_gtin(code if isinstance(code, str) else "")
    except GtinError:
        return "bad_code"
    if not gtin.lookup_in_off:
        return "not_a_retail_product"
    cleaned = clean_product(product)
    if not cleaned.approved or cleaned.name is None:
        return "incomplete_or_implausible"
    if not any(ch.isalpha() for ch in cleaned.name):
        return "no_name"
    return gtin.gtin14, _drop_oversized_serving(cleaned)


def _drop_oversized_serving(cleaned: CleanedProduct) -> CleanedProduct:
    by_name = {u.name: u.grams for u in cleaned.units}
    serving, package = by_name.get(UNIT_SERVING), by_name.get(UNIT_PACKAGE)
    if serving is None or package is None or serving <= package:
        return cleaned
    units = tuple(u for u in cleaned.units if u.name != UNIT_SERVING)
    return dataclasses.replace(cleaned, units=units)


def _values(cleaned: CleanedProduct, now: datetime) -> dict[str, Any]:
    return {
        "name": cleaned.name,
        "brand": cleaned.brand,
        "quality_flags": list(cleaned.flags),
        "off_last_modified": cleaned.off_last_modified,
        **cleaned.per100,
    }


async def _write_chunk(
    session: AsyncSession,
    chunk: dict[str, CleanedProduct],
    now: datetime,
    report: OffImportReport,
) -> None:
    now_ms = to_ms(now)
    existing = {
        f.gtin14: f
        for f in await session.scalars(
            select(Food)
            .where(Food.source == FoodSource.OFF, Food.gtin14.in_(list(chunk)))
            .with_for_update()
        )
    }
    units: dict[uuid.UUID, dict[str, float]] = {}
    for gtin14, cleaned in chunk.items():
        values = _values(cleaned, now)
        wanted_units = {u.name: u.grams for u in cleaned.units}
        food = existing.get(gtin14)
        if food is None:
            food_id = await session.scalar(
                insert(Food)
                .values(
                    id=uuid7(),
                    gtin=display_gtin(gtin14),
                    source=FoodSource.OFF,
                    status=FoodStatus.APPROVED,
                    created_at=now_ms,
                    updated_at=now_ms,
                    fetched_at=now,
                    **values,
                )
                # A literal predicate: with a bound parameter Postgres cannot match the partial
                # index once the statement switches to a generic plan (after ~5 executions).
                .on_conflict_do_nothing(
                    index_elements=[Food.gtin14], index_where=text("source = 'off'")
                )
                .returning(Food.id)
            )
            if food_id is None:
                report.protected += 1
                continue
            report.inserted += 1
            units[food_id] = wanted_units
        elif food.status in (FoodStatus.HIDDEN, FoodStatus.REJECTED) or food.locked_at is not None:
            report.protected += 1
        else:
            newer = (
                food.status is not FoodStatus.APPROVED  # promotion of a quarantined row
                or food.off_last_modified is None
                or cleaned.off_last_modified is None
                or cleaned.off_last_modified > food.off_last_modified
            )
            changed = newer and (
                food.status is not FoodStatus.APPROVED
                or any(getattr(food, column) != value for column, value in values.items())
            )
            if changed:
                for column, value in values.items():
                    setattr(food, column, value)
                food.status = FoodStatus.APPROVED
                food.updated_at = max(food.updated_at + 1, now_ms)
                report.updated += 1
            else:
                report.unchanged += 1
            units[food.id] = wanted_units
    await session.flush()
    await sync_units(session, units, now_ms)


def _tally(report: OffImportReport, verdict: tuple[str, CleanedProduct] | str) -> bool:
    """Count one scanned product; True when it qualifies."""
    report.scanned += 1
    if isinstance(verdict, str):
        if verdict == BAD_LINE:
            report.not_stored[verdict] += 1
        elif verdict != "not_russia":
            report.russian += 1
            report.not_stored[verdict] += 1
        return False
    report.russian += 1
    report.qualifying += 1
    return True


def count_off_products(products: Iterable[Mapping[str, Any]]) -> OffImportReport:
    """Dry run: how many products would be imported (nothing is written)."""
    report = OffImportReport()
    for product in products:
        _tally(report, qualify(product))
    return report


async def import_off_products(
    sessionmaker: async_sessionmaker[AsyncSession],
    products: Iterable[Mapping[str, Any]],
    now: datetime,
) -> OffImportReport:
    """Import every qualifying product of `products` (a stream: it is consumed once)."""
    report = OffImportReport()
    chunk: dict[str, CleanedProduct] = {}

    async def flush() -> None:
        if chunk:
            async with sessionmaker() as session, session.begin():
                await _write_chunk(session, chunk, now, report)
            chunk.clear()

    for product in products:
        verdict = qualify(product)
        if _tally(report, verdict) and not isinstance(verdict, str):
            chunk[verdict[0]] = verdict[1]  # a later duplicate code form wins within a chunk
            if len(chunk) >= CHUNK_SIZE:
                await flush()
        if report.scanned % PROGRESS_EVERY == 0:
            log.info("seed_off_progress", scanned=report.scanned, qualifying=report.qualifying)
    await flush()
    log.info(
        "seed_off_done",
        scanned=report.scanned,
        russian=report.russian,
        qualifying=report.qualifying,
        inserted=report.inserted,
        updated=report.updated,
        unchanged=report.unchanged,
        protected=report.protected,
    )
    return report
