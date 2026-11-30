"""Russian staples that USDA does not have (творог 5 %, кефир, ряженка, бородинский хлеб, ...).

Each staple is the MEDIAN per-100 g value over the Open Food Facts products sold in Russia whose
name matches a reviewed pattern (`staples.py`). Only products that qualified for the OFF import
(complete, plausible, energy consistent) are counted, and a staple needs at least MIN_PRODUCTS of
them; otherwise it is skipped and listed. The result is a `reference` row with
`external_id = "offmedian:<slug>"` and the product count in `quality_flags`
(`median_of_<n>_off_products`), so the provenance is visible to moderators and in the database.
The median of independent fields is checked with the same sanity gate as every other import.
"""

import re
import statistics
from collections.abc import Iterable, Mapping, Sequence
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any

import structlog
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.services.catalog_seed.generic_import import (
    PER100_COLUMNS,
    ImportReport,
    find_orphans,
    upsert_rows,
)
from app.services.catalog_seed.mapping import STORED_SEPARATOR, SeedRow, SeedUnit
from app.services.catalog_seed.off_dump import qualify
from app.services.catalog_seed.sanity import check_per100

log = structlog.get_logger()

SOURCE = "offmedian"
MIN_PRODUCTS = 8
NUMBER_PRECISION = 2


@dataclass(frozen=True)
class StapleRule:
    slug: str
    name_ru: str
    synonyms: tuple[str, ...]
    include: re.Pattern[str]
    exclude: re.Pattern[str] | None = None
    units: tuple[SeedUnit, ...] = ()

    def matches(self, name: str) -> bool:
        folded = fold(name)
        return bool(self.include.search(folded)) and not (
            self.exclude is not None and self.exclude.search(folded)
        )


@dataclass
class MedianReport:
    scanned: int = 0
    qualifying: int = 0
    counts: dict[str, int] = field(default_factory=dict)  # slug -> matching products
    skipped: list[tuple[str, str]] = field(default_factory=list)  # (slug, reason)
    medians: dict[str, dict[str, float | None]] = field(default_factory=dict)
    imported: ImportReport = field(default_factory=ImportReport)


def fold(text: str) -> str:
    """Lower case, e-diaeresis folded: the form the patterns are written for."""
    return text.lower().replace("ё", "е")


def collect(
    products: Iterable[Mapping[str, Any]], rules: Sequence[StapleRule], report: MedianReport
) -> dict[str, list[dict[str, float | None]]]:
    samples: dict[str, list[dict[str, float | None]]] = {rule.slug: [] for rule in rules}
    for product in products:
        report.scanned += 1
        verdict = qualify(product)
        if isinstance(verdict, str):
            continue
        report.qualifying += 1
        cleaned = verdict[1]
        for rule in rules:
            if cleaned.name is not None and rule.matches(cleaned.name):
                samples[rule.slug].append(dict(cleaned.per100))
    return samples


def median_per100(values: Sequence[Mapping[str, float | None]]) -> dict[str, float | None]:
    """Field-wise median over the products that state the field (the four required always do)."""
    out: dict[str, float | None] = {}
    for column in PER100_COLUMNS:
        stated = [float(v[column]) for v in values if v.get(column) is not None]  # type: ignore[arg-type]
        # An optional field is reported only when most products state it.
        enough = len(stated) * 2 > len(values)
        out[column] = (
            round(statistics.median(stated), NUMBER_PRECISION) if stated and enough else None
        )
    return out


def build_rows(
    rules: Sequence[StapleRule],
    samples: Mapping[str, list[dict[str, float | None]]],
    report: MedianReport,
) -> list[tuple[SeedRow, dict[str, Any]]]:
    accepted: list[tuple[SeedRow, dict[str, Any]]] = []
    for rule in rules:
        found = samples[rule.slug]
        report.counts[rule.slug] = len(found)
        if len(found) < MIN_PRODUCTS:
            report.skipped.append((rule.slug, f"only {len(found)} products"))
            continue
        per100 = median_per100(found)
        reason = check_per100(per100)
        if reason is not None:
            report.skipped.append((rule.slug, reason))
            continue
        report.medians[rule.slug] = per100
        row = SeedRow(SOURCE, rule.slug, rule.name_ru, rule.synonyms, rule.units)
        values: dict[str, Any] = {
            "name": rule.name_ru,
            "synonyms": STORED_SEPARATOR.join(rule.synonyms) or None,
            "quality_flags": [f"median_of_{len(found)}_off_products"],
            **per100,
        }
        accepted.append((row, values))
    return accepted


async def import_staples(
    sessionmaker: async_sessionmaker[AsyncSession] | None,
    rules: Sequence[StapleRule],
    products: Iterable[Mapping[str, Any]],
    now: datetime,
    *,
    prune: bool = False,
) -> MedianReport:
    """Compute the medians from `products` and, with a sessionmaker, upsert them (idempotent)."""
    report = MedianReport()
    accepted = build_rows(rules, collect(products, rules, report), report)
    if sessionmaker is not None:
        await upsert_rows(sessionmaker, accepted, now, report.imported)
        await find_orphans(
            sessionmaker,
            {row.external_id for row, _ in accepted},
            {f"{SOURCE}:"},
            now,
            prune,
            report.imported,
        )
    log.info(
        "seed_staples_done",
        staples=len(accepted),
        skipped=len(report.skipped),
        inserted=report.imported.inserted,
    )
    return report
