"""Catalog schema: generated columns, constraints that keep bad imported data out, migration."""

import asyncio

import pytest
from alembic import command
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import create_async_engine
from sqlalchemy.pool import NullPool

from tests.conftest import _alembic_config, alembic_downgrade, alembic_upgrade
from tests.helpers import fetch_all, fetch_scalar

INSERT = (
    "INSERT INTO foods (id, gtin, name, brand, kcal, protein, fat, carbs, source, status, "
    "created_by, created_at, updated_at, server_seq, last_op_id) VALUES "
    "(gen_random_uuid(), {gtin}, {name}, {brand}, {kcal}, 1, 1, 1, '{source}', '{status}', "
    "{created_by}, 1, 1, {seq}, {op})"
)


def food_sql(
    *,
    gtin: str | None = "'4006381333931'",
    name: str = "'Йогурт'",
    brand: str = "NULL",
    kcal: float = 100,
    source: str = "off",
    status: str = "approved",
    created_by: str = "NULL",
    seq: str = "NULL",
) -> str:
    return INSERT.format(
        gtin=gtin or "NULL",
        name=name,
        brand=brand,
        kcal=kcal,
        source=source,
        status=status,
        created_by=created_by,
        seq=seq,
        op="gen_random_uuid()" if seq != "NULL" else "NULL",
    )


async def run(app: FastAPI, sql: str) -> None:
    async with app.state.engine.begin() as conn:
        await conn.execute(text(sql))


async def rejected(app: FastAPI, sql: str) -> None:
    with pytest.raises(IntegrityError):
        await run(app, sql)


async def test_generated_columns(api_app: FastAPI) -> None:
    await run(api_app, food_sql(gtin="'036000291452'", name="'ЁЖИК'", brand="'Бренд'"))
    await run(api_app, food_sql(gtin="'not-a-code'", source="admin"))
    await run(api_app, food_sql(gtin=None, source="admin"))
    rows = {
        r[0]: r
        for r in await fetch_all(
            api_app, "SELECT gtin, gtin14, search_text, search_vector::text FROM foods"
        )
    }
    assert rows["036000291452"][1] == "00036000291452"
    assert rows["036000291452"][2] == "ежик бренд"
    assert "еж" in rows["036000291452"][3]
    assert rows["not-a-code"][1] is None
    assert rows[None][1] is None


async def test_implausible_off_row_cannot_be_approved(api_app: FastAPI) -> None:
    await rejected(api_app, food_sql(kcal=950, status="approved"))
    await run(api_app, food_sql(kcal=950, status="pending"))  # quarantine keeps noisy data
    await run(api_app, food_sql(gtin="'4607001234565'", kcal=120, status="approved"))
    # Other sources stay fully constrained.
    await rejected(api_app, food_sql(kcal=950, source="admin", status="pending", gtin=None))


async def test_one_off_row_per_gtin14_across_forms(api_app: FastAPI) -> None:
    await run(api_app, food_sql(gtin="'4006381333931'"))
    await rejected(api_app, food_sql(gtin="'4006381333931'"))
    await rejected(api_app, food_sql(gtin="'04006381333931'"))  # same GTIN-14
    # Non-off foods may share a GTIN (user duplicates are a moderation matter, not a constraint).
    await run(api_app, food_sql(gtin="'4006381333931'", source="admin"))
    await run(api_app, food_sql(gtin="'4006381333931'", source="admin"))


async def test_off_rows_have_no_owner_or_sync_sequence(
    api_app: FastAPI, alice_h: dict[str, str]
) -> None:
    owner = await fetch_scalar(api_app, "SELECT id FROM users LIMIT 1")
    await rejected(api_app, food_sql(created_by=f"'{owner}'"))
    await rejected(api_app, food_sql(seq="1"))


async def test_barcode_lookups_constraints(api_app: FastAPI) -> None:
    columns = {
        r[0]
        for r in await fetch_all(
            api_app,
            "SELECT column_name FROM information_schema.columns "
            "WHERE table_name = 'barcode_lookups'",
        )
    }
    assert columns == {
        "gtin14",
        "outcome",
        "food_id",
        "payload",
        "fetched_at",
        "next_attempt_at",
        "attempts",
    }
    insert = (
        "INSERT INTO barcode_lookups (gtin14, outcome, fetched_at, next_attempt_at) "
        "VALUES ('{code}', 'not_found', now(), now())"
    )
    await run(api_app, insert.format(code="04006381333931"))
    await rejected(api_app, insert.format(code="4006381333931"))  # 13 digits
    await rejected(api_app, insert.format(code="0400638133393x"))
    await rejected(api_app, insert.format(code="04006381333931"))  # primary key


async def test_every_catalog_foreign_key_is_indexed(api_app: FastAPI) -> None:
    fks = await fetch_all(
        api_app,
        "SELECT c.conrelid::regclass::text, a.attname FROM pg_constraint c "
        "JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1] "
        "WHERE c.contype = 'f' AND c.conrelid::regclass::text IN "
        "('foods', 'food_units', 'barcode_lookups')",
    )
    assert {(r[0], r[1]) for r in fks} == {
        ("foods", "created_by"),
        ("food_units", "food_id"),
        ("food_units", "owner_id"),
        ("barcode_lookups", "food_id"),
    }
    for table, column in {(r[0], r[1]) for r in fks}:
        if (table, column) == ("food_units", "owner_id"):
            continue  # covered by uq_food_units_owner_id_server_seq (leading column)
        leading = await fetch_all(
            api_app,
            "SELECT 1 FROM pg_index i JOIN pg_attribute a ON a.attrelid = i.indrelid "  # noqa: S608
            f"AND a.attnum = i.indkey[0] WHERE i.indrelid = '{table}'::regclass "
            f"AND a.attname = '{column}'",
        )
        assert leading, f"{table}.{column} has no index with it as the leading column"


async def test_lookup_outcomes_have_no_reserved_error_value(api_app: FastAPI) -> None:
    values = await fetch_all(
        api_app,
        "SELECT enumlabel FROM pg_enum e JOIN pg_type t ON t.oid = e.enumtypid "
        "WHERE t.typname = 'lookup_outcome' ORDER BY enumsortorder",
    )
    assert [v[0] for v in values] == ["found", "not_found", "needs_review"]


async def test_deleting_a_food_nulls_the_lookup_reference(api_app: FastAPI) -> None:
    await run(api_app, food_sql())
    food_id = await fetch_scalar(api_app, "SELECT id FROM foods")
    await run(
        api_app,
        "INSERT INTO barcode_lookups (gtin14, outcome, food_id, fetched_at, next_attempt_at) "  # noqa: S608
        f"VALUES ('04006381333931', 'found', '{food_id}', now(), now())",
    )
    await run(api_app, "DELETE FROM foods")
    assert await fetch_scalar(api_app, "SELECT food_id FROM barcode_lookups") is None


@pytest.mark.filterwarnings("ignore:Computed default on:UserWarning")  # alembic check
async def test_migration_0004_roundtrip(clean_db: str) -> None:
    engine = create_async_engine(clean_db, poolclass=NullPool)
    try:
        await alembic_upgrade()
        await asyncio.to_thread(command.check, _alembic_config())
        async with engine.begin() as conn:
            await conn.execute(text(food_sql()))
        await alembic_downgrade("0003")
        async with engine.connect() as conn:
            gone = (
                await conn.execute(
                    text(
                        "SELECT count(*) FROM information_schema.columns "
                        "WHERE table_name = 'foods' AND column_name IN "
                        "('gtin14', 'search_text', 'search_vector', 'quality_flags', 'locked_at')"
                    )
                )
            ).scalar_one()
            assert gone == 0
            assert (
                await conn.execute(text("SELECT to_regclass('public.barcode_lookups') IS NULL"))
            ).scalar_one()
            enum_left = (
                await conn.execute(
                    text("SELECT count(*) FROM pg_type WHERE typname = 'lookup_outcome'")
                )
            ).scalar_one()
            assert enum_left == 0
            # Foods survive the downgrade.
            assert (await conn.execute(text("SELECT count(*) FROM foods"))).scalar_one() == 1
        await alembic_upgrade()
        await asyncio.to_thread(command.check, _alembic_config())
    finally:
        await engine.dispose()
