import asyncio
from datetime import timedelta

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text

from app.core import security
from app.main import create_app
from app.models import User
from tests.conftest import MutableClock, alembic_upgrade, make_settings
from tests.helpers import (
    PASSWORD,
    bearer,
    count_rows,
    fetch_all,
    fetch_scalar,
    make_invite,
    refresh,
    register,
    registered,
)

PROBLEM = "application/problem+json"


async def test_register_happy_path(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    code = await make_invite(api_app, clock, admin)
    resp = await register(api, code, "  New.User@Example.COM ")
    assert resp.status_code == 201
    body = resp.json()
    assert body["token_type"] == "bearer"
    assert body["expires_in"] == 900
    assert body["user"]["email"] == "new.user@example.com"
    assert body["user"]["role"] == "user"
    assert len(body["refresh_token"]) == 43

    me = await api.get("/v1/me", headers=bearer(body))
    assert me.status_code == 200
    assert me.json()["id"] == body["user"]["id"]

    # The invite is consumed by exactly this user, and only hashes are stored.
    used_by, used_at = (await fetch_all(api_app, "SELECT used_by, used_at FROM invites"))[0]
    assert str(used_by) == body["user"]["id"]
    assert used_at is not None
    stored = await fetch_scalar(api_app, "SELECT token_hash FROM refresh_tokens")
    assert stored == security.hash_refresh_token(body["refresh_token"])
    assert stored != body["refresh_token"]


async def test_register_accepts_sloppy_code_input(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    code = await make_invite(api_app, clock, admin)
    sloppy = code.lower().replace("-", "  ")
    assert (await register(api, sloppy, "a@example.com")).status_code == 201


@pytest.mark.parametrize("case", ["unknown", "expired", "used", "revoked", "malformed", "too_long"])
async def test_invite_failures_are_indistinguishable(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User, case: str
) -> None:
    if case == "unknown":
        code = security.format_invite_code(security.generate_invite_code())
    elif case == "expired":
        code = await make_invite(api_app, clock, admin, expires_in=timedelta(seconds=-1))
    elif case == "used":
        code = await make_invite(api_app, clock, admin)
        assert (await register(api, code, "first@example.com")).status_code == 201
    elif case == "revoked":
        code = await make_invite(api_app, clock, admin, revoked=True)
    elif case == "malformed":
        code = "nope"
    else:
        code = "A" * 5000
    resp = await register(api, code, "second@example.com")
    assert resp.status_code == 400
    assert resp.headers["content-type"].startswith(PROBLEM)
    body = resp.json()
    assert body["code"] == "invite_invalid"
    assert body["status"] == 400
    assert await count_rows(api_app, "users") == (2 if case == "used" else 1)


async def test_invite_expires_with_clock(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    code = await make_invite(api_app, clock, admin, expires_in=timedelta(hours=1))
    clock.advance(hours=2)
    assert (await register(api, code, "late@example.com")).json()["code"] == "invite_invalid"


async def test_malformed_invite_does_no_argon2_work(
    api: httpx.AsyncClient, monkeypatch: pytest.MonkeyPatch
) -> None:
    async def boom(_: str) -> str:
        raise AssertionError("password must not be hashed for a malformed invite")

    monkeypatch.setattr(security, "hash_password", boom)
    assert (await register(api, "nope", "x@example.com")).status_code == 400


async def test_concurrent_double_registration_creates_one_user(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    code = await make_invite(api_app, clock, admin)
    transport = httpx.ASGITransport(app=api_app)
    async with (
        httpx.AsyncClient(transport=transport, base_url="http://test") as c1,
        httpx.AsyncClient(transport=transport, base_url="http://test") as c2,
    ):
        r1, r2 = await asyncio.gather(
            register(c1, code, "one@example.com"), register(c2, code, "two@example.com")
        )
    assert sorted([r1.status_code, r2.status_code]) == [201, 400]
    assert await count_rows(api_app, "users") == 2  # admin + exactly one new user


async def test_email_taken_case_insensitive_and_invite_not_burned(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    await registered(api, api_app, clock, admin, "dup@example.com")
    code = await make_invite(api_app, clock, admin)
    resp = await register(api, code, "DUP@example.com")
    assert resp.status_code == 409
    assert resp.json()["code"] == "email_taken"
    # The failed attempt must not consume the invite.
    assert (await register(api, code, "other@example.com")).status_code == 201


async def test_unique_violation_race_maps_to_email_taken(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    clock: MutableClock,
    admin: User,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """The pre-check passes (simulated race), the unique index still stops the duplicate."""
    from app.services.auth import AuthService

    await registered(api, api_app, clock, admin, "race@example.com")
    code = await make_invite(api_app, clock, admin)

    async def not_taken(_self: AuthService, _email: str) -> bool:
        return False

    monkeypatch.setattr(AuthService, "_email_taken", not_taken)
    resp = await register(api, code, "race@example.com")
    assert resp.status_code == 409
    assert resp.json()["code"] == "email_taken"
    assert (await register(api, code, "fresh@example.com")).status_code == 201


@pytest.mark.parametrize("password", ["short", "x" * 9, "x" * 129, "x" * 2_000, ""])
async def test_weak_password(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User, password: str
) -> None:
    code = await make_invite(api_app, clock, admin)
    resp = await register(api, code, "w@example.com", password)
    assert resp.status_code == 422
    assert resp.json()["code"] == "weak_password"


@pytest.mark.parametrize("password", ["x" * 10, "x" * 128])
async def test_password_boundaries_ok(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User, password: str
) -> None:
    code = await make_invite(api_app, clock, admin)
    assert (await register(api, code, "b@example.com", password)).status_code == 201


async def test_validation_errors_do_not_echo_input(api: httpx.AsyncClient) -> None:
    resp = await api.post(
        "/v1/auth/register",
        json={"invite_code": "x", "email": "not-an-email", "password": "SuperSecret-123"},
    )
    assert resp.status_code == 422
    assert resp.json()["code"] == "validation_error"
    assert "SuperSecret-123" not in resp.text


async def test_register_rejects_client_supplied_role(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    code = await make_invite(api_app, clock, admin)
    resp = await api.post(
        "/v1/auth/register",
        json={"invite_code": code, "email": "r@example.com", "password": PASSWORD, "role": "admin"},
    )
    assert resp.status_code == 422


async def test_login_ok_and_email_normalized(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    await registered(api, api_app, clock, admin, "login@example.com")
    resp = await api.post(
        "/v1/auth/login", json={"email": " LOGIN@example.com", "password": PASSWORD}
    )
    assert resp.status_code == 200
    assert resp.json()["user"]["email"] == "login@example.com"


async def test_login_wrong_password_unknown_and_malformed_email_are_identical(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    await registered(api, api_app, clock, admin, "who@example.com")
    wrong = await api.post("/v1/auth/login", json={"email": "who@example.com", "password": "nope"})
    unknown = await api.post(
        "/v1/auth/login", json={"email": "nobody@example.com", "password": PASSWORD}
    )
    malformed = await api.post("/v1/auth/login", json={"email": "not an email", "password": "x"})
    assert wrong.status_code == unknown.status_code == malformed.status_code == 401
    assert wrong.json() == unknown.json() == malformed.json()
    assert wrong.json()["code"] == "invalid_credentials"


async def test_login_rehashes_outdated_password_hash(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    clock: MutableClock,
    admin: User,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    await registered(api, api_app, clock, admin, "old@example.com")
    before = await fetch_scalar(
        api_app, "SELECT password_hash FROM users WHERE email='old@example.com'"
    )
    monkeypatch.setattr(security, "password_needs_rehash", lambda _h: True)
    resp = await api.post("/v1/auth/login", json={"email": "old@example.com", "password": PASSWORD})
    assert resp.status_code == 200
    after = await fetch_scalar(
        api_app, "SELECT password_hash FROM users WHERE email='old@example.com'"
    )
    assert after != before
    assert await security.verify_password(after, PASSWORD)


async def test_login_disabled_account(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    session = await registered(api, api_app, clock, admin, "off@example.com")
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text("UPDATE users SET status='disabled' WHERE email='off@example.com'"))
    resp = await api.post("/v1/auth/login", json={"email": "off@example.com", "password": PASSWORD})
    assert resp.status_code == 403
    assert resp.json()["code"] == "account_disabled"
    # Existing tokens stop working too.
    assert (await api.get("/v1/me", headers=bearer(session))).status_code == 401
    refreshed = await refresh(api, session["refresh_token"])
    assert refreshed.status_code == 401
    assert refreshed.json()["code"] == "token_invalid"


async def test_refresh_rotation(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    first = await registered(api, api_app, clock, admin)
    resp = await refresh(api, first["refresh_token"])
    assert resp.status_code == 200
    second = resp.json()
    assert second["refresh_token"] != first["refresh_token"]
    assert (await api.get("/v1/me", headers=bearer(second))).status_code == 200
    assert (await refresh(api, second["refresh_token"])).status_code == 200
    families = await fetch_scalar(api_app, "SELECT count(DISTINCT family_id) FROM refresh_tokens")
    assert families == 1


async def test_refresh_reuse_within_grace_is_refused_without_killing_family(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    first = await registered(api, api_app, clock, admin)
    second = (await refresh(api, first["refresh_token"])).json()
    clock.advance(seconds=10)
    again = await refresh(api, first["refresh_token"])
    assert again.status_code == 401
    assert again.json()["code"] == "token_invalid"
    # Family is intact: the legitimate successor still works.
    assert (await refresh(api, second["refresh_token"])).status_code == 200


async def test_refresh_replay_after_grace_revokes_family(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    first = await registered(api, api_app, clock, admin)
    second = (await refresh(api, first["refresh_token"])).json()
    clock.advance(seconds=31)

    reuse = await refresh(api, first["refresh_token"])
    assert reuse.status_code == 401
    assert reuse.json()["code"] == "refresh_reused"

    # The legitimate newer token from the same family is dead as well.
    after = await refresh(api, second["refresh_token"])
    assert after.status_code == 401
    assert after.json()["code"] == "token_invalid"
    revoked = await fetch_scalar(
        api_app, "SELECT count(*) FROM refresh_tokens WHERE revoked_at IS NULL"
    )
    assert revoked == 0


async def test_concurrent_refresh_with_same_token(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    transport = httpx.ASGITransport(app=api_app)
    async with (
        httpx.AsyncClient(transport=transport, base_url="http://test") as c1,
        httpx.AsyncClient(transport=transport, base_url="http://test") as c2,
    ):
        first = await registered(c1, api_app, clock, admin)
        r1, r2 = await asyncio.gather(
            refresh(c1, first["refresh_token"]), refresh(c2, first["refresh_token"])
        )
        assert sorted([r1.status_code, r2.status_code]) == [200, 401]
        loser = r1 if r1.status_code == 401 else r2
        winner = r2 if loser is r1 else r1
        assert loser.json()["code"] == "token_invalid"  # inside the grace window
        # The family was not killed: the winner's new token works.
        assert (await refresh(c1, winner.json()["refresh_token"])).status_code == 200
    one_chain = await fetch_scalar(
        api_app,
        "SELECT count(*) FROM refresh_tokens WHERE replaced_by IS NULL AND revoked_at IS NULL",
    )
    assert one_chain == 1


async def test_refresh_unknown_and_expired(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    unknown = await refresh(api, "nope")
    assert unknown.status_code == 401
    assert unknown.json()["code"] == "token_invalid"
    first = await registered(api, api_app, clock, admin)
    clock.advance(days=31)
    assert (await refresh(api, first["refresh_token"])).json()["code"] == "token_invalid"


async def test_logout_revokes_family_and_is_idempotent(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    first = await registered(api, api_app, clock, admin)
    second = (await refresh(api, first["refresh_token"])).json()
    out = await api.post("/v1/auth/logout", json={"refresh_token": second["refresh_token"]})
    assert out.status_code == 204
    again = await api.post("/v1/auth/logout", json={"refresh_token": second["refresh_token"]})
    assert again.status_code == 204
    unknown = await api.post("/v1/auth/logout", json={"refresh_token": "never-existed"})
    assert unknown.status_code == 204
    dead = await refresh(api, second["refresh_token"])
    assert dead.status_code == 401
    assert dead.json()["code"] == "token_invalid"
    # Logging out the family also kills the older, already-rotated token.
    clock.advance(seconds=60)
    assert (await refresh(api, first["refresh_token"])).status_code == 401


async def test_access_token_expiry(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    session = await registered(api, api_app, clock, admin)
    clock.advance(seconds=899)
    assert (await api.get("/v1/me", headers=bearer(session))).status_code == 200
    clock.advance(seconds=2)
    resp = await api.get("/v1/me", headers=bearer(session))
    assert resp.status_code == 401
    assert resp.json()["code"] == "token_invalid"
    assert resp.headers["www-authenticate"] == "Bearer"


async def test_me_requires_valid_token(api: httpx.AsyncClient) -> None:
    assert (await api.get("/v1/me")).status_code == 401
    bad = await api.get("/v1/me", headers={"Authorization": "Bearer junk"})
    assert bad.status_code == 401
    assert bad.headers["content-type"].startswith(PROBLEM)


async def test_me_fields(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    session = await registered(api, api_app, clock, admin, "me@example.com")
    body = (await api.get("/v1/me", headers=bearer(session))).json()
    assert set(body) == {"id", "email", "role", "created_at"}
    assert body["email"] == "me@example.com"


async def test_logout_with_another_users_token_only_ends_that_session(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    a = await registered(api, api_app, clock, admin, "a@example.com")
    b = await registered(api, api_app, clock, admin, "b@example.com")
    assert (await api.get("/v1/me", headers=bearer(b))).json()["email"] == "b@example.com"
    await api.post("/v1/auth/logout", json={"refresh_token": a["refresh_token"]})
    dead = await refresh(api, a["refresh_token"])
    assert dead.status_code == 401
    assert dead.json()["code"] == "token_invalid"
    assert (await refresh(api, b["refresh_token"])).status_code == 200


async def test_access_token_with_wrong_audience_or_type_is_rejected(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    import jwt

    session = await registered(api, api_app, clock, admin, "aud@example.com")
    now = int(clock.now.timestamp())
    base = {
        "sub": session["user"]["id"],
        "role": "user",
        "sv": 0,
        "iat": now,
        "exp": now + 600,
        "jti": "x",
        "aud": "vyta-api",
        "typ": "access",
    }
    secret = api_app.state.settings.JWT_SECRET.get_secret_value()
    for override in ({"aud": "other"}, {"typ": "refresh"}):
        token = jwt.encode({**base, **override}, secret, algorithm="HS256")
        resp = await api.get("/v1/me", headers={"Authorization": f"Bearer {token}"})
        assert resp.status_code == 401
    good = jwt.encode(base, secret, algorithm="HS256")
    assert (await api.get("/v1/me", headers={"Authorization": f"Bearer {good}"})).status_code == 200


async def test_unknown_route_is_problem_json(api: httpx.AsyncClient) -> None:
    resp = await api.get("/v1/nope")
    assert resp.status_code == 404
    assert resp.headers["content-type"].startswith(PROBLEM)
    assert resp.json()["code"] == "not_found"


async def test_unhandled_error_has_no_details(clean_db: str) -> None:
    app = create_app(make_settings(clean_db))
    boom = "secret-internal-detail"

    @app.get("/boom")
    async def _boom() -> None:
        raise RuntimeError(boom)

    transport = httpx.ASGITransport(app=app, raise_app_exceptions=False)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        resp = await c.get("/boom")
    assert resp.status_code == 500
    assert resp.json()["code"] == "internal_error"
    assert boom not in resp.text


async def _limited_client(clean_db: str, **overrides: object) -> tuple[FastAPI, httpx.AsyncClient]:
    await alembic_upgrade()
    app = create_app(make_settings(clean_db, **overrides))
    transport = httpx.ASGITransport(app=app)
    return app, httpx.AsyncClient(transport=transport, base_url="http://test")


async def test_login_rate_limited_per_ip_and_email(clean_db: str) -> None:
    app, client = await _limited_client(clean_db, LOGIN_RATE_LIMIT=3)
    async with app.router.lifespan_context(app), client as c:
        payload = {"email": "x@example.com", "password": "whatever-pass"}
        for _ in range(3):
            assert (await c.post("/v1/auth/login", json=payload)).status_code == 401
        blocked = await c.post("/v1/auth/login", json=payload)
        assert blocked.status_code == 429
        assert blocked.json()["code"] == "rate_limited"
        assert int(blocked.headers["retry-after"]) >= 1
        # Different e-mail on the same IP has its own bucket.
        other = await c.post("/v1/auth/login", json={**payload, "email": "y@example.com"})
        assert other.status_code == 401


async def test_login_rate_limited_per_ip_across_emails(clean_db: str) -> None:
    app, client = await _limited_client(clean_db, LOGIN_IP_RATE_LIMIT=4)
    async with app.router.lifespan_context(app), client as c:
        for i in range(4):
            resp = await c.post(
                "/v1/auth/login", json={"email": f"u{i}@example.com", "password": "whatever-pass"}
            )
            assert resp.status_code == 401
        blocked = await c.post(
            "/v1/auth/login", json={"email": "u99@example.com", "password": "whatever-pass"}
        )
        assert blocked.status_code == 429


async def test_register_rate_limited_per_ip(clean_db: str) -> None:
    app, client = await _limited_client(clean_db, REGISTER_RATE_LIMIT=2)
    async with app.router.lifespan_context(app), client as c:
        for _ in range(2):
            assert (await register(c, "ABCD-EFGH-JKMN", "r@example.com")).status_code == 400
        blocked = await register(c, "ABCD-EFGH-JKMN", "r@example.com")
        assert blocked.status_code == 429
        assert blocked.json()["code"] == "rate_limited"
