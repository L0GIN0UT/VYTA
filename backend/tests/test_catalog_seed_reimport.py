"""Re-imports against a real Postgres: newer-wins for OFF, promotion, orphans, staples."""

import asyncio

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import select, update

from app.cli import main
from app.models import Food, FoodSource, FoodStatus
from app.services.catalog_seed.off_dump import import_off_products, iter_off_products
from app.services.catalog_seed.off_medians import MIN_PRODUCTS, import_staples
from app.services.catalog_seed.runner import run_generic
from app.services.catalog_seed.staples import STAPLES
from tests.catalog_support import insert_food
from tests.test_catalog_seed_db import MAPPING, NOW, OFF_SAMPLE, USDA, references
from tests.test_catalog_seed_staples import staple_product

H = dict[str, str]


async def food_named(app: FastAPI, name: str) -> Food:
    async with app.state.sessionmaker() as session:
        found: Food = (await session.execute(select(Food).where(Food.name == name))).scalar_one()
        return found


async def test_off_import_never_overwrites_a_row_as_new_as_the_dump(catalog_app: FastAPI) -> None:
    sessionmaker = catalog_app.state.sessionmaker
    await import_off_products(sessionmaker, iter_off_products(OFF_SAMPLE), NOW)
    cookies = await food_named(catalog_app, "Печенье овсяное")
    assert cookies.off_last_modified is None  # the sample row has no timestamp: always refreshed
    yogurt = await food_named(catalog_app, "Йогурт клубничный 2,5% (дубль)")
    assert yogurt.off_last_modified == 1700000005
    async with sessionmaker() as session, session.begin():
        await session.execute(update(Food).where(Food.id == yogurt.id).values(kcal=1.0))
    report = await import_off_products(sessionmaker, iter_off_products(OFF_SAMPLE), NOW)
    assert (await food_named(catalog_app, yogurt.name)).kcal == 1.0  # as new as the dump: kept
    assert report.unchanged >= 1
    older = update(Food).where(Food.id == yogurt.id).values(off_last_modified=1700000000)
    async with sessionmaker() as session, session.begin():
        await session.execute(older)
    await import_off_products(sessionmaker, iter_off_products(OFF_SAMPLE), NOW)
    refreshed = await food_named(catalog_app, yogurt.name)
    assert refreshed.kcal == pytest.approx(95.0, abs=0.5)  # older row: updated from the dump
    assert refreshed.fetched_at == yogurt.fetched_at  # the dump does not claim a fresh fetch


async def test_a_quarantined_row_whose_data_now_passes_is_promoted(catalog_app: FastAPI) -> None:
    sessionmaker = catalog_app.state.sessionmaker
    await import_off_products(sessionmaker, iter_off_products(OFF_SAMPLE), NOW)
    buckwheat = await food_named(catalog_app, "Гречка ядрица")
    async with sessionmaker() as session, session.begin():
        await session.execute(
            update(Food)
            .where(Food.id == buckwheat.id)
            .values(status=FoodStatus.PENDING, kcal=999.0, off_last_modified=1999999999)
        )
    report = await import_off_products(sessionmaker, iter_off_products(OFF_SAMPLE), NOW)
    promoted = await food_named(catalog_app, "Гречка ядрица")
    assert (promoted.status, promoted.kcal) == (FoodStatus.APPROVED, 340.0)
    assert report.updated >= 1


async def test_orphans_are_reported_and_pruned_on_request(catalog_app: FastAPI) -> None:
    sessionmaker = catalog_app.state.sessionmaker
    stale = await insert_food(
        catalog_app, name="Старый продукт", source=FoodSource.REFERENCE, status=FoodStatus.APPROVED
    )
    async with sessionmaker() as session, session.begin():
        await session.execute(
            update(Food).where(Food.id == stale).values(external_id="usda:424242")
        )
    first = await run_generic(sessionmaker, [USDA], MAPPING)
    assert first.orphans == ["usda:424242"]
    assert first.pruned == 0
    assert (await references(catalog_app))["Старый продукт"].status is FoodStatus.APPROVED
    second = await run_generic(sessionmaker, [USDA], MAPPING, prune=True)
    assert (second.orphans, second.pruned) == (["usda:424242"], 1)
    assert (await references(catalog_app))["Старый продукт"].status is FoodStatus.HIDDEN


async def test_staples_are_medians_with_provenance_and_idempotent(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H
) -> None:
    sessionmaker = catalog_app.state.sessionmaker
    products = [staple_product(n, "Творог 5 %", 120 + n % 3, 16, 5, 3) for n in range(MIN_PRODUCTS)]
    products += [staple_product(300 + n, "Кефир 3,2%", 57, 3, 3.2, 4) for n in range(3)]
    report = await import_staples(sessionmaker, STAPLES, products, NOW)
    assert (report.imported.inserted, len(report.medians)) == (1, 1)
    assert ("kefir-3.2", "only 3 products") in report.skipped
    row = (await references(catalog_app))["Творог 5 %"]
    assert (row.external_id, row.status) == ("offmedian:tvorog-5", FoodStatus.APPROVED)
    assert row.quality_flags == [f"median_of_{MIN_PRODUCTS}_off_products"]
    assert (row.kcal, row.protein, row.fat, row.carbs) == (121.0, 16.0, 5.0, 3.0)
    ids = await capi.get("/v1/foods", params={"ids": str(row.id)}, headers=alice_c)
    [dto] = ids.json()["foods"]
    assert dto["source"] == "reference"
    assert dto["median_count"] == MIN_PRODUCTS
    assert dto["attribution"]["license"] == "ODbL-1.0"  # derived from Open Food Facts data
    again = await import_staples(sessionmaker, STAPLES, products, NOW)
    assert (again.imported.inserted, again.imported.unchanged) == (0, 1)
    resp = await capi.get("/v1/foods/search", params={"q": "творог 5"}, headers=alice_c)
    assert "Творог 5 %" in [f["name"] for f in resp.json()["foods"]]
    # a staple that is no longer produced is reported, and hidden with --prune
    gone = await import_staples(sessionmaker, STAPLES, [], NOW, prune=True)
    assert (gone.imported.orphans, gone.imported.pruned) == (["offmedian:tvorog-5"], 1)
    assert (await references(catalog_app))["Творог 5 %"].status is FoodStatus.HIDDEN


async def test_cli_prints_staple_medians_without_writing(
    catalog_app: FastAPI, capsys: pytest.CaptureFixture[str]
) -> None:
    code = await asyncio.to_thread(main, ["import-staples", "--file", str(OFF_SAMPLE), "--dry-run"])
    assert code == 0
    out = capsys.readouterr().out
    assert "0 medians" in out and "skipped tvorog-5" in out
