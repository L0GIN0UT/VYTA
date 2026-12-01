"""Migration 0010 (ADR-0014): synonyms in search, reference rows, downgrade guard."""

import asyncio

import pytest
from alembic import command
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncEngine, create_async_engine
from sqlalchemy.pool import NullPool

from tests.conftest import _alembic_config, alembic_downgrade, alembic_upgrade

BEFORE = "0009"
OLD_ID = "10000000-0000-7000-8000-000000000001"
REF_ID = "10000000-0000-7000-8000-000000000002"
INSERT = (
    "INSERT INTO foods (id, name, brand, kcal, protein, fat, carbs, source, status, "
    "created_at, updated_at{cols}) VALUES (:id, :name, :brand, 1, 0, 0, 0, '{source}', "
    "'approved', 1, 1{vals})"
)


async def _search_text(engine: AsyncEngine, food_id: str) -> str:
    async with engine.connect() as conn:
        value = await conn.scalar(
            text("SELECT search_text FROM foods WHERE id = :id"), {"id": food_id}
        )
    assert isinstance(value, str)
    return value


@pytest.mark.filterwarnings("ignore:Computed default on:UserWarning")  # alembic check
async def test_search_columns_are_rebuilt_with_synonyms_and_round_trip(clean_db: str) -> None:
    engine = create_async_engine(clean_db, poolclass=NullPool)
    try:
        await alembic_upgrade(BEFORE)
        async with engine.begin() as conn:
            await conn.execute(
                text(INSERT.format(cols="", vals="", source="off")),
                {"id": OLD_ID, "name": "Йогурт", "brand": "Бренд"},
            )
        await alembic_upgrade()
        await asyncio.to_thread(command.check, _alembic_config())
        assert (
            await _search_text(engine, OLD_ID) == "йогурт бренд"
        )  # existing rows are rebuilt unchanged

        async with engine.begin() as conn:
            await conn.execute(
                text(
                    INSERT.format(
                        cols=", synonyms, external_id",
                        vals=", 'Варёная греча', 'usda:1'",
                        source="reference",
                    )
                ),
                {"id": REF_ID, "name": "Гречка", "brand": None},
            )
        assert await _search_text(engine, REF_ID) == "гречка  вареная греча"
        async with engine.connect() as conn:
            hit = await conn.scalar(
                text(
                    "SELECT count(*) FROM foods WHERE search_vector @@ "
                    "plainto_tsquery('russian', 'вареная греча')"
                )
            )
        assert hit == 1

        # Reference rows would lose their identity: the downgrade refuses to run.
        with pytest.raises(RuntimeError, match="reference foods exist"):
            await alembic_downgrade(BEFORE)
        async with engine.begin() as conn:
            await conn.execute(text("DELETE FROM foods WHERE source = 'reference'"))
        await alembic_downgrade(BEFORE)
        assert await _search_text(engine, OLD_ID) == "йогурт бренд"
        await alembic_upgrade()
    finally:
        await engine.dispose()
