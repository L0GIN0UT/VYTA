"""Migration 0009 (ADR-0013): policy A for existing foods, sequence bump, round trip."""

import asyncio

import pytest
from alembic import command
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncEngine, create_async_engine
from sqlalchemy.pool import NullPool

from tests.conftest import _alembic_config, alembic_downgrade, alembic_upgrade

BEFORE = "0008"
USER_A = "00000000-0000-7000-8000-00000000000a"
USER_B = "00000000-0000-7000-8000-00000000000b"
USER_C = "00000000-0000-7000-8000-00000000000c"  # no sync counter row
LAST_SEQ_A = 7
LAST_SEQ_B = 2

# (id suffix, owner, status, server_seq) of the user foods that exist before the migration.
USER_FOODS = [
    ("01", USER_A, "pending", 1),
    ("02", USER_A, "approved", 2),
    ("03", USER_A, "pending", 5),
    ("04", USER_A, "rejected", 6),
    ("05", USER_A, "hidden", 7),
    ("06", USER_B, "pending", 2),
    ("07", USER_C, "pending", 1),
]


def _food_id(suffix: str) -> str:
    return f"10000000-0000-7000-8000-0000000000{suffix}"


async def _seed(engine: AsyncEngine) -> None:
    async with engine.begin() as conn:
        for user_id, email, last_seq in (
            (USER_A, "a@example.com", LAST_SEQ_A),
            (USER_B, "b@example.com", LAST_SEQ_B),
        ):
            await conn.execute(
                text("INSERT INTO users (id, email, password_hash) VALUES (:i, :e, 'x')"),
                {"i": user_id, "e": email},
            )
            await conn.execute(
                text("INSERT INTO user_sync_state (user_id, last_seq) VALUES (:i, :s)"),
                {"i": user_id, "s": last_seq},
            )
        await conn.execute(
            text("INSERT INTO users (id, email, password_hash) VALUES (:i, 'c@example.com', 'x')"),
            {"i": USER_C},
        )
        insert = (
            "INSERT INTO foods (id, name, kcal, protein, fat, carbs, source, status, created_by, "
            "created_at, updated_at, server_seq, last_op_id) VALUES (:id, 'f', 1, 0, 0, 0, "
            "'{source}', '{status}', {owner}, 1, 1, {seq}, {op})"
        )
        for suffix, owner, status, seq in USER_FOODS:
            sql = insert.format(
                source="user",
                status=status,
                owner=f"'{owner}'",
                seq=seq,
                op="gen_random_uuid()",
            )
            await conn.execute(text(sql), {"id": _food_id(suffix)})
        catalog = insert.format(
            source="admin", status="approved", owner="NULL", seq="NULL", op="NULL"
        )
        await conn.execute(text(catalog), {"id": _food_id("99")})


async def _foods(engine: AsyncEngine) -> dict[str, tuple[str, bool, int | None]]:
    async with engine.connect() as conn:
        rows = await conn.execute(
            text("SELECT right(id::text, 2), status::text, share_requested, server_seq FROM foods")
        )
        return {r[0]: (r[1], r[2], r[3]) for r in rows}


async def _last_seqs(engine: AsyncEngine) -> dict[str, int]:
    async with engine.connect() as conn:
        rows = await conn.execute(
            text("SELECT right(user_id::text, 1), last_seq FROM user_sync_state")
        )
        return {r[0]: r[1] for r in rows}


@pytest.mark.filterwarnings("ignore:Computed default on:UserWarning")  # alembic check
async def test_policy_a_sequence_bump_and_round_trip(clean_db: str) -> None:
    engine = create_async_engine(clean_db, poolclass=NullPool)
    try:
        await alembic_upgrade(BEFORE)
        await _seed(engine)
        await alembic_upgrade()
        await asyncio.to_thread(command.check, _alembic_config())

        foods = await _foods(engine)
        # Unreviewed pending foods become private; the rest keep their status and count as shared.
        assert foods["01"][:2] == ("private", False)
        assert foods["03"][:2] == ("private", False)
        assert foods["06"][:2] == ("private", False)
        # A pending food of an author without a counter row: still never reviewed, so private.
        assert foods["07"] == ("private", False, 1)
        assert foods["02"][:2] == ("approved", True)
        assert foods["04"][:2] == ("rejected", True)
        assert foods["05"][:2] == ("hidden", True)
        assert foods["99"][:2] == ("approved", False)  # catalog rows are not "shared by a user"
        # Changed rows get the next numbers of their author, in the author's old order.
        assert (foods["01"][2], foods["03"][2]) == (LAST_SEQ_A + 1, LAST_SEQ_A + 2)
        assert foods["06"][2] == LAST_SEQ_B + 1
        assert (foods["02"][2], foods["04"][2], foods["05"][2]) == (2, 6, 7)  # untouched
        assert await _last_seqs(engine) == {
            "a": LAST_SEQ_A + 2,
            "b": LAST_SEQ_B + 1,
        }  # c has no counter

        # The CHECKs are in force and the queue index excludes private rows.
        async with engine.connect() as conn:
            names = {
                r[0]
                for r in await conn.execute(
                    text("SELECT conname FROM pg_constraint WHERE conrelid = 'foods'::regclass")
                )
            }
            index = (
                await conn.execute(
                    text(
                        "SELECT indexdef FROM pg_indexes "
                        "WHERE indexname = 'ix_foods_moderation_queue'"
                    )
                )
            ).scalar_one()
        assert {
            "ck_foods_private_is_user",
            "ck_foods_share_requested_is_user",
            "ck_foods_user_unshared_is_private",
            "ck_foods_user_shared_not_private",
        } <= names
        assert "'private'" in index

        # Downgrade is refused while private foods exist (it would expose them to moderators).
        with pytest.raises(RuntimeError):
            await alembic_downgrade(BEFORE)
        async with engine.begin() as conn:
            await conn.execute(text("DELETE FROM foods WHERE status = 'private'"))
        await alembic_downgrade(BEFORE)
        enum_values = await _enum_values(engine)
        assert enum_values == ["pending", "approved", "rejected", "hidden"]
        async with engine.connect() as conn:
            column = await conn.execute(
                text(
                    "SELECT count(*) FROM information_schema.columns "
                    "WHERE table_name = 'foods' AND column_name = 'share_requested'"
                )
            )
            assert column.scalar_one() == 0

        await alembic_upgrade()
        assert (await _foods(engine))["02"][:2] == ("approved", True)
        assert await _enum_values(engine) == [
            "pending",
            "approved",
            "rejected",
            "hidden",
            "private",
        ]
    finally:
        await engine.dispose()


async def _enum_values(engine: AsyncEngine) -> list[str]:
    async with engine.connect() as conn:
        rows = await conn.execute(
            text(
                "SELECT enumlabel FROM pg_enum WHERE enumtypid = 'food_status'::regtype "
                "ORDER BY enumsortorder"
            )
        )
        return [r[0] for r in rows]
