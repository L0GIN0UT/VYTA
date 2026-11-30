import asyncio
from datetime import timedelta
from typing import Any

import pytest
from alembic import command
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncEngine, create_async_engine
from sqlalchemy.pool import NullPool

from app.core import security
from app.models import Invite, RefreshToken, User, UserRole
from app.services.auth import create_user
from tests.conftest import MutableClock, _alembic_config, alembic_downgrade, alembic_upgrade
from tests.helpers import count_rows, fetch_all


async def _scalar(engine: AsyncEngine, sql: str, **params: Any) -> Any:
    async with engine.connect() as conn:
        return (await conn.execute(text(sql), params)).scalar_one()


CITEXT_COUNT = "SELECT count(*) FROM pg_extension WHERE extname='citext'"


@pytest.mark.filterwarnings("ignore:Computed default on:UserWarning")  # alembic check
async def test_auth_schema_matches_models_and_roundtrips(clean_db: str) -> None:
    engine = create_async_engine(clean_db, poolclass=NullPool)
    try:
        await alembic_upgrade()
        # Raises if models and migrations drifted apart (incl. server defaults).
        await asyncio.to_thread(command.check, _alembic_config())
        assert await _scalar(engine, CITEXT_COUNT) == 1

        async with engine.connect() as conn:
            fks = {
                (r[0], r[1], r[2])
                for r in await conn.execute(
                    text(
                        "SELECT conrelid::regclass::text, a.attname, c.confdeltype::text "
                        "FROM pg_constraint c JOIN pg_attribute a "
                        "ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey) "
                        "WHERE c.contype = 'f'"
                    )
                )
            }
            checks = {
                r[0]
                for r in await conn.execute(
                    text("SELECT conname FROM pg_constraint WHERE contype = 'c'")
                )
            }
            indexed = {
                (r[0], r[1])
                for r in await conn.execute(
                    text(
                        "SELECT tablename, regexp_replace(indexdef, '.*\\((\\w+)\\).*', '\\1') "
                        "FROM pg_indexes WHERE schemaname='public'"
                    )
                )
            }
            partial_unique = (
                await conn.execute(
                    text(
                        "SELECT indexdef FROM pg_indexes "
                        "WHERE indexname = 'uq_refresh_tokens_replaced_by'"
                    )
                )
            ).scalar_one()
        auth_tables = {"users", "invites", "refresh_tokens"}
        fks = {fk for fk in fks if fk[0] in auth_tables}
        assert fks == {
            ("invites", "created_by", "c"),
            ("invites", "used_by", "c"),
            ("refresh_tokens", "user_id", "c"),
            ("refresh_tokens", "replaced_by", "n"),
        }
        assert {(t, c) for t, c, _ in fks} <= indexed
        assert {
            "ck_invites_used_at_iff_used_by",
            "ck_invites_used_xor_revoked",
            "ck_invites_expires_after_created",
            "ck_invites_code_hash_len",
            "ck_refresh_tokens_replaced_requires_revoked",
            "ck_refresh_tokens_expires_after_created",
            "ck_refresh_tokens_token_hash_len",
        } <= checks
        assert "UNIQUE" in partial_unique
        assert "WHERE (replaced_by IS NOT NULL)" in partial_unique

        await alembic_downgrade("0001")
        assert await _scalar(engine, "SELECT to_regclass('public.users') IS NULL") is True
        assert await _scalar(engine, "SELECT to_regclass('public.diary_entries') IS NULL") is True
        for enum in ("user_role", "user_status", "food_source", "food_status"):
            type_sql = "SELECT count(*) FROM pg_type WHERE typname = :n"
            assert await _scalar(engine, type_sql, n=enum) == 0
        assert await _scalar(engine, CITEXT_COUNT) == 0
        await alembic_upgrade()
    finally:
        await engine.dispose()


async def _user(app: FastAPI, email: str, role: UserRole = UserRole.USER) -> User:
    async with app.state.sessionmaker() as session:
        return await create_user(session, email=email, password="long enough password", role=role)


def _invite(created_by: User, now: Any, **kw: Any) -> Invite:
    return Invite(
        code_hash=security.hash_invite_code(security.generate_invite_code()),
        created_by=created_by.id,
        created_at=now,
        expires_at=now + timedelta(days=1),
        **kw,
    )


def _token(user: User, now: Any, **kw: Any) -> RefreshToken:
    raw = security.generate_refresh_token()
    return RefreshToken(
        user_id=user.id,
        token_hash=security.hash_refresh_token(raw),
        family_id=user.id,
        created_at=now,
        expires_at=now + timedelta(days=1),
        **kw,
    )


async def test_deleting_user_cascades_tokens_and_invites(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    other = await _user(api_app, "other@example.com")
    async with api_app.state.sessionmaker() as session:
        spent = _invite(admin, clock.now, used_by=other.id, used_at=clock.now)
        mine = _invite(other, clock.now)
        session.add_all([spent, mine, _token(other, clock.now), _token(admin, clock.now)])
        await session.commit()
    assert await count_rows(api_app, "invites") == 2

    async with api_app.state.engine.begin() as conn:
        await conn.execute(text("DELETE FROM users WHERE email = 'other@example.com'"))
    # `spent` (consumed by the deleted user) and `mine` (created by them) are gone; admin's
    # token stays; the deleted user's token is gone.
    assert await count_rows(api_app, "invites") == 0
    rows = await fetch_all(api_app, "SELECT user_id FROM refresh_tokens")
    assert [r[0] for r in rows] == [admin.id]


@pytest.mark.parametrize(
    "build",
    [
        "used_at_without_used_by",
        "used_by_without_used_at",
        "used_and_revoked",
        "expires_before_created",
        "short_code_hash",
    ],
)
async def test_invite_checks_reject_bad_rows(
    api_app: FastAPI, clock: MutableClock, admin: User, build: str
) -> None:
    now = clock.now
    kw: dict[str, Any] = {}
    if build == "used_at_without_used_by":
        kw = {"used_at": now}
    elif build == "used_by_without_used_at":
        kw = {"used_by": admin.id}
    elif build == "used_and_revoked":
        kw = {"used_by": admin.id, "used_at": now, "revoked_at": now}
    invite = _invite(admin, now, **kw)
    if build == "expires_before_created":
        invite.expires_at = now - timedelta(seconds=1)
    if build == "short_code_hash":
        invite.code_hash = "abc"
    async with api_app.state.sessionmaker() as session:
        session.add(invite)
        with pytest.raises(IntegrityError):
            await session.commit()


async def test_refresh_token_checks_and_rotation_uniqueness(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    now = clock.now
    async with api_app.state.sessionmaker() as session:
        parent, other = _token(admin, now), _token(admin, now)
        session.add_all([parent, other])
        await session.commit()
        parent_id, other_id = parent.id, other.id

    async def assert_rejected(row: RefreshToken) -> None:
        async with api_app.state.sessionmaker() as s:
            s.add(row)
            with pytest.raises(IntegrityError):
                await s.commit()

    # replaced_by without revoked_at
    await assert_rejected(_token(admin, now, replaced_by=parent_id))
    # expires_at must be after created_at
    bad_expiry = _token(admin, now)
    bad_expiry.expires_at = now
    await assert_rejected(bad_expiry)
    # token_hash must be 64 chars
    short_hash = _token(admin, now)
    short_hash.token_hash = "abc"
    await assert_rejected(short_hash)
    # two rows cannot share the same successor
    async with api_app.state.sessionmaker() as s:
        s.add(_token(admin, now, revoked_at=now, replaced_by=parent_id))
        await s.commit()
    await assert_rejected(_token(admin, now, revoked_at=now, replaced_by=parent_id))
    assert other_id != parent_id


SYNC_TABLES = {
    "diary_entries": ("user_id", "id"),
    "diary_days": ("user_id", "date"),
    "water_entries": ("user_id", "id"),
    "meal_slots": ("user_id", "key"),
    "user_profiles": ("user_id",),
    "goal_plans": ("user_id", "valid_from"),
    "weight_entries": ("user_id", "date"),
    "recipes": ("user_id", "id"),
    "recipe_items": ("user_id", "id"),
    "favorites": ("user_id", "food_id"),
    "sync_ops": ("user_id", "op_id"),
    "user_sync_state": ("user_id",),
    "foods": ("id",),
    "food_units": ("id",),
}


@pytest.mark.filterwarnings("ignore:Computed default on:UserWarning")  # alembic check
async def test_sync_schema_keys_and_downgrade_to_0002(clean_db: str) -> None:
    engine = create_async_engine(clean_db, poolclass=NullPool)
    try:
        await alembic_upgrade()
        async with engine.connect() as conn:
            pks = {
                r[0]: tuple(r[1])
                for r in await conn.execute(
                    text(
                        "SELECT c.conrelid::regclass::text, array_agg(a.attname ORDER BY k.ord) "
                        "FROM pg_constraint c "
                        "CROSS JOIN LATERAL unnest(c.conkey) WITH ORDINALITY AS k(attnum, ord) "
                        "JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum "
                        "WHERE c.contype = 'p' GROUP BY c.conrelid"
                    )
                )
            }
            cascades = {
                (r[0], r[1]): r[2]
                for r in await conn.execute(
                    text(
                        "SELECT conrelid::regclass::text, confrelid::regclass::text, "
                        "confdeltype::text FROM pg_constraint WHERE contype = 'f' "
                        "AND confrelid IN ('users'::regclass, 'foods'::regclass)"
                    )
                )
            }
        for table, key in SYNC_TABLES.items():
            assert pks[table] == key, table
        assert cascades[("foods", "users")] == "n"  # catalog row outlives its author
        assert cascades[("food_units", "foods")] == "c"
        for table in SYNC_TABLES:
            if table not in {"foods", "food_units"}:
                assert cascades[(table, "users")] == "c", table

        await alembic_downgrade("0002")
        assert await _scalar(engine, "SELECT to_regclass('public.foods') IS NULL") is True
        assert await _scalar(engine, "SELECT to_regclass('public.users') IS NOT NULL") is True
        await alembic_upgrade()
        await asyncio.to_thread(command.check, _alembic_config())
    finally:
        await engine.dispose()


async def test_sync_checks_reject_bad_rows(api_app: FastAPI, admin: User) -> None:
    uid = str(admin.id)
    op_id = "00000000-0000-7000-8000-000000000001"
    base = (
        "INSERT INTO {table} (user_id, {cols}, server_seq, last_op_id, updated_at) "
        "VALUES (CAST(:u AS uuid), {vals}, 1, CAST(:o AS uuid), {upd})"
    )
    entry_cols = "id, date, meal_slot, grams, status, created_at"
    entry_vals = "gen_random_uuid(), '2026-03-10', 'lunch', {grams}, '{status}', 1"
    bad_inserts = [
        base.format(
            table="diary_entries",
            cols=entry_cols,
            vals=entry_vals.format(grams=0, status="draft"),
            upd=1,
        ),
        base.format(
            table="diary_entries",
            cols=entry_cols,
            vals=entry_vals.format(grams=5001, status="draft"),
            upd=1,
        ),
        base.format(  # confirmed without source/snapshot
            table="diary_entries",
            cols=entry_cols,
            vals=entry_vals.format(grams=10, status="confirmed"),
            upd=1,
        ),
        base.format(  # updated_at < created_at
            table="diary_entries",
            cols=entry_cols,
            vals=entry_vals.format(grams=10, status="draft"),
            upd=0,
        ),
        base.format(
            table="water_entries",
            cols="id, date, ml, created_at",
            vals="gen_random_uuid(), '2026-03-10', 0, 1",
            upd=1,
        ),
        base.format(
            table="meal_slots",
            cols="key, name, sort_order, default_minute, hidden",
            vals="'k', '  ', 0, 0, false",
            upd=1,
        ),
        base.format(
            table="meal_slots",
            cols="key, name, sort_order, default_minute, hidden",
            vals="'k', 'n', 0, 1440, false",
            upd=1,
        ),
        base.format(
            table="recipes",
            cols="id, name, cooked_weight_g, created_at",
            vals="gen_random_uuid(), 'n', 0, 1",
            upd=1,
        ),
        base.format(  # deleted_at must equal updated_at
            table="favorites",
            cols="food_id, deleted_at",
            vals="gen_random_uuid(), 5",
            upd=6,
        ),
    ]
    for sql in bad_inserts:
        async with api_app.state.engine.connect() as conn:
            with pytest.raises(IntegrityError):
                await conn.execute(text(sql), {"u": uid, "o": op_id})

    food_sql = (
        "INSERT INTO foods (id, name, kcal, protein, fat, carbs, fiber, sugar, source, status, "
        "share_requested, created_at, updated_at, server_seq, last_op_id) VALUES "
        "(gen_random_uuid(), 'f', {k}, {p}, {f}, {c}, {fi}, {s}, '{src}', 'pending', {sh}, "
        "1, 1, {sq}, {lo})"
    )

    def render(**v: Any) -> str:
        user = v["src"] == "user"  # user foods must be synced (seq + op), others never are
        return food_sql.format(
            sq=1 if user else "NULL",
            lo="gen_random_uuid()" if user else "NULL",
            sh=str(user).lower(),  # a user food in moderation was offered to the catalog
            **v,
        )

    implausible = [
        {"k": 903, "p": 0, "f": 0, "c": 0, "fi": "NULL", "s": "NULL", "src": "user"},
        {"k": 100, "p": 50, "f": 40, "c": 20, "fi": "NULL", "s": "NULL", "src": "user"},
        {"k": 100, "p": 1, "f": 1, "c": 5, "fi": "NULL", "s": 6, "src": "user"},
        {"k": -1, "p": 0, "f": 0, "c": 0, "fi": "NULL", "s": "NULL", "src": "off"},
    ]
    for values in implausible:
        async with api_app.state.engine.connect() as conn:
            with pytest.raises(IntegrityError):
                await conn.execute(text(render(**values)))
    # Catalog (non-user) rows may be implausible: upstream data is noisy.
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text(render(k=950, p=0, f=0, c=0, fi="NULL", s="NULL", src="off")))


def test_single_alembic_head() -> None:
    from alembic.script import ScriptDirectory

    heads = ScriptDirectory.from_config(_alembic_config()).get_heads()
    assert len(heads) == 1, heads


@pytest.mark.filterwarnings("ignore:Computed default on:UserWarning")  # alembic check
async def test_lifecycle_schema_matches_models_and_roundtrips(clean_db: str) -> None:
    engine = create_async_engine(clean_db, poolclass=NullPool)
    try:
        await alembic_upgrade()
        await asyncio.to_thread(command.check, _alembic_config())
        assert await _scalar(engine, "SELECT sync_epoch FROM server_state WHERE id = 1") == 1
        assert await _scalar(engine, "SELECT count(*) FROM server_state") == 1
        fk_action = await _scalar(
            engine,
            "SELECT confdeltype::text FROM pg_constraint "
            "WHERE conrelid = 'email_codes'::regclass AND contype = 'f' "
            "AND conname LIKE '%created_by%'",
        )
        assert fk_action == "n"

        await alembic_downgrade("0004")
        for table in ("email_codes", "server_state", "job_runs", "pending_file_deletions"):
            assert await _scalar(engine, "SELECT to_regclass(:t) IS NULL", t=table) is True
        assert (
            await _scalar(
                engine,
                "SELECT count(*) FROM information_schema.columns "
                "WHERE table_name = 'users' AND column_name = 'session_version'",
            )
        ) == 0
        await alembic_upgrade()
    finally:
        await engine.dispose()


EMAIL_CODE_INSERT = (
    "INSERT INTO email_codes "
    "(id, purpose, email, user_id, code_hash, created_at, expires_at{cols}) "
    "VALUES (gen_random_uuid(), '{purpose}', '{email}', {user}, :h, now(), "
    "now() + interval '15 minutes'{vals})"
)


def _code_sql(
    purpose: str = "password_reset",
    email: str = "a@example.com",
    user: str = "CAST(:u AS uuid)",
    cols: str = "",
    vals: str = "",
) -> str:
    return EMAIL_CODE_INSERT.format(purpose=purpose, email=email, user=user, cols=cols, vals=vals)


async def test_lifecycle_checks_reject_bad_rows(api_app: FastAPI, admin: User) -> None:
    uid = str(admin.id)
    h = "a" * 64
    bad = [
        _code_sql(purpose="bogus"),
        _code_sql(purpose="register"),  # register must not carry a user
        _code_sql(user="NULL"),  # non-register must carry a user
        _code_sql(cols=", attempts", vals=", -1"),
        _code_sql(cols=", max_attempts", vals=", 0"),
        _code_sql(cols=", attempts, max_attempts", vals=", 6, 5"),
        _code_sql().replace(":h", "'short'"),
        _code_sql().replace("now() + interval '15 minutes'", "now()"),
        _code_sql(cols=", consumed_at, revoked_at", vals=", now(), now()"),
        "INSERT INTO pending_file_deletions (id, storage_key, reason) "
        "VALUES (gen_random_uuid(), 'k2', '')",
        "INSERT INTO server_state (id, sync_epoch) VALUES (2, 1)",
        "UPDATE server_state SET sync_epoch = 0",
        "INSERT INTO job_runs (name, last_status) VALUES ('x', 'weird')",
        "INSERT INTO pending_file_deletions (id, storage_key, reason) "
        "VALUES (gen_random_uuid(), 'k', 'r'), (gen_random_uuid(), 'k', 'r')",
    ]
    for sql in bad:
        async with api_app.state.engine.connect() as conn:
            with pytest.raises(IntegrityError):
                await conn.execute(text(sql), {"u": uid, "h": h})

    async with api_app.state.engine.begin() as conn:
        await conn.execute(text(_code_sql(email="B@Example.com")), {"u": uid, "h": h})
        await conn.execute(text(_code_sql(purpose="register", user="NULL")), {"h": h})
    # one active code per (purpose, e-mail), e-mail compared case-insensitively
    async with api_app.state.engine.connect() as conn:
        with pytest.raises(IntegrityError):
            await conn.execute(text(_code_sql(email="b@example.com")), {"u": uid, "h": h})
    # a consumed or revoked code frees the slot
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text("UPDATE email_codes SET revoked_at = now() WHERE email = 'b@example.com'")
        )
        await conn.execute(text(_code_sql(email="b@example.com")), {"u": uid, "h": h})
        await conn.execute(text("DELETE FROM users WHERE id = CAST(:u AS uuid)"), {"u": uid})
    # deleting the user removes their codes (register codes have no user and stay)
    assert await count_rows(api_app, "email_codes") == 1


@pytest.mark.filterwarnings("ignore:Computed default on:UserWarning")  # alembic check
async def test_admin_queue_index_matches_models_and_roundtrips(clean_db: str) -> None:
    engine = create_async_engine(clean_db, poolclass=NullPool)
    try:
        await alembic_upgrade()
        await asyncio.to_thread(command.check, _alembic_config())
        index_sql = "SELECT indexdef FROM pg_indexes WHERE indexname = 'ix_foods_moderation_queue'"
        definition = str(await _scalar(engine, index_sql))
        assert "(status, created_at, id)" in definition
        assert "approved" in definition and "private" in definition  # ADR-0013: not queued
        await alembic_downgrade("0005")
        assert await _scalar(engine, "SELECT to_regclass('ix_foods_moderation_queue') IS NULL")
        await alembic_upgrade()
    finally:
        await engine.dispose()


async def test_email_auth_migration_checks_and_cascade(api_app: FastAPI, admin: User) -> None:
    h = "b" * 64
    bad = [
        # an invite binding only makes sense for register codes
        "INSERT INTO email_codes (id, purpose, email, user_id, code_hash, invite_id, created_at, "
        "expires_at) VALUES (gen_random_uuid(), 'password_reset', 'x@example.com', "
        "CAST(:u AS uuid), :h, gen_random_uuid(), now(), now() + interval '1 hour')",
        # wrong guesses cannot outnumber guesses
        "INSERT INTO email_codes (id, purpose, email, user_id, code_hash, failed_attempts, "
        "created_at, expires_at) VALUES (gen_random_uuid(), 'password_reset', 'y@example.com', "
        "CAST(:u AS uuid), :h, 1, now(), now() + interval '1 hour')",
        # token kinds carry exactly their binding
        "INSERT INTO email_tokens (id, kind, token_hash, email, created_at, expires_at) "
        "VALUES (gen_random_uuid(), 'registration', :h, 'x@example.com', "
        "now(), now() + interval '1 hour')",
        "INSERT INTO email_tokens (id, kind, token_hash, email, user_id, created_at, expires_at) "
        "VALUES (gen_random_uuid(), 'bogus', :h, 'x@example.com', CAST(:u AS uuid), "
        "now(), now() + interval '1 hour')",
        "INSERT INTO email_tokens (id, kind, token_hash, email, user_id, created_at, expires_at) "
        "VALUES (gen_random_uuid(), 'password_reset', 'short', 'x@example.com', "
        "CAST(:u AS uuid), "
        "now(), now() + interval '1 hour')",
    ]
    for sql in bad:
        async with api_app.state.engine.connect() as conn:
            with pytest.raises(IntegrityError):
                await conn.execute(text(sql), {"u": str(admin.id), "h": h})
    ok = (
        "INSERT INTO email_tokens (id, kind, token_hash, email, user_id, created_at, expires_at) "
        "VALUES (gen_random_uuid(), 'password_reset', :h, 'x@example.com', CAST(:u AS uuid), "
        "now(), now() + interval '1 hour')"
    )
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text(ok), {"u": str(admin.id), "h": h})
        await conn.execute(
            text("DELETE FROM users WHERE id = CAST(:u AS uuid)"), {"u": str(admin.id)}
        )
    assert await count_rows(api_app, "email_tokens") == 0  # cascades with the user
