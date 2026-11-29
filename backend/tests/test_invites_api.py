import uuid
from datetime import timedelta

import httpx
from fastapi import FastAPI

from app.core import security
from app.models import User
from tests.conftest import MutableClock
from tests.helpers import bearer, fetch_scalar, make_invite, register


async def test_create_invite_returns_code_once_and_stores_hash(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    admin_h: dict[str, str],
    clock: MutableClock,
) -> None:
    resp = await api.post(
        "/v1/admin/invites", json={"expires_in_days": 3, "note": " for Anna "}, headers=admin_h
    )
    assert resp.status_code == 201
    body = resp.json()
    assert set(body) == {"id", "code", "expires_at", "note"}
    assert body["note"] == "for Anna"
    assert len(body["code"]) == 14
    assert body["expires_at"].startswith(
        (clock.now + timedelta(days=3)).strftime("%Y-%m-%dT%H:%M:%S")
    )

    canonical = security.normalize_invite_code(body["code"])
    assert canonical is not None
    stored = await fetch_scalar(api_app, "SELECT code_hash FROM invites")
    assert stored == security.hash_invite_code(canonical)
    assert body["code"] not in stored
    assert canonical not in stored

    listing = (await api.get("/v1/admin/invites", headers=admin_h)).json()
    assert "code" not in listing["items"][0]
    assert body["code"] not in str(listing)

    # The issued code actually registers a user.
    assert (await register(api, body["code"], "invitee@example.com")).status_code == 201


async def test_create_invite_defaults_and_validation(
    api: httpx.AsyncClient, admin_h: dict[str, str], clock: MutableClock
) -> None:
    default = await api.post("/v1/admin/invites", headers=admin_h)
    assert default.status_code == 201
    assert default.json()["expires_at"].startswith(
        (clock.now + timedelta(days=7)).strftime("%Y-%m-%dT%H:%M:%S")
    )
    for days in (0, 31):
        bad = await api.post("/v1/admin/invites", json={"expires_in_days": days}, headers=admin_h)
        assert bad.status_code == 422
    long_note = await api.post("/v1/admin/invites", json={"note": "x" * 101}, headers=admin_h)
    assert long_note.status_code == 422


async def test_list_statuses_and_used_by_email(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    admin: User,
    admin_h: dict[str, str],
    clock: MutableClock,
) -> None:
    await make_invite(api_app, clock, admin)
    used = await make_invite(api_app, clock, admin)
    await make_invite(api_app, clock, admin, expires_in=timedelta(seconds=-5))
    await make_invite(api_app, clock, admin, revoked=True)
    assert (await register(api, used, "guest@example.com")).status_code == 201

    items = (await api.get("/v1/admin/invites", headers=admin_h)).json()["items"]
    assert sorted(i["status"] for i in items) == ["active", "expired", "revoked", "used"]
    used_item = next(i for i in items if i["status"] == "used")
    assert used_item["used_by_email"] == "guest@example.com"
    assert all(i.get("used_by_email") is None for i in items if i["status"] != "used")


async def test_list_is_newest_first(api: httpx.AsyncClient, admin_h: dict[str, str]) -> None:
    ids = [
        (await api.post("/v1/admin/invites", json={"note": str(n)}, headers=admin_h)).json()["id"]
        for n in range(4)
    ]
    items = (await api.get("/v1/admin/invites", headers=admin_h)).json()["items"]
    assert [i["id"] for i in items] == list(reversed(ids))


async def test_list_cursor_pagination(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    admin: User,
    admin_h: dict[str, str],
    clock: MutableClock,
) -> None:
    for _ in range(5):
        await make_invite(api_app, clock, admin)
    seen: list[str] = []
    cursor: str | None = None
    pages = 0
    while True:
        params: dict[str, str | int] = {"limit": 2}
        if cursor:
            params["cursor"] = cursor
        page = (await api.get("/v1/admin/invites", params=params, headers=admin_h)).json()
        seen += [i["id"] for i in page["items"]]
        pages += 1
        cursor = page["next_cursor"]
        if cursor is None:
            break
    assert pages == 3
    assert len(seen) == len(set(seen)) == 5


async def test_list_limit_and_cursor_validation(
    api: httpx.AsyncClient, admin_h: dict[str, str]
) -> None:
    assert (await api.get("/v1/admin/invites?limit=0", headers=admin_h)).status_code == 422
    assert (await api.get("/v1/admin/invites?limit=101", headers=admin_h)).status_code == 422
    bad = await api.get("/v1/admin/invites?cursor=garbage", headers=admin_h)
    assert bad.status_code == 422
    assert bad.json()["code"] == "invalid_cursor"


async def test_revoke_invite_blocks_registration_and_is_idempotent(
    api: httpx.AsyncClient, admin_h: dict[str, str]
) -> None:
    created = (await api.post("/v1/admin/invites", headers=admin_h)).json()
    first = await api.delete(f"/v1/admin/invites/{created['id']}", headers=admin_h)
    assert first.status_code == 204
    again = await api.delete(f"/v1/admin/invites/{created['id']}", headers=admin_h)
    assert again.status_code == 204
    resp = await register(api, created["code"], "late@example.com")
    assert resp.json()["code"] == "invite_invalid"
    status = (await api.get("/v1/admin/invites", headers=admin_h)).json()["items"][0]["status"]
    assert status == "revoked"


async def test_revoke_unknown_or_malformed_id_is_404(
    api: httpx.AsyncClient, admin_h: dict[str, str]
) -> None:
    for raw in (str(uuid.uuid4()), "not-a-uuid"):
        resp = await api.delete(f"/v1/admin/invites/{raw}", headers=admin_h)
        assert resp.status_code == 404
        assert resp.json()["code"] == "not_found"


async def test_revoke_used_invite_stays_used(
    api: httpx.AsyncClient, admin_h: dict[str, str]
) -> None:
    created = (await api.post("/v1/admin/invites", headers=admin_h)).json()
    await register(api, created["code"], "u@example.com")
    resp = await api.delete(f"/v1/admin/invites/{created['id']}", headers=admin_h)
    assert resp.status_code == 204
    items = (await api.get("/v1/admin/invites", headers=admin_h)).json()["items"]
    assert items[0]["status"] == "used"


async def test_non_admin_forbidden_and_anonymous_unauthorized(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    admin: User,
    clock: MutableClock,
) -> None:
    code = await make_invite(api_app, clock, admin)
    user_session = (await register(api, code, "plain@example.com")).json()
    h = bearer(user_session)
    invite_id = str(uuid.uuid4())
    for method, url in (
        ("POST", "/v1/admin/invites"),
        ("GET", "/v1/admin/invites"),
        ("DELETE", f"/v1/admin/invites/{invite_id}"),
        ("DELETE", "/v1/admin/invites/not-a-uuid"),
    ):
        resp = await api.request(method, url, headers=h)
        assert resp.status_code == 403, (method, url)
        assert resp.json()["code"] == "forbidden"
        anon = await api.request(method, url)
        assert anon.status_code == 401
