"""Lock-order and race tests for bulk session revocation (docs/architecture.md section 8)."""

import asyncio
import uuid
from datetime import datetime

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text

from app.core import security
from app.models import User
from app.services.sessions import lock_user, lock_user_tokens, revoke_all_sessions
from tests.conftest import MutableClock
from tests.helpers import JSON, PASSWORD, fetch_scalar, make_user, refresh

ITERATIONS = 12


async def revoke_flow(
    app: FastAPI, user_id: uuid.UUID, now: datetime, *, new_password_hash: str | None = None
) -> int:
    """What disable / password reset do: tokens, then the user row, then the revoke."""
    async with app.state.sessionmaker() as session:
        await lock_user_tokens(session, user_id)
        user = await lock_user(session, user_id)
        assert user is not None
        if new_password_hash is not None:
            user.password_hash = new_password_hash
        count = await revoke_all_sessions(session, user_id, now)
        await session.commit()
        return count


async def _login(api: httpx.AsyncClient, email: str) -> JSON:
    resp = await api.post("/v1/auth/login", json={"email": email, "password": PASSWORD})
    assert resp.status_code == 200, resp.text
    body: JSON = resp.json()
    return body


async def test_refresh_racing_revoke_flow_never_deadlocks(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    user = await make_user(api_app, "race@example.com")
    for _ in range(ITERATIONS):
        session = await _login(api, user.email)
        refreshed, _ = await asyncio.gather(
            refresh(api, session["refresh_token"]), revoke_flow(api_app, user.id, clock.now)
        )
        # 500 would be a 40P01 deadlock surfacing as an unhandled error.
        assert refreshed.status_code in (200, 401)
    live = await fetch_scalar(
        api_app,
        f"SELECT count(*) FROM refresh_tokens WHERE revoked_at IS NULL AND user_id = '{user.id}'",  # noqa: S608 - test-only literal
    )
    assert live in (0, 1)  # a refresh that won the race may leave its fresh token alive


async def test_refresh_reuse_revocation_racing_revoke_flow_never_deadlocks(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    user = await make_user(api_app, "reuse@example.com")
    for _ in range(ITERATIONS):
        first = await _login(api, user.email)
        assert (await refresh(api, first["refresh_token"])).status_code == 200
        clock.advance(seconds=31)  # outside the reuse grace: replay revokes the family
        replay, _ = await asyncio.gather(
            refresh(api, first["refresh_token"]), revoke_flow(api_app, user.id, clock.now)
        )
        assert replay.status_code == 401
        assert replay.json()["code"] in ("refresh_reused", "token_invalid")


async def test_login_that_verified_before_a_reset_is_refused(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    clock: MutableClock,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    user = await make_user(api_app, "loginrace@example.com")
    real_verify = security.verify_password

    async def verify_then_reset(password_hash: str, password: str) -> bool:
        ok = await real_verify(password_hash, password)
        # The admin reset lands exactly between Argon2 verification and session issue.
        await revoke_flow(
            api_app, user.id, clock.now, new_password_hash=await security.hash_password("x" * 12)
        )
        return ok

    monkeypatch.setattr(security, "verify_password", verify_then_reset)
    resp = await api.post("/v1/auth/login", json={"email": user.email, "password": PASSWORD})
    assert resp.status_code == 401
    assert resp.json()["code"] == "invalid_credentials"
    tokens = await fetch_scalar(api_app, "SELECT count(*) FROM refresh_tokens")
    assert tokens == 0


async def test_revoke_all_sessions_bumps_session_version(
    api_app: FastAPI, clock: MutableClock
) -> None:
    user = await make_user(api_app, "ver@example.com")
    await revoke_flow(api_app, user.id, clock.now)
    await revoke_flow(api_app, user.id, clock.now)
    async with api_app.state.engine.connect() as conn:
        version = (
            await conn.execute(
                text("SELECT session_version FROM users WHERE id = CAST(:u AS uuid)"),
                {"u": str(user.id)},
            )
        ).scalar_one()
    assert version == 2
    assert isinstance(user, User)
