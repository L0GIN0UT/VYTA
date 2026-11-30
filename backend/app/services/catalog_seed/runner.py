"""Operator entry points of the catalog seeding (called by `python -m app.cli`)."""

from collections.abc import Sequence
from pathlib import Path

from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.clock import utc_now
from app.services.catalog_seed.generic_import import ImportReport, import_generic
from app.services.catalog_seed.mapping import DEFAULT_MAPPING, SOURCE_USDA, load_mapping
from app.services.catalog_seed.off_dump import (
    OffImportReport,
    count_off_products,
    import_off_products,
    iter_off_products,
)
from app.services.catalog_seed.off_medians import MedianReport, import_staples
from app.services.catalog_seed.staples import STAPLES
from app.services.catalog_seed.usda import UsdaNutrients, read_usda_nutrients

MAX_LISTED = 25


async def run_generic(
    sessionmaker: async_sessionmaker[AsyncSession],
    files: Sequence[Path],
    mapping: Path = DEFAULT_MAPPING,
    *,
    prune: bool = False,
) -> ImportReport:
    """Import the reviewed mapping, reading nutrients from the given USDA dataset file(s)."""
    rows = [r for r in load_mapping(mapping) if r.source == SOURCE_USDA]
    wanted = {r.source_id for r in rows}
    nutrients: dict[str, UsdaNutrients] = {}
    for file in files:
        nutrients.update(read_usda_nutrients(file, wanted))
    return await import_generic(sessionmaker, rows, nutrients, utc_now(), prune=prune)


def format_generic(report: ImportReport) -> str:
    lines = [
        f"Generic foods: {report.inserted} inserted, {report.updated} updated, "
        f"{report.unchanged} unchanged, {report.protected} protected (moderated), "
        f"{report.skipped} skipped",
    ]
    lines += [f"  rejected {ext}: {why}" for ext, why in report.rejected[:MAX_LISTED]]
    lines += [f"  not in dataset: {ext}" for ext in report.missing[:MAX_LISTED]]
    if report.orphans:
        lines.append(
            f"  {len(report.orphans)} in the database but not in the mapping "
            f"({report.pruned} hidden by --prune): " + ", ".join(report.orphans[:MAX_LISTED])
        )
    return "\n".join(lines)


async def run_off(
    sessionmaker: async_sessionmaker[AsyncSession] | None, file: Path
) -> OffImportReport:
    """Import (or, with no sessionmaker, only count) the Russian products of an OFF export."""
    products = iter_off_products(file)
    if sessionmaker is None:
        return count_off_products(products)
    return await import_off_products(sessionmaker, products, utc_now())


def format_off(report: OffImportReport, *, dry_run: bool) -> str:
    head = (
        f"Open Food Facts: {report.scanned} products scanned, {report.russian} sold in Russia, "
        f"{report.qualifying} qualify"
    )
    if not dry_run:
        head += (
            f"; {report.inserted} inserted, {report.updated} updated, "
            f"{report.unchanged} unchanged, {report.protected} protected"
        )
    lines = [head]
    lines += [f"  not stored ({why}): {n}" for why, n in report.not_stored.most_common()]
    return "\n".join(lines)


async def run_staples(
    sessionmaker: async_sessionmaker[AsyncSession] | None, file: Path, *, prune: bool = False
) -> MedianReport:
    """Medians of Russian staples from an OFF export; without a sessionmaker nothing is written."""
    return await import_staples(
        sessionmaker, STAPLES, iter_off_products(file), utc_now(), prune=prune
    )


def format_staples(report: MedianReport, *, dry_run: bool) -> str:
    lines = [
        f"Staples: {report.scanned} products scanned, {report.qualifying} qualifying; "
        f"{len(report.medians)} medians, {len(report.skipped)} skipped"
        + (
            ""
            if dry_run
            else f"; {report.imported.inserted} inserted, {report.imported.updated} updated, "
            f"{report.imported.unchanged} unchanged, {report.imported.protected} protected"
        )
    ]
    for slug, per100 in report.medians.items():
        lines.append(
            f"  {slug}: {report.counts[slug]} products, kcal {per100['kcal']}, "
            f"P {per100['protein']}, F {per100['fat']}, C {per100['carbs']}"
        )
    lines += [
        f"  skipped {slug} ({report.counts.get(slug, 0)} found): {why}"
        for slug, why in report.skipped
    ]
    if report.imported.orphans:
        lines.append(
            f"  {len(report.imported.orphans)} in the database but not produced "
            f"({report.imported.pruned} hidden by --prune): " + ", ".join(report.imported.orphans)
        )
    return "\n".join(lines)
