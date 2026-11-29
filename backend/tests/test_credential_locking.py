"""Credential-change entry point, rehash failure handling and a deterministic lock-order test."""

import asyncio
import uuid

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.exc import DBAPIError

from app.core import security
from app.models import RefreshToken
from app.services.sessions import lock_user_for_credential_change
from tests.conftest import MutableClock
from tests.helpers import PASSWORD, fetch_scalar, make_user
from tests.test_family_locking import _rotate
from tests.test_session_races import _login, revoke_flow

WAIT_S = 10.0


async def _waiters(app: FastAPI) -> int:
    return int(
        await fetch_scalar(
            app, "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'"
        )
    )


async def _wait_for_waiters(app: FastAPI, count: int) -> None:
    async with asyncio.timeout(WAIT_S):
        while await _waiters(app) < count:  # noqa: ASYNC110 - polling pg_stat_activity
            await asyncio.sleep(0.05)


async def test_credential_change_entry_point_locks_tokens_and_user(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    user = await make_user(api_app, "entry@example.com")
    await _login(api, user.email)
    async with api_app.state.sessionmaker() as holder:
        locked = await lock_user_for_credential_change(holder, user.id)
        assert locked is not None
        assert locked.id == user.id
        async with api_app.state.sessionmaker() as other:
            with pytest.raises(DBAPIError, match="lock"):
                await other.execute(
                    text("SELECT 1 FROM refresh_tokens WHERE user_id = :u FOR UPDATE NOWAIT"),
                    {"u": user.id},
                )
            with pytest.raises(DBAPIError, match="lock"):
                await other.execute(
                    text("SELECT 1 FROM users WHERE id = :u FOR UPDATE NOWAIT"), {"u": user.id}
                )
        await holder.rollback()
    async with api_app.state.sessionmaker() as s:
        assert await lock_user_for_credential_change(s, uuid.uuid4()) is None


async def test_rehash_failure_does_not_fail_the_login(
    api: httpx.AsyncClient, api_app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    user = await make_user(api_app, "rehashfail@example.com")
    old_hash = await fetch_scalar(
        api_app, "SELECT password_hash FROM users WHERE email = 'rehashfail@example.com'"
    )
    monkeypatch.setattr(security, "password_needs_rehash", lambda h: h == old_hash)
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text(
                "CREATE FUNCTION fail_password_update() RETURNS trigger LANGUAGE plpgsql AS "
                "$$ BEGIN RAISE EXCEPTION 'forced failure'; END $$"
            )
        )
        await conn.execute(
            text(
                "CREATE TRIGGER fail_pw BEFORE UPDATE OF password_hash ON users "
                "FOR EACH ROW EXECUTE FUNCTION fail_password_update()"
            )
        )
    resp = await api.post("/v1/auth/login", json={"email": user.email, "password": PASSWORD})
    assert resp.status_code == 200
    body = resp.json()
    assert body["user"]["email"] == user.email
    assert (
        await api.get("/v1/me", headers={"Authorization": f"Bearer {body['access_token']}"})
    ).status_code == 200
    stored = await fetch_scalar(
        api_app, "SELECT password_hash FROM users WHERE email = 'rehashfail@example.com'"
    )
    assert stored == old_hash  # upgrade retried on a later login


async def test_logout_waiting_on_the_smallest_token_and_bulk_revoke_complete(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    """Deterministic version of the family-lock race: the logout holds the advisory lock and
    waits on the family's smallest token row while a bulk revoke queues up behind it."""
    user = await make_user(api_app, "det@example.com")
    chain = await _rotate(api, await _login(api, user.email), 2)
    ids = {
        c["refresh_token"]: await fetch_scalar(
            api_app,
            "SELECT id FROM refresh_tokens WHERE token_hash = "  # noqa: S608
            f"'{security.hash_refresh_token(c['refresh_token'])}'",
        )
        for c in chain
    }
    smallest = min(ids.values())
    newest = max(ids, key=lambda raw: ids[raw])

    side = await api_app.state.engine.connect()
    try:
        await side.execute(
            text("SELECT id FROM refresh_tokens WHERE id = :i FOR UPDATE"), {"i": smallest}
        )
        logout = asyncio.create_task(api.post("/v1/auth/logout", json={"refresh_token": newest}))
        await _wait_for_waiters(api_app, 1)
        revoke = asyncio.create_task(revoke_flow(api_app, user.id, clock.now))
        await _wait_for_waiters(api_app, 2)
        await side.rollback()
    finally:
        await side.close()
    async with asyncio.timeout(WAIT_S):
        resp, _ = await asyncio.gather(logout, revoke)
    assert resp.status_code in (200, 204)
    live = await fetch_scalar(
        api_app,
        f"SELECT count(*) FROM refresh_tokens WHERE revoked_at IS NULL AND user_id = '{user.id}'",  # noqa: S608
    )
    assert live == 0
    assert RefreshToken.__tablename__ == "refresh_tokens"
