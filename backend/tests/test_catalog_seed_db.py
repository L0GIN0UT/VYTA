"""Catalog seeding against a real Postgres: idempotency, visibility, search, moderation, CLI."""

import asyncio
import uuid
from datetime import UTC, datetime
from pathlib import Path

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import select, text, update
from sqlalchemy.exc import IntegrityError

from app.cli import main
from app.models import Food, FoodSource, FoodStatus, FoodUnit
from app.services.catalog_seed.generic_import import ImportReport
from app.services.catalog_seed.mapping import load_mapping
from app.services.catalog_seed.off_dump import import_off_products, iter_off_products
from app.services.catalog_seed.runner import run_generic
from tests.catalog_support import insert_food, with_check
from tests.helpers import fetch_all, fetch_scalar
from tests.sync_support import food, food_op, pull_all, push

FIXTURES = Path(__file__).parent / "fixtures" / "catalog_seed"
USDA = FIXTURES / "usda"
MAPPING = FIXTURES / "mapping.csv"
OFF_SAMPLE = FIXTURES / "off_sample.csv"
NOW = datetime(2026, 11, 30, 12, 0, tzinfo=UTC)
H = dict[str, str]
YOGURT_GTIN14 = "04601234567893"


async def seed_generic(app: FastAPI) -> ImportReport:
    return await run_generic(app.state.sessionmaker, [USDA], MAPPING)


async def references(app: FastAPI) -> dict[str, Food]:
    async with app.state.sessionmaker() as session:
        rows = await session.scalars(select(Food).where(Food.source == FoodSource.REFERENCE))
        return {f.name: f for f in rows}


async def unit_named(app: FastAPI, food_id: uuid.UUID, name: str) -> FoodUnit:
    async with app.state.sessionmaker() as session:
        result = await session.execute(
            select(FoodUnit).where(FoodUnit.food_id == food_id, FoodUnit.name == name)
        )
        unit: FoodUnit = result.scalar_one()
        return unit


async def search_names(capi: httpx.AsyncClient, headers: H, q: str) -> list[str]:
    resp = await capi.get("/v1/foods/search", params={"q": q}, headers=headers)
    assert resp.status_code == 200, resp.text
    return [f["name"] for f in resp.json()["foods"]]


async def test_generic_import_stores_approved_unowned_reference_foods(
    catalog_app: FastAPI,
) -> None:
    report = await seed_generic(catalog_app)
    assert (report.inserted, report.updated, report.unchanged) == (5, 0, 0)
    assert report.missing == ["usda:999999"]
    assert report.rejected == [("usda:168872", "energy_mismatch")]
    foods = await references(catalog_app)
    assert set(foods) == {
        "Гречка отварная",
        "Куриная грудка запечённая",
        "Творог зернистый 4 % (cottage)",
        "Хлеб ржаной",
        "Яйцо куриное варёное вкрутую",
    }
    grechka = foods["Гречка отварная"]
    assert grechka.status is FoodStatus.APPROVED
    assert grechka.created_by is None and grechka.server_seq is None
    assert grechka.external_id == "usda:170686"
    assert grechka.share_requested is False and grechka.locked_at is None
    assert grechka.synonyms == "гречневая крупа варёная; греча; каша гречневая"
    # per 100 g, carbs without fibre
    assert (grechka.kcal, grechka.protein, grechka.fat) == (92.0, 3.38, 0.62)
    assert grechka.carbs == pytest.approx(19.94 - 2.7, abs=0.01)
    assert grechka.fiber == 2.7


async def test_units_come_from_the_mapping(catalog_app: FastAPI) -> None:
    await seed_generic(catalog_app)
    foods = await references(catalog_app)
    async with catalog_app.state.sessionmaker() as session:
        units = list(
            await session.scalars(
                select(FoodUnit).where(FoodUnit.food_id == foods["Гречка отварная"].id)
            )
        )
    assert {(u.name, u.grams) for u in units} == {("стакан", 168.0), ("ст. л.", 10.0)}
    assert all(u.owner_id is None and u.server_seq is None for u in units)


async def test_import_is_idempotent(catalog_app: FastAPI) -> None:
    await seed_generic(catalog_app)
    before = await references(catalog_app)
    unit_ids = {r[0] for r in await fetch_all(catalog_app, "SELECT id FROM food_units ORDER BY id")}
    report = await seed_generic(catalog_app)
    assert (report.inserted, report.updated, report.unchanged) == (0, 0, 5)
    after = await references(catalog_app)
    assert {n: (f.id, f.updated_at) for n, f in after.items()} == {
        n: (f.id, f.updated_at) for n, f in before.items()
    }
    assert unit_ids == {
        r[0] for r in await fetch_all(catalog_app, "SELECT id FROM food_units ORDER BY id")
    }
    assert await fetch_scalar(catalog_app, "SELECT count(*) FROM foods") == 5


async def test_reimport_updates_changed_values_and_keeps_unit_ids(catalog_app: FastAPI) -> None:
    await seed_generic(catalog_app)
    before = (await references(catalog_app))["Гречка отварная"]
    async with catalog_app.state.sessionmaker() as session, session.begin():
        await session.execute(
            update(Food).where(Food.id == before.id).values(kcal=50.0, name="Греча старая")
        )
        await session.execute(
            update(FoodUnit)
            .where(FoodUnit.food_id == before.id, FoodUnit.name == "стакан")
            .values(grams=1.0)
        )
    glass = await unit_named(catalog_app, before.id, "стакан")
    report = await seed_generic(catalog_app)
    assert (report.updated, report.unchanged) == (1, 4)
    fixed = (await references(catalog_app))["Гречка отварная"]
    assert fixed.id == before.id and fixed.kcal == 92.0 and fixed.updated_at > before.updated_at
    restored = await unit_named(catalog_app, before.id, "стакан")
    assert (restored.id, restored.grams) == (glass.id, 168.0)


@pytest.mark.parametrize("protection", ["hidden", "locked"])
async def test_moderator_decisions_survive_a_reimport(
    catalog_app: FastAPI, protection: str
) -> None:
    await seed_generic(catalog_app)
    target = (await references(catalog_app))["Хлеб ржаной"]
    values: dict[str, object] = (
        {"status": FoodStatus.HIDDEN} if protection == "hidden" else {"locked_at": 1, "kcal": 1.0}
    )
    async with catalog_app.state.sessionmaker() as session, session.begin():
        await session.execute(update(Food).where(Food.id == target.id).values(**values))
    report = await seed_generic(catalog_app)
    assert report.protected == 1
    kept = (await references(catalog_app))["Хлеб ржаной"]
    assert kept.status is (FoodStatus.HIDDEN if protection == "hidden" else FoodStatus.APPROVED)
    assert kept.kcal == (1.0 if protection == "locked" else target.kcal)


async def test_database_enforces_the_shape_of_reference_rows(catalog_app: FastAPI) -> None:
    await seed_generic(catalog_app)

    async def attempt(sql: str) -> None:
        async with catalog_app.state.engine.begin() as conn:
            await conn.execute(text(sql))

    base = (
        "INSERT INTO foods (id, name, kcal, protein, fat, carbs, source, status, created_at, "
        "updated_at{extra_cols}) VALUES ('{id}', 'X', 1, 0, 0, 0, '{source}', 'approved', 1, 1"
        "{extra_vals})"
    )
    # a reference row must name its dataset id ...
    with pytest.raises(IntegrityError):
        await attempt(
            base.format(id=uuid.uuid4(), source="reference", extra_cols="", extra_vals="")
        )
    # ... and the id is exclusive to reference rows
    with pytest.raises(IntegrityError):
        await attempt(
            base.format(
                id=uuid.uuid4(), source="admin", extra_cols=", external_id", extra_vals=", 'usda:1'"
            )
        )
    # ... and unique per dataset id
    with pytest.raises(IntegrityError):
        await attempt(
            base.format(
                id=uuid.uuid4(),
                source="reference",
                extra_cols=", external_id",
                extra_vals=", 'usda:170686'",
            )
        )


async def test_reference_foods_are_visible_to_everyone_and_never_editable(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, bob_c: H
) -> None:
    await seed_generic(catalog_app)
    grechka = (await references(catalog_app))["Гречка отварная"]
    for headers in (alice_c, bob_c):
        resp = await capi.get("/v1/foods", params={"ids": str(grechka.id)}, headers=headers)
        [dto] = resp.json()["foods"]
        assert (dto["source"], dto["status"], dto["owned"]) == ("reference", "approved", False)
        assert dto["attribution"] is None and dto["gtin"] is None
        assert {(u["name"], u["grams"]) for u in dto["units"]} == {
            ("стакан", 168.0),
            ("ст. л.", 10.0),
        }
    # a client pushing an edit under the id of a reference food is told it does not exist
    resp = await push(capi, alice_c, [food_op(food(id_=str(grechka.id), name="Моя гречка"))])
    [result] = resp.json()["results"]
    assert (result["status"], result["code"]) == ("rejected", "not_found")
    assert (await references(catalog_app))["Гречка отварная"].name == "Гречка отварная"
    # reference foods are catalog rows: they are not part of any user's sync stream
    assert all(c["entity"] != "food" for c in await pull_all(capi, alice_c))


@pytest.mark.parametrize(
    ("query", "expected"),
    [
        ("гречка", "Гречка отварная"),
        ("ГРЕЧКА", "Гречка отварная"),
        ("каша гречневая", "Гречка отварная"),  # synonym
        ("варёная гречневая крупа", "Гречка отварная"),  # synonym, ё
        ("вареная гречневая крупа", "Гречка отварная"),  # synonym, е for ё
        ("куриная грудка", "Куриная грудка запечённая"),
        ("куриная грудка запеченная", "Куриная грудка запечённая"),  # е for ё
        ("грудка куриная печеная", "Куриная грудка запечённая"),
        ("творог", "Творог зернистый 4 % (cottage)"),
        ("зернёный творог", "Творог зернистый 4 % (cottage)"),
        ("бородинский", "Хлеб ржаной"),
        ("гречка отварнная", "Гречка отварная"),  # typo
        ("яйца", "Яйцо куриное варёное вкрутую"),
    ],
)
async def test_search_finds_reference_foods(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, query: str, expected: str
) -> None:
    await seed_generic(catalog_app)
    assert expected in await search_names(capi, alice_c, query)


async def test_reference_foods_rank_above_store_products_for_a_generic_query(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H
) -> None:
    await seed_generic(catalog_app)
    await insert_food(
        catalog_app, name="Гречка Мистраль ядрица", brand="Мистраль", source=FoodSource.OFF
    )
    await insert_food(catalog_app, name="Гречка с грибами", brand="Бренд", source=FoodSource.OFF)
    names = await search_names(capi, alice_c, "гречка")
    assert names[0] == "Гречка отварная"
    assert len(names) == 3


async def test_off_import_stores_only_qualifying_russian_products(catalog_app: FastAPI) -> None:
    report = await import_off_products(
        catalog_app.state.sessionmaker, iter_off_products(OFF_SAMPLE), NOW
    )
    assert (report.scanned, report.russian, report.qualifying) == (9, 8, 4)
    assert (report.inserted, report.updated, report.unchanged) == (3, 0, 0)
    rows = await fetch_all(
        catalog_app,
        "SELECT name, brand, gtin14, source::text, status::text, created_by, "
        "fetched_at, off_last_modified FROM foods ORDER BY name",
    )
    assert [r.name for r in rows] == [
        "Гречка ядрица",
        "Йогурт клубничный 2,5% (дубль)",
        "Печенье овсяное",
    ]
    assert all(r.source == "off" and r.status == "approved" and r.created_by is None for r in rows)
    assert all(r.fetched_at == NOW for r in rows)
    yogurt = next(r for r in rows if r.name.startswith("Йогурт"))
    assert (yogurt.brand, yogurt.gtin14, yogurt.off_last_modified) == (
        "Простоквашино",
        YOGURT_GTIN14,
        1700000005,
    )
    # servings / packages become household units, like for live lookups
    units = await fetch_all(
        catalog_app,
        "SELECT f.name, u.name AS unit, u.grams FROM food_units u "
        "JOIN foods f ON f.id = u.food_id ORDER BY 1, 2",
    )
    assert [(u.name, u.unit, u.grams) for u in units] == [("Гречка ядрица", "упаковка", 800.0)]


async def test_off_import_is_idempotent_and_respects_moderators(catalog_app: FastAPI) -> None:
    sessionmaker = catalog_app.state.sessionmaker
    await import_off_products(sessionmaker, iter_off_products(OFF_SAMPLE), NOW)
    ids = await fetch_all(catalog_app, "SELECT id, updated_at FROM foods ORDER BY id")
    async with sessionmaker() as session, session.begin():
        await session.execute(
            update(Food).where(Food.name == "Печенье овсяное").values(status=FoodStatus.HIDDEN)
        )
    report = await import_off_products(sessionmaker, iter_off_products(OFF_SAMPLE), NOW)
    assert (report.inserted, report.updated, report.unchanged, report.protected) == (0, 0, 2, 1)
    assert await fetch_all(catalog_app, "SELECT id, updated_at FROM foods ORDER BY id") == ids


async def test_imported_off_products_are_found_by_name_brand_and_barcode(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H
) -> None:
    await import_off_products(catalog_app.state.sessionmaker, iter_off_products(OFF_SAMPLE), NOW)
    assert await search_names(capi, alice_c, "простоквашино") == ["Йогурт клубничный 2,5% (дубль)"]
    assert "Гречка ядрица" in await search_names(capi, alice_c, "мистраль")
    resp = await capi.get("/v1/foods/by-gtin/4601234567909", headers=alice_c)
    body = resp.json()
    assert (resp.status_code, body["result"], body["food"]["name"]) == (
        200,
        "found",
        "Гречка ядрица",
    )
    assert body["food"]["attribution"]["license"] == "ODbL-1.0"


MANY = 25  # more than the ~5 executions after which Postgres may switch to a generic plan


async def test_generic_import_of_many_rows_in_one_run(catalog_app: FastAPI, tmp_path: Path) -> None:
    """Regression: the insert's ON CONFLICT must keep matching the partial index on re-use."""
    lines = (USDA / "food_nutrient.csv").read_text(encoding="utf-8").splitlines()
    header, rows = lines[0], [ln.split(",") for ln in lines[1:] if '"170686"' in ln]
    dataset = tmp_path / "usda"
    dataset.mkdir()
    out = [header]
    mapping = ["source,source_id,name_ru,synonyms,units"]
    for n in range(MANY):
        fdc = str(900000 + n)
        out += [",".join([f'"{n}{r[0]}"', f'"{fdc}"', *r[2:]]) for r in rows]
        mapping.append(f"usda,{fdc},Крупа номер {n},,")
    (dataset / "food_nutrient.csv").write_text("\n".join(out) + "\n", encoding="utf-8")
    (tmp_path / "m.csv").write_text("\n".join(mapping) + "\n", encoding="utf-8")
    report = await run_generic(catalog_app.state.sessionmaker, [dataset], tmp_path / "m.csv")
    assert (report.inserted, report.skipped) == (MANY, 0)


async def test_off_import_of_many_products_in_one_run(catalog_app: FastAPI, tmp_path: Path) -> None:
    header = OFF_SAMPLE.read_text(encoding="utf-8").splitlines()[0]
    columns = header.split("\t")

    def row(code: str, name: str) -> str:
        values = {
            "code": code,
            "product_name": name,
            "countries_tags": "en:russia",
            "energy-kcal_100g": "95",
            "fat_100g": "2.5",
            "carbohydrates_100g": "14.5",
            "proteins_100g": "3.1",
        }
        return "\t".join(values.get(c, "") for c in columns)

    lines = [header] + [row(with_check(f"46012345{n:04d}"), f"Продукт {n}") for n in range(MANY)]
    path = tmp_path / "many.csv"
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    report = await import_off_products(catalog_app.state.sessionmaker, iter_off_products(path), NOW)
    assert (report.qualifying, report.inserted) == (MANY, MANY)


async def test_cli_imports_both_datasets(
    catalog_app: FastAPI, capsys: pytest.CaptureFixture[str]
) -> None:
    code = await asyncio.to_thread(
        main, ["import-generic", "--file", str(USDA), "--mapping", str(MAPPING)]
    )
    assert code == 0
    assert "5 inserted" in capsys.readouterr().out
    code = await asyncio.to_thread(main, ["import-off", "--file", str(OFF_SAMPLE), "--dry-run"])
    assert code == 0
    assert "4 qualify" in capsys.readouterr().out
    assert await fetch_scalar(catalog_app, "SELECT count(*) FROM foods WHERE source = 'off'") == 0
    code = await asyncio.to_thread(main, ["import-off", "--file", str(OFF_SAMPLE)])
    assert code == 0
    assert "3 inserted" in capsys.readouterr().out


async def test_cli_reports_a_bad_file_without_a_traceback(
    catalog_app: FastAPI, capsys: pytest.CaptureFixture[str], tmp_path: Path
) -> None:
    bad = tmp_path / "bad.csv"
    bad.write_text("nope\n", encoding="utf-8")
    code = await asyncio.to_thread(
        main, ["import-generic", "--file", str(USDA), "--mapping", str(bad)]
    )
    assert code == 1
    assert "Error" in capsys.readouterr().err
    missing = tmp_path / "missing.csv.gz"
    assert await asyncio.to_thread(main, ["import-off", "--file", str(missing)]) == 1


def test_shipped_mapping_matches_its_own_row_count() -> None:
    assert len(load_mapping()) == len({r.external_id for r in load_mapping()})
