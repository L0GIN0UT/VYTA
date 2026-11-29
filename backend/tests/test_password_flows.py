"""Forgot/reset, signed-in change and the admin fallback code."""

import asyncio
import tempfile
from pathlib import Path
from typing import Any

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text

from app.main import create_app
from app.models import User, UserRole
from app.services.email_tokens import KIND_PASSWORD_RESET, EmailTokenService
from tests.conftest import ADMIN_EMAIL, ADMIN_PASSWORD, MutableClock, alembic_upgrade, make_settings
from tests.email_support import NEW_PASSWORD, WRONG, custom_app, forgot, reset_token, wrong_for
from tests.helpers import (
    PASSWORD,
    bearer,
    count_rows,
    fetch_scalar,
    make_user,
)
from tests.mail_support import FakeMailSender

# ---- forgot / reset ----------------------------------------------------------------------------


async def test_forgot_is_identical_for_known_unknown_and_cooldown(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "known@example.com")
    responses = [
        await forgot(api, "known@example.com"),
        await forgot(api, "known@example.com"),  # cooldown
        await forgot(api, "ghost@example.com"),
    ]
    assert {r.status_code for r in responses} == {202}
    assert {r.text for r in responses} == {"{}"}
    mailbox = FakeMailSender.mailbox()
    assert len(mailbox.to("known@example.com")) == 1
    assert mailbox.to("ghost@example.com") == []
    assert await count_rows(api_app, "email_codes") == 1


async def test_forgot_ignores_disabled_accounts(api: httpx.AsyncClient, api_app: FastAPI) -> None:
    await make_user(api_app, "off@example.com")
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text("UPDATE users SET status = 'disabled' WHERE email = 'off@example.com'")
        )
    assert (await forgot(api, "off@example.com")).status_code == 202
    assert FakeMailSender.mailbox().sent == []


async def test_reset_flow_revokes_sessions_and_bumps_version(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "u@example.com")
    login = (
        await api.post("/v1/auth/login", json={"email": "u@example.com", "password": PASSWORD})
    ).json()
    before = await fetch_scalar(
        api_app, "SELECT session_version FROM users WHERE email='u@example.com'"
    )
    token = await reset_token(api, "u@example.com")
    resp = await api.post(
        "/v1/auth/password/reset", json={"reset_token": token, "new_password": NEW_PASSWORD}
    )
    assert resp.status_code == 204
    after = await fetch_scalar(
        api_app, "SELECT session_version FROM users WHERE email='u@example.com'"
    )
    assert after == before + 1
    # old access token dead at once, old refresh token revoked, new password works
    assert (await api.get("/v1/me", headers=bearer(login))).status_code == 401
    refreshed = await api.post("/v1/auth/refresh", json={"refresh_token": login["refresh_token"]})
    assert refreshed.status_code == 401
    old = await api.post("/v1/auth/login", json={"email": "u@example.com", "password": PASSWORD})
    assert old.status_code == 401
    new = await api.post(
        "/v1/auth/login", json={"email": "u@example.com", "password": NEW_PASSWORD}
    )
    assert new.status_code == 200


async def test_reset_token_single_use_and_weak_password(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "t@example.com")
    token = await reset_token(api, "t@example.com")
    weak = await api.post(
        "/v1/auth/password/reset", json={"reset_token": token, "new_password": "short"}
    )
    assert weak.status_code == 422
    body = {"reset_token": token, "new_password": NEW_PASSWORD}
    r1, r2 = await asyncio.gather(
        api.post("/v1/auth/password/reset", json=body),
        api.post("/v1/auth/password/reset", json=body),
    )
    assert sorted([r1.status_code, r2.status_code]) == [204, 400]
    loser = r1 if r1.status_code == 400 else r2
    assert loser.json()["code"] == "reset_token_invalid"


async def test_reset_token_expires_and_garbage_is_rejected(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    await make_user(api_app, "x@example.com")
    token = await reset_token(api, "x@example.com")
    clock.advance(minutes=11)
    expired = await api.post(
        "/v1/auth/password/reset", json={"reset_token": token, "new_password": NEW_PASSWORD}
    )
    assert expired.status_code == 400
    assert expired.json()["code"] == "reset_token_invalid"
    garbage = await api.post(
        "/v1/auth/password/reset", json={"reset_token": "garbage", "new_password": NEW_PASSWORD}
    )
    assert garbage.status_code == 400
    assert garbage.json()["code"] == "reset_token_invalid"
    too_long = await api.post(
        "/v1/auth/password/reset", json={"reset_token": "A" * 500, "new_password": NEW_PASSWORD}
    )
    assert too_long.status_code == 422


async def test_password_verify_wrong_code_uniform(api: httpx.AsyncClient, api_app: FastAPI) -> None:
    await make_user(api_app, "v@example.com")
    await forgot(api, "v@example.com")
    known = await api.post(
        "/v1/auth/password/verify", json={"email": "v@example.com", "code": WRONG}
    )
    ghost = await api.post(
        "/v1/auth/password/verify", json={"email": "g@example.com", "code": WRONG}
    )
    assert known.status_code == ghost.status_code == 400
    assert known.json() == ghost.json()
    assert await fetch_scalar(api_app, "SELECT attempts FROM email_codes") == 1
    assert await fetch_scalar(api_app, "SELECT failed_attempts FROM email_codes") == 1


async def test_reset_token_of_one_user_cannot_touch_another(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "a1@example.com")
    await make_user(api_app, "b1@example.com")
    token = await reset_token(api, "a1@example.com")
    done = await api.post(
        "/v1/auth/password/reset", json={"reset_token": token, "new_password": NEW_PASSWORD}
    )
    assert done.status_code == 204
    other = await api.post("/v1/auth/login", json={"email": "b1@example.com", "password": PASSWORD})
    assert other.status_code == 200


# ---- signed-in change ---------------------------------------------------------------------------


async def test_change_password_flow_keeps_this_device_only(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "c@example.com")
    device_a = (
        await api.post("/v1/auth/login", json={"email": "c@example.com", "password": PASSWORD})
    ).json()
    device_b = (
        await api.post("/v1/auth/login", json={"email": "c@example.com", "password": PASSWORD})
    ).json()

    wrong = await api.post(
        "/v1/me/password/start",
        json={"current_password": "not the password"},
        headers=bearer(device_a),
    )
    assert wrong.status_code == 403
    assert wrong.json()["code"] == "invalid_password"

    started = await api.post(
        "/v1/me/password/start", json={"current_password": PASSWORD}, headers=bearer(device_a)
    )
    assert started.status_code == 202
    code = FakeMailSender.mailbox().last_code("c@example.com")
    done = await api.post(
        "/v1/me/password/complete",
        json={"code": code, "new_password": NEW_PASSWORD},
        headers=bearer(device_a),
    )
    assert done.status_code == 200
    fresh = done.json()
    assert (await api.get("/v1/me", headers=bearer(fresh))).status_code == 200
    assert (await api.get("/v1/me", headers=bearer(device_a))).status_code == 401
    assert (await api.get("/v1/me", headers=bearer(device_b))).status_code == 401
    assert (
        await api.post("/v1/auth/login", json={"email": "c@example.com", "password": NEW_PASSWORD})
    ).status_code == 200


async def test_change_complete_with_wrong_code_and_requires_auth(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "d@example.com")
    s = (
        await api.post("/v1/auth/login", json={"email": "d@example.com", "password": PASSWORD})
    ).json()
    await api.post("/v1/me/password/start", json={"current_password": PASSWORD}, headers=bearer(s))
    bad = await api.post(
        "/v1/me/password/complete",
        json={"code": WRONG, "new_password": NEW_PASSWORD},
        headers=bearer(s),
    )
    assert bad.status_code == 400
    assert bad.json()["code"] == "code_invalid"
    assert await fetch_scalar(api_app, "SELECT attempts FROM email_codes") == 1
    for path, body in (
        ("/v1/me/password/start", {"current_password": PASSWORD}),
        ("/v1/me/password/complete", {"code": WRONG, "new_password": NEW_PASSWORD}),
        ("/v1/me/password/forgot-start", {}),
        ("/v1/me/password/complete-forgot", {"code": WRONG, "new_password": NEW_PASSWORD}),
    ):
        assert (await api.post(path, json=body)).status_code == 401


async def test_user_b_cannot_use_user_a_change_code(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "ua@example.com")
    await make_user(api_app, "ub@example.com")
    a = (
        await api.post("/v1/auth/login", json={"email": "ua@example.com", "password": PASSWORD})
    ).json()
    b = (
        await api.post("/v1/auth/login", json={"email": "ub@example.com", "password": PASSWORD})
    ).json()
    await api.post("/v1/me/password/start", json={"current_password": PASSWORD}, headers=bearer(a))
    code = FakeMailSender.mailbox().last_code("ua@example.com")
    stolen = await api.post(
        "/v1/me/password/complete",
        json={"code": code, "new_password": NEW_PASSWORD},
        headers=bearer(b),
    )
    assert stolen.status_code == 400
    assert (
        await api.post("/v1/auth/login", json={"email": "ua@example.com", "password": PASSWORD})
    ).status_code == 200


async def test_change_start_cooldown_is_429_for_signed_in_user(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "cd@example.com")
    s = (
        await api.post("/v1/auth/login", json={"email": "cd@example.com", "password": PASSWORD})
    ).json()
    body = {"current_password": PASSWORD}
    assert (
        await api.post("/v1/me/password/start", json=body, headers=bearer(s))
    ).status_code == 202
    second = await api.post("/v1/me/password/start", json=body, headers=bearer(s))
    assert second.status_code == 429
    assert second.json()["code"] == "code_cooldown"
    assert int(second.headers["retry-after"]) >= 1


async def test_forgot_start_and_completeforgot(api: httpx.AsyncClient, api_app: FastAPI) -> None:
    await make_user(api_app, "f@example.com")
    s = (
        await api.post("/v1/auth/login", json={"email": "f@example.com", "password": PASSWORD})
    ).json()
    assert (
        await api.post("/v1/me/password/forgot-start", json={}, headers=bearer(s))
    ).status_code == 202
    code = FakeMailSender.mailbox().last_code("f@example.com")
    done = await api.post(
        "/v1/me/password/complete-forgot",
        json={"code": code, "new_password": NEW_PASSWORD},
        headers=bearer(s),
    )
    assert done.status_code == 200
    assert (await api.get("/v1/me", headers=bearer(s))).status_code == 401
    assert (await api.get("/v1/me", headers=bearer(done.json()))).status_code == 200


async def test_change_password_rate_limited_per_user(clean_db: str) -> None:
    await alembic_upgrade()
    app = create_app(
        make_settings(clean_db, ME_PASSWORD_RATE_LIMIT=2), mail_sender=FakeMailSender()
    )
    async with app.router.lifespan_context(app):
        await make_user(app, "rl@example.com")
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
            s = (
                await c.post(
                    "/v1/auth/login", json={"email": "rl@example.com", "password": PASSWORD}
                )
            ).json()
            wrong = {"current_password": "not the password"}
            for _ in range(2):
                assert (
                    await c.post("/v1/me/password/start", json=wrong, headers=bearer(s))
                ).status_code == 403
            blocked = await c.post("/v1/me/password/start", json=wrong, headers=bearer(s))
            assert blocked.status_code == 429


# ---- admin fallback -----------------------------------------------------------------------------


async def test_admin_fallback_code_flow(
    api: httpx.AsyncClient, api_app: FastAPI, admin: User, admin_h: dict[str, str]
) -> None:
    user = await make_user(api_app, "fb@example.com")
    resp = await api.post(f"/v1/admin/users/{user.id}/password-reset", headers=admin_h)
    assert resp.status_code == 201
    code = resp.json()["code"]
    assert len(code) == 6
    assert resp.json()["expires_at"]
    created_by = await fetch_scalar(api_app, "SELECT created_by FROM email_codes")
    assert created_by == admin.id
    stored = await fetch_scalar(api_app, "SELECT code_hash FROM email_codes")
    assert code not in stored
    assert FakeMailSender.mailbox().sent == []  # nothing is mailed; the admin hands it over

    verified = await api.post(
        "/v1/auth/password/verify", json={"email": "fb@example.com", "code": code}
    )
    assert verified.status_code == 200
    reset = await api.post(
        "/v1/auth/password/reset",
        json={"reset_token": verified.json()["reset_token"], "new_password": NEW_PASSWORD},
    )
    assert reset.status_code == 204
    again = await api.post(
        "/v1/auth/password/verify", json={"email": "fb@example.com", "code": code}
    )
    assert again.status_code == 400


async def test_admin_fallback_authz_and_unknown_user(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: dict[str, str], alice_h: dict[str, str]
) -> None:
    user = await make_user(api_app, "target@example.com")
    url = f"/v1/admin/users/{user.id}/password-reset"
    assert (await api.post(url)).status_code == 401
    assert (await api.post(url, headers=alice_h)).status_code == 403
    missing = await api.post(
        "/v1/admin/users/00000000-0000-0000-0000-000000000000/password-reset", headers=admin_h
    )
    assert missing.status_code == 404
    assert (
        await api.post("/v1/admin/users/nope/password-reset", headers=admin_h)
    ).status_code == 404


async def test_admin_fallback_new_code_replaces_old_and_is_rate_limited(clean_db: str) -> None:
    await alembic_upgrade()
    app = create_app(
        make_settings(clean_db, PASSWORD_RESET_RATE_LIMIT=2), mail_sender=FakeMailSender()
    )
    async with app.router.lifespan_context(app):
        await make_user(app, ADMIN_EMAIL, password=ADMIN_PASSWORD, role=UserRole.ADMIN)
        user = await make_user(app, "t2@example.com")
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
            tok = (
                await c.post(
                    "/v1/auth/login", json={"email": ADMIN_EMAIL, "password": ADMIN_PASSWORD}
                )
            ).json()
            url = f"/v1/admin/users/{user.id}/password-reset"
            first = (await c.post(url, headers=bearer(tok))).json()["code"]
            second = (await c.post(url, headers=bearer(tok))).json()["code"]
            assert first and second
            active = await fetch_scalar(
                app,
                "SELECT count(*) FROM email_codes WHERE consumed_at IS NULL AND revoked_at IS NULL",
            )
            assert active == 1
            revoked = await fetch_scalar(
                app, "SELECT count(*) FROM email_codes WHERE revoked_at IS NOT NULL"
            )
            assert revoked == 1
            assert (await c.post(url, headers=bearer(tok))).status_code == 429


# ---- limits, scoping, cross-purpose ------------------------------------------------------------


async def _login(api: httpx.AsyncClient, email: str, password: str = PASSWORD) -> dict[str, Any]:
    resp = await api.post("/v1/auth/login", json={"email": email, "password": password})
    assert resp.status_code == 200, resp.text
    body: dict[str, Any] = resp.json()
    return body


async def test_forgot_is_rate_limited_per_ip_and_silently_per_address(clean_db: str) -> None:
    async with custom_app(clean_db, CODE_START_IP_RATE_LIMIT=3, CODE_START_EMAIL_RATE_LIMIT=1) as (
        app,
        c,
    ):
        await make_user(app, "fl@example.com")
        first = await forgot(c, "fl@example.com")
        second = await forgot(c, "fl@example.com")  # address bucket spent: same 202, no mail
        assert first.status_code == second.status_code == 202
        assert first.text == second.text
        assert len(FakeMailSender.mailbox().to("fl@example.com")) == 1
        assert (await forgot(c, "other@example.com")).status_code == 202
        blocked = await forgot(c, "third@example.com")
        assert blocked.status_code == 429
        assert int(blocked.headers["retry-after"]) >= 1


async def test_password_verify_is_rate_limited_per_address_and_ip(clean_db: str) -> None:
    async with custom_app(
        clean_db, CODE_VERIFY_EMAIL_RATE_LIMIT=2, CODE_VERIFY_IP_RATE_LIMIT=100
    ) as (_, c):
        body = {"email": "pv@example.com", "code": WRONG}
        for _ in range(2):
            assert (await c.post("/v1/auth/password/verify", json=body)).status_code == 400
        assert (await c.post("/v1/auth/password/verify", json=body)).status_code == 429
        free = {"email": "free@example.com", "code": WRONG}
        assert (await c.post("/v1/auth/password/verify", json=free)).status_code == 400
    async with custom_app(clean_db, CODE_VERIFY_IP_RATE_LIMIT=2) as (_, c):
        for i in range(2):
            body = {"email": f"ip{i}@example.com", "code": WRONG}
            assert (await c.post("/v1/auth/password/verify", json=body)).status_code == 400
        body = {"email": "ip9@example.com", "code": WRONG}
        assert (await c.post("/v1/auth/password/verify", json=body)).status_code == 429


async def test_reset_token_redeem_is_rate_limited_per_ip(clean_db: str) -> None:
    async with custom_app(clean_db, CODE_VERIFY_IP_RATE_LIMIT=2) as (_, c):
        body = {"reset_token": "x" * 40, "new_password": NEW_PASSWORD}
        for _ in range(2):
            assert (await c.post("/v1/auth/password/reset", json=body)).status_code == 400
        assert (await c.post("/v1/auth/password/reset", json=body)).status_code == 429


async def test_reset_revokes_other_outstanding_codes_and_tokens(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    user = await make_user(api_app, "oc@example.com")
    s = await _login(api, "oc@example.com")
    # an outstanding change code and a second reset token alongside the one being used
    await api.post("/v1/me/password/start", json={"current_password": PASSWORD}, headers=bearer(s))
    other_token = await reset_token(api, "oc@example.com")
    used_token = await reset_token_for_second_use(api_app, user.id)
    done = await api.post(
        "/v1/auth/password/reset", json={"reset_token": used_token, "new_password": NEW_PASSWORD}
    )
    assert done.status_code == 204
    again = await api.post(
        "/v1/auth/password/reset", json={"reset_token": other_token, "new_password": NEW_PASSWORD}
    )
    assert again.json()["code"] == "reset_token_invalid"
    active = await fetch_scalar(
        api_app,
        "SELECT count(*) FROM email_codes WHERE consumed_at IS NULL AND revoked_at IS NULL",
    )
    assert active == 0


async def reset_token_for_second_use(app: FastAPI, user_id: Any) -> str:
    """Mint a second valid reset token for the user directly (the first flow holds the slot)."""
    async with app.state.sessionmaker() as session:
        svc = EmailTokenService(session, app.state.settings, app.state.clock)
        raw = await svc.mint(kind=KIND_PASSWORD_RESET, email="oc@example.com", user_id=user_id)
        await session.commit()
    return raw


async def test_change_revokes_other_outstanding_codes(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "ch@example.com")
    s = await _login(api, "ch@example.com")
    await forgot(api, "ch@example.com")  # an outstanding reset code
    await api.post("/v1/me/password/start", json={"current_password": PASSWORD}, headers=bearer(s))
    code = FakeMailSender.mailbox().last_code("ch@example.com")
    done = await api.post(
        "/v1/me/password/complete",
        json={"code": code, "new_password": NEW_PASSWORD},
        headers=bearer(s),
    )
    assert done.status_code == 200
    active = await fetch_scalar(
        api_app,
        "SELECT count(*) FROM email_codes WHERE consumed_at IS NULL AND revoked_at IS NULL",
    )
    assert active == 0


async def test_me_complete_weak_password_and_no_store(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "wk@example.com")
    s = await _login(api, "wk@example.com")
    for start_path, start_body, complete_path in (
        ("/v1/me/password/start", {"current_password": PASSWORD}, "/v1/me/password/complete"),
        ("/v1/me/password/forgot-start", {}, "/v1/me/password/complete-forgot"),
    ):
        assert (await api.post(start_path, json=start_body, headers=bearer(s))).status_code == 202
        code = FakeMailSender.mailbox().last_code("wk@example.com")
        weak = await api.post(
            complete_path, json={"code": code, "new_password": "short"}, headers=bearer(s)
        )
        assert weak.status_code == 422
        assert weak.json()["code"] == "weak_password"
        ok = await api.post(
            complete_path, json={"code": code, "new_password": NEW_PASSWORD}, headers=bearer(s)
        )
        assert ok.status_code == 200
        assert ok.headers["cache-control"] == "no-store"
        s = ok.json()


async def test_codes_do_not_cross_between_change_and_forgot(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "cx@example.com")
    s = await _login(api, "cx@example.com")
    await api.post("/v1/me/password/start", json={"current_password": PASSWORD}, headers=bearer(s))
    change_code = FakeMailSender.mailbox().last_code("cx@example.com")
    bad = await api.post(
        "/v1/me/password/complete-forgot",
        json={"code": change_code, "new_password": NEW_PASSWORD},
        headers=bearer(s),
    )
    assert bad.status_code == 400

    await api.post("/v1/me/password/forgot-start", json={}, headers=bearer(s))
    reset_code = FakeMailSender.mailbox().last_code("cx@example.com")
    bad = await api.post(
        "/v1/me/password/complete",
        json={"code": reset_code, "new_password": NEW_PASSWORD},
        headers=bearer(s),
    )
    assert bad.status_code == 400


async def test_failure_lock_is_scoped_per_purpose(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock
) -> None:
    """Public guessing against the reset code must not lock the signed-in change code."""
    await make_user(api_app, "sc@example.com")
    s = await _login(api, "sc@example.com")
    for _ in range(4):
        await forgot(api, "sc@example.com")
        code = FakeMailSender.mailbox().last_code("sc@example.com")
        for _ in range(5):
            await api.post(
                "/v1/auth/password/verify",
                json={"email": "sc@example.com", "code": wrong_for(code)},
            )
        clock.advance(seconds=61)
    await api.post("/v1/me/password/start", json={"current_password": PASSWORD}, headers=bearer(s))
    change_code = FakeMailSender.mailbox().last_code("sc@example.com")
    ok = await api.post(
        "/v1/me/password/complete",
        json={"code": change_code, "new_password": NEW_PASSWORD},
        headers=bearer(s),
    )
    assert ok.status_code == 200


async def test_me_start_and_complete_use_separate_buckets(clean_db: str) -> None:
    async with custom_app(clean_db, ME_PASSWORD_RATE_LIMIT=2) as (app, c):
        await make_user(app, "bk@example.com")
        s = await _login(c, "bk@example.com")
        wrong = {"current_password": "not the password"}
        for _ in range(2):
            assert (
                await c.post("/v1/me/password/start", json=wrong, headers=bearer(s))
            ).status_code == 403
        assert (
            await c.post("/v1/me/password/start", json=wrong, headers=bearer(s))
        ).status_code == 429
        # completing is a different bucket: still answered (wrong code, not throttled)
        resp = await c.post(
            "/v1/me/password/complete",
            json={"code": WRONG, "new_password": NEW_PASSWORD},
            headers=bearer(s),
        )
        assert resp.status_code == 400


async def test_public_forgot_does_not_replace_an_admin_issued_code(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: dict[str, str]
) -> None:
    user = await make_user(api_app, "ac@example.com")
    issued = await api.post(f"/v1/admin/users/{user.id}/password-reset", headers=admin_h)
    code = issued.json()["code"]
    resp = await forgot(api, "ac@example.com")
    assert resp.status_code == 202
    assert FakeMailSender.mailbox().to("ac@example.com") == []
    verified = await api.post(
        "/v1/auth/password/verify", json={"email": "ac@example.com", "code": code}
    )
    assert verified.status_code == 200


async def test_admin_fallback_target_rules(
    api: httpx.AsyncClient, api_app: FastAPI, admin: User, admin_h: dict[str, str]
) -> None:
    other_admin = await make_user(api_app, "root2@example.com", role=UserRole.ADMIN)
    forbidden = await api.post(f"/v1/admin/users/{other_admin.id}/password-reset", headers=admin_h)
    assert forbidden.status_code == 403
    assert forbidden.json()["code"] == "forbidden"
    own = await api.post(f"/v1/admin/users/{admin.id}/password-reset", headers=admin_h)
    assert own.status_code == 201
    assert own.headers["cache-control"] == "no-store"

    off = await make_user(api_app, "off2@example.com")
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text("UPDATE users SET status = 'disabled' WHERE email = 'off2@example.com'")
        )
    disabled = await api.post(f"/v1/admin/users/{off.id}/password-reset", headers=admin_h)
    assert disabled.status_code == 409
    assert disabled.json()["code"] == "user_disabled"
    before = await count_rows(api_app, "email_codes")
    assert before == 1  # only the admin's own code was issued


async def test_reset_and_verify_responses_are_not_cacheable(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "nc2@example.com")
    await forgot(api, "nc2@example.com")
    code = FakeMailSender.mailbox().last_code("nc2@example.com")
    verified = await api.post(
        "/v1/auth/password/verify", json={"email": "nc2@example.com", "code": code}
    )
    assert verified.headers["cache-control"] == "no-store"


async def test_prod_config_validators() -> None:
    from pydantic import ValidationError

    good = {
        "ENV": "prod",
        "JWT_SECRET": "j" * 40,
        "EMAIL_CODE_PEPPER": "p" * 40,
        "MAIL_ENABLED": True,
        "SMTP_HOST": "smtp.example.com",
        "OFF_ENABLED": False,
        "ACCOUNT_DELETION_LEDGER_DIR": Path(tempfile.gettempdir()),
    }
    from app.core.config import Settings

    Settings(**good)  # type: ignore[arg-type]
    for broken in (
        {"EMAIL_CODE_PEPPER": "short"},
        {"EMAIL_CODE_PEPPER": "j" * 40},  # equals JWT_SECRET
        {"MAIL_ENABLED": False},
        {"SMTP_HOST": ""},
    ):
        with pytest.raises(ValidationError):
            Settings(**{**good, **broken})  # type: ignore[arg-type]
    # mail without a pepper is refused in every environment
    with pytest.raises(ValidationError):
        Settings(ENV="dev", JWT_SECRET="j" * 40, MAIL_ENABLED=True, EMAIL_CODE_PEPPER="")  # type: ignore[arg-type]
