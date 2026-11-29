"""Family-wide lock order, login rehash and access-token versioning (docs/architecture.md s. 8)."""

import asyncio

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text

from app.core import security
from app.services.sessions import lock_user_for_deletion
from tests.conftest import MutableClock
from tests.helpers import JSON, PASSWORD, bearer, fetch_scalar, make_user, refresh
from tests.test_session_races import ITERATIONS, _login, revoke_flow

GRACE_S = 31  # > REFRESH_REUSE_GRACE_S (30): a replayed rotated token counts as theft


async def _rotate(api: httpx.AsyncClient, session: JSON, times: int) -> list[JSON]:
    chain = [session]
    for _ in range(times):
        resp = await refresh(api, chain[-1]["refresh_token"])
        assert resp.status_code == 200, resp.text
        chain.append(resp.json())
    return chain


async def test_logout_with_the_newest_token_racing_revoke_flow_never_deadlocks(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    user = await make_user(api_app, "logout@example.com")
    for _ in range(ITERATIONS):
        chain = await _rotate(api, await _login(api, user.email), 2)  # newest = largest id
        results = await asyncio.gather(
            api.post("/v1/auth/logout", json={"refresh_token": chain[-1]["refresh_token"]}),
            revoke_flow(api_app, user.id, clock.now),
        )
        assert results[0].status_code in (200, 204)


async def test_replay_of_a_middle_token_racing_revoke_flow_never_deadlocks(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    user = await make_user(api_app, "middle@example.com")
    for _ in range(ITERATIONS):
        chain = await _rotate(api, await _login(api, user.email), 3)
        clock.advance(seconds=GRACE_S)
        replay, _ = await asyncio.gather(
            refresh(api, chain[1]["refresh_token"]), revoke_flow(api_app, user.id, clock.now)
        )
        assert replay.status_code == 401


async def test_refresh_of_a_disabled_user_racing_revoke_flow_never_deadlocks(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    user = await make_user(api_app, "disabled@example.com")
    for _ in range(ITERATIONS):
        chain = await _rotate(api, await _login(api, user.email), 2)
        async with api_app.state.engine.begin() as conn:
            await conn.execute(
                text("UPDATE users SET status = 'disabled' WHERE id = CAST(:u AS uuid)"),
                {"u": str(user.id)},
            )
        resp, _ = await asyncio.gather(
            refresh(api, chain[-1]["refresh_token"]), revoke_flow(api_app, user.id, clock.now)
        )
        assert resp.status_code == 401
        async with api_app.state.engine.begin() as conn:
            await conn.execute(
                text("UPDATE users SET status = 'active' WHERE id = CAST(:u AS uuid)"),
                {"u": str(user.id)},
            )


async def test_account_deletion_lock_order_racing_refresh_never_deadlocks(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    async def delete_account(user_id: object) -> None:
        async with api_app.state.sessionmaker() as session:
            assert await lock_user_for_deletion(session, user_id) is not None  # type: ignore[arg-type]
            await session.execute(
                text("DELETE FROM users WHERE id = CAST(:u AS uuid)"), {"u": str(user_id)}
            )
            await session.commit()

    for i in range(ITERATIONS // 2):
        user = await make_user(api_app, f"delete{i}@example.com")
        session = await _login(api, user.email)
        resp, _ = await asyncio.gather(
            refresh(api, session["refresh_token"]), delete_account(user.id)
        )
        assert resp.status_code in (200, 401)
        assert await fetch_scalar(api_app, "SELECT count(*) FROM refresh_tokens") == 0
        # drain the user's rows so the next iteration starts clean
        assert (
            await fetch_scalar(api_app, "SELECT count(*) FROM users WHERE email LIKE 'delete%'")
            == 0
        )


async def test_concurrent_logins_with_a_stale_hash_both_succeed(
    api: httpx.AsyncClient, api_app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    user = await make_user(api_app, "rehash@example.com")
    old_hash = await fetch_scalar(
        api_app, "SELECT password_hash FROM users WHERE email = 'rehash@example.com'"
    )
    monkeypatch.setattr(security, "password_needs_rehash", lambda h: h == old_hash)
    body = {"email": user.email, "password": PASSWORD}
    first, second = await asyncio.gather(
        api.post("/v1/auth/login", json=body), api.post("/v1/auth/login", json=body)
    )
    assert (first.status_code, second.status_code) == (200, 200)
    new_hash = await fetch_scalar(
        api_app, "SELECT password_hash FROM users WHERE email = 'rehash@example.com'"
    )
    assert new_hash != old_hash
    assert await security.verify_password(new_hash, PASSWORD)


async def test_rehash_is_skipped_when_the_password_changed_meanwhile(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    clock: MutableClock,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    user = await make_user(api_app, "skip@example.com")
    old_hash = await fetch_scalar(
        api_app, "SELECT password_hash FROM users WHERE email = 'skip@example.com'"
    )
    changed = await security.hash_password("another long password")
    monkeypatch.setattr(security, "password_needs_rehash", lambda h: h == old_hash)
    real_hash = security.hash_password

    async def hash_then_change(password: str) -> str:
        out = await real_hash(password)
        # A password change commits after the (lock-free) rehash computation, before issue.
        await revoke_flow(api_app, user.id, clock.now, new_password_hash=changed)
        return out

    monkeypatch.setattr(security, "hash_password", hash_then_change)
    resp = await api.post("/v1/auth/login", json={"email": user.email, "password": PASSWORD})
    assert resp.status_code == 401  # raced with a credential change: refused
    stored = await fetch_scalar(
        api_app, "SELECT password_hash FROM users WHERE email = 'skip@example.com'"
    )
    assert stored == changed  # the stale rehash did not overwrite the new password


async def test_access_token_dies_immediately_after_session_version_bump(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    user = await make_user(api_app, "sv@example.com")
    session = await _login(api, user.email)
    assert (await api.get("/v1/me", headers=bearer(session))).status_code == 200
    await revoke_flow(api_app, user.id, clock.now)
    stale = await api.get("/v1/me", headers=bearer(session))
    assert stale.status_code == 401
    fresh = await _login(api, user.email)
    assert (await api.get("/v1/me", headers=bearer(fresh))).status_code == 200


def test_access_token_without_session_version_is_rejected() -> None:
    import uuid
    from datetime import UTC, datetime

    import jwt

    secret = "s" * 40
    now = datetime(2026, 1, 1, tzinfo=UTC)
    payload = {
        "sub": str(uuid.uuid4()),
        "role": "user",
        "iat": int(now.timestamp()),
        "exp": int(now.timestamp()) + 600,
        "jti": "j",
        "aud": "vyta-api",
        "typ": "access",
    }
    with pytest.raises(security.AccessTokenError):
        security.decode_access_token(
            jwt.encode(payload, secret, algorithm="HS256"), secret=secret, now=now
        )
