"""Admin user management: listing, details, disable/enable, guards and races."""

import asyncio
import uuid
from datetime import timedelta

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text

from app.core.errors import Forbidden
from app.models import User, UserRole
from app.services.admin.users import AdminUserService
from tests.conftest import ADMIN_EMAIL, ADMIN_PASSWORD, MutableClock
from tests.helpers import JSON, PASSWORD, bearer, fetch_scalar, make_user, refresh

H = dict[str, str]


async def login(api: httpx.AsyncClient, email: str, password: str = PASSWORD) -> JSON:
    resp = await api.post("/v1/auth/login", json={"email": email, "password": password})
    assert resp.status_code == 200, resp.text
    body: JSON = resp.json()
    return body


async def emails(api: httpx.AsyncClient, h: H, query: str = "") -> list[str]:
    resp = await api.get(f"/v1/admin/users{query}", headers=h)
    assert resp.status_code == 200, resp.text
    return [i["email"] for i in resp.json()["items"]]


async def test_list_is_newest_first_with_filters_and_search(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    anna = await make_user(api_app, "anna.k@example.com")
    await make_user(api_app, "boris@example.com")
    await make_user(api_app, "100%_x@example.com")
    await make_user(api_app, "100abx@example.com")
    resp = await api.post(f"/v1/admin/users/{anna.id}/disable", headers=admin_h)
    assert resp.status_code == 200

    everyone = await emails(api, admin_h)
    assert everyone == [
        "100abx@example.com",
        "100%_x@example.com",
        "boris@example.com",
        "anna.k@example.com",
        ADMIN_EMAIL,
    ]
    assert await emails(api, admin_h, "?status=disabled") == ["anna.k@example.com"]
    assert len(await emails(api, admin_h, "?status=active")) == 4
    assert await emails(api, admin_h, "?q=ANNA") == ["anna.k@example.com"]  # case-insensitive
    # LIKE metacharacters are literal: "%_" matches only the address that contains them.
    assert await emails(api, admin_h, "?q=%25_") == ["100%_x@example.com"]
    assert await emails(api, admin_h, "?q=_") == ["100%_x@example.com"]
    assert (await api.get("/v1/admin/users?q=" + "a" * 65, headers=admin_h)).status_code == 422
    assert (await api.get("/v1/admin/users?status=bogus", headers=admin_h)).status_code == 422


async def test_list_pagination_has_no_duplicates(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    for n in range(6):
        await make_user(api_app, f"u{n}@example.com")
    seen: list[str] = []
    cursor: str | None = None
    for _ in range(10):
        params = {"limit": "2", **({"cursor": cursor} if cursor else {})}
        body = (await api.get("/v1/admin/users", params=params, headers=admin_h)).json()
        seen += [i["id"] for i in body["items"]]
        cursor = body["next_cursor"]
        if cursor is None:
            break
    assert len(seen) == len(set(seen)) == 7
    for bad in ("limit=0", "limit=101", "cursor=%21%21", "cursor=dGVzdA"):
        assert (await api.get(f"/v1/admin/users?{bad}", headers=admin_h)).status_code == 422


async def test_list_exposes_no_secrets(api: httpx.AsyncClient, admin_h: H) -> None:
    item = (await api.get("/v1/admin/users", headers=admin_h)).json()["items"][0]
    assert set(item) == {"id", "email", "role", "status", "created_at"}


async def test_details_show_activity_and_sessions(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H, clock: MutableClock
) -> None:
    user = await make_user(api_app, "active@example.com")
    never = (await api.get(f"/v1/admin/users/{user.id}", headers=admin_h)).json()
    assert (never["last_active_at"], never["active_sessions"]) == (None, 0)

    await login(api, user.email)
    await login(api, user.email)
    detail = (await api.get(f"/v1/admin/users/{user.id}", headers=admin_h)).json()
    assert detail["active_sessions"] == 2
    assert detail["last_active_at"] is not None
    assert set(detail) == {
        "id", "email", "role", "status", "created_at", "last_active_at", "active_sessions"
    }  # fmt: skip

    # Refresh tokens expire after their TTL: they stop counting as active.
    later = AdminUserService(
        api_app.state.sessionmaker, lambda: clock.now + timedelta(days=40), 5000
    )
    assert (await later.get(user.id)).active_sessions == 0


@pytest.mark.parametrize("raw", [str(uuid.uuid4()), "not-a-uuid"])
async def test_unknown_or_malformed_user_ids_are_404(
    api: httpx.AsyncClient, admin_h: H, raw: str
) -> None:
    for method, suffix in (("GET", ""), ("POST", "/disable"), ("POST", "/enable")):
        resp = await api.request(method, f"/v1/admin/users/{raw}{suffix}", headers=admin_h)
        assert resp.status_code == 404, (method, suffix)


async def test_disable_cuts_access_refresh_and_login_and_enable_restores_login(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    user = await make_user(api_app, "victim@example.com")
    session = await login(api, user.email)
    other = await login(api, user.email)
    assert (await api.get("/v1/me", headers=bearer(session))).status_code == 200

    resp = await api.post(f"/v1/admin/users/{user.id}/disable", headers=admin_h)
    assert resp.status_code == 200
    body = resp.json()
    assert (body["status"], body["active_sessions"]) == ("disabled", 0)

    assert (await api.get("/v1/me", headers=bearer(session))).status_code == 401
    for tokens in (session, other):
        assert (await refresh(api, tokens["refresh_token"])).status_code == 401
    denied = await api.post("/v1/auth/login", json={"email": user.email, "password": PASSWORD})
    assert (denied.status_code, denied.json()["code"]) == (403, "account_disabled")

    repeat = await api.post(f"/v1/admin/users/{user.id}/disable", headers=admin_h)
    assert repeat.status_code == 200  # idempotent

    enabled = await api.post(f"/v1/admin/users/{user.id}/enable", headers=admin_h)
    assert (enabled.status_code, enabled.json()["status"]) == (200, "active")
    assert (await api.post(f"/v1/admin/users/{user.id}/enable", headers=admin_h)).status_code == 200
    # Old tokens stay dead; a fresh login works.
    assert (await api.get("/v1/me", headers=bearer(session))).status_code == 401
    await login(api, user.email)


async def test_disable_bumps_session_version_only_once_for_a_repeat(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    user = await make_user(api_app, "ver@example.com")
    for _ in range(2):
        await api.post(f"/v1/admin/users/{user.id}/disable", headers=admin_h)
    version = await fetch_scalar(
        api_app,
        f"SELECT session_version FROM users WHERE id = '{user.id}'",  # noqa: S608
    )
    assert version == 1


async def test_an_admin_cannot_disable_or_enable_themselves(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H, admin: User
) -> None:
    for action in ("disable", "enable"):
        resp = await api.post(f"/v1/admin/users/{admin.id}/{action}", headers=admin_h)
        assert (resp.status_code, resp.json()["code"]) == (409, "cannot_modify_self")
    assert (await api.get("/v1/admin/users", headers=admin_h)).status_code == 200


async def test_an_admin_can_disable_another_admin_who_then_loses_access(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    second = await make_user(api_app, "second-admin@example.com", role=UserRole.ADMIN)
    second_h = bearer(await login(api, second.email))
    assert (await api.get("/v1/admin/users", headers=second_h)).status_code == 200
    resp = await api.post(f"/v1/admin/users/{second.id}/disable", headers=admin_h)
    assert resp.status_code == 200
    assert (await api.get("/v1/admin/users", headers=second_h)).status_code == 401


async def test_an_actor_who_lost_admin_rights_in_flight_is_refused(
    api_app: FastAPI, admin: User
) -> None:
    """Demoted or disabled between `require_admin` and the transaction: the service re-checks
    the actor under lock, so the action is refused and nothing changes (this also keeps the last
    active admin from being disabled by a stale actor)."""
    target = await make_user(api_app, "only-admin@example.com", role=UserRole.ADMIN)
    service = AdminUserService(api_app.state.sessionmaker, api_app.state.clock, 5000)
    for change in ("UPDATE users SET role = 'user'", "UPDATE users SET status = 'disabled'"):
        async with api_app.state.engine.begin() as conn:
            await conn.execute(text(f"{change} WHERE id = '{admin.id}'"))
        with pytest.raises(Forbidden):
            await service.disable(admin.id, target.id)
        with pytest.raises(Forbidden):
            await service.enable(admin.id, target.id)
        async with api_app.state.engine.begin() as conn:
            await conn.execute(
                text(f"UPDATE users SET role = 'admin', status = 'active' WHERE id = '{admin.id}'")  # noqa: S608
            )
    status = await fetch_scalar(api_app, f"SELECT status::text FROM users WHERE id = '{target.id}'")  # noqa: S608
    assert status == "active"


async def test_disable_and_enable_have_a_tighter_rate_limit(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    user = await make_user(api_app, "flapping@example.com")
    limit = api_app.state.settings.ADMIN_STATUS_CHANGE_RATE_LIMIT
    codes = [
        (await api.post(f"/v1/admin/users/{user.id}/disable", headers=admin_h)).status_code
        for _ in range(limit + 1)
    ]
    assert codes[:limit] == [200] * limit
    assert codes[limit] == 429
    # Reads use the general bucket and are not blocked by the exhausted one.
    assert (await api.get("/v1/admin/users", headers=admin_h)).status_code == 200


async def test_two_admins_disabling_each_other_leave_exactly_one_active(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H, admin: User
) -> None:
    other = await make_user(api_app, "other-admin@example.com", role=UserRole.ADMIN)
    for _ in range(5):
        async with api_app.state.engine.begin() as conn:
            await conn.execute(text("UPDATE users SET status = 'active'"))
        # Fresh tokens each round: a disable bumps session_version and kills the old ones.
        admin_h = bearer(await login(api, ADMIN_EMAIL, ADMIN_PASSWORD))
        other_h = bearer(await login(api, other.email))
        results = await asyncio.gather(
            api.post(f"/v1/admin/users/{other.id}/disable", headers=admin_h),
            api.post(f"/v1/admin/users/{admin.id}/disable", headers=other_h),
        )
        active = await fetch_scalar(
            api_app, "SELECT count(*) FROM users WHERE role = 'admin' AND status = 'active'"
        )
        # One request wins; the other queues behind it, finds its actor disabled and is refused
        # (never a deadlock-induced 503).
        assert active == 1
        assert sorted(r.status_code for r in results) == [200, 403], [r.text for r in results]


async def test_disable_races_with_login_and_leaves_no_usable_session(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    for n in range(5):
        user = await make_user(api_app, f"race{n}@example.com")
        logins, disabled = await asyncio.gather(
            api.post("/v1/auth/login", json={"email": user.email, "password": PASSWORD}),
            api.post(f"/v1/admin/users/{user.id}/disable", headers=admin_h),
        )
        assert disabled.status_code == 200
        assert logins.status_code in {200, 403, 401}
        if logins.status_code == 200:
            assert (await api.get("/v1/me", headers=bearer(logins.json()))).status_code == 401
            assert (await refresh(api, logins.json()["refresh_token"])).status_code == 401
