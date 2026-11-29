import base64
import json

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text

from app.main import create_app
from tests.conftest import make_settings
from tests.helpers import PASSWORD, make_user
from tests.sync_support import (
    entry,
    entry_op,
    food,
    food_op,
    pull,
    pull_all,
    push,
    push_ok,
)

Headers = dict[str, str]


def cursor_seq(cursor: str) -> int:
    padded = cursor + "=" * (-len(cursor) % 4)
    return int(json.loads(base64.urlsafe_b64decode(padded))["seq"])


def forge_cursor(seq: int) -> str:
    raw = json.dumps({"v": 1, "seq": seq}, separators=(",", ":")).encode()
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


async def test_empty_pull_for_a_new_user(api: httpx.AsyncClient, alice_h: Headers) -> None:
    resp = await pull(api, alice_h)
    assert resp.status_code == 200
    body = resp.json()
    assert body["changes"] == []
    assert body["has_more"] is False
    assert cursor_seq(body["next_cursor"]) == 0


async def test_paging_returns_every_change_once_in_seq_order(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    entries = [entry() for _ in range(20)]
    await push_ok(api, alice_h, *[entry_op(e) for e in entries])
    seen: list[str] = []
    cursor: str | None = None
    cursors: list[int] = []
    pages = 0
    while True:
        resp = await pull(api, alice_h, cursor, limit=7)
        body = resp.json()
        pages += 1
        seen.extend(c["entity_id"] for c in body["changes"])
        cursors.append(cursor_seq(body["next_cursor"]))
        cursor = body["next_cursor"]
        assert len(body["changes"]) <= 7
        if not body["has_more"]:
            break
    assert pages == 3
    assert seen == [e["id"] for e in entries]
    assert cursors == sorted(cursors) and len(set(cursors)) == len(cursors)
    # Empty page after the end: cursor is echoed back unchanged.
    again = (await pull(api, alice_h, cursor)).json()
    assert again["changes"] == [] and again["next_cursor"] == cursor


async def test_exact_page_boundary_reports_no_more(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, *[entry_op(entry()) for _ in range(4)])
    body = (await pull(api, alice_h, limit=4)).json()
    assert len(body["changes"]) == 4
    assert body["has_more"] is False


async def test_default_limit_and_bounds(api: httpx.AsyncClient, alice_h: Headers) -> None:
    for bad in (0, 501, -1):
        resp = await pull(api, alice_h, limit=bad)
        assert resp.status_code == 422, bad
        assert resp.json()["code"] == "validation_error"
    assert (await pull(api, alice_h, limit=500)).status_code == 200
    assert (await pull(api, alice_h, limit=1)).status_code == 200


@pytest.mark.parametrize(
    "cursor",
    ["!!!", "bm90LWpzb24", forge_cursor(1)[:-3], base64.urlsafe_b64encode(b"{}").decode()],
)
async def test_malformed_cursor_is_422_invalid_cursor(
    api: httpx.AsyncClient, alice_h: Headers, cursor: str
) -> None:
    resp = await pull(api, alice_h, cursor)
    assert resp.status_code == 422
    assert resp.json()["code"] == "invalid_cursor"


async def test_bad_cursor_content_is_invalid(api: httpx.AsyncClient, alice_h: Headers) -> None:
    for payload in ({"v": 2, "seq": 1}, {"v": 1, "seq": -1}, {"v": 1, "seq": "x"}, {"v": 1}):
        raw = base64.urlsafe_b64encode(json.dumps(payload).encode()).decode().rstrip("=")
        resp = await pull(api, alice_h, raw)
        assert resp.status_code == 422, payload
        assert resp.json()["code"] == "invalid_cursor"


async def test_cursor_beyond_last_seq_is_409_cursor_reset(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    resp = await pull(api, alice_h, forge_cursor(5))
    assert resp.status_code == 409
    assert resp.json()["code"] == "cursor_reset"
    await push_ok(api, alice_h, entry_op(entry()))
    assert (await pull(api, alice_h, forge_cursor(1))).status_code == 200
    assert (await pull(api, alice_h, forge_cursor(2))).status_code == 409


async def test_pull_returns_only_the_users_own_foods_not_the_catalog(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text(
                "INSERT INTO foods (id, name, kcal, protein, fat, carbs, source, status, "
                "created_at, updated_at) VALUES (gen_random_uuid(), 'Catalog', 1, 0, 0, 0, "
                "'off', 'approved', 1, 1)"
            )
        )
    mine = food()
    await push_ok(api, alice_h, food_op(mine))
    changes = await pull_all(api, alice_h)
    assert [(c["entity"], c["entity_id"]) for c in changes] == [("food", mine["id"])]


async def test_push_rate_limit_returns_429_with_retry_after(
    clean_db: str, api_app: FastAPI
) -> None:
    limited = create_app(make_settings(clean_db, SYNC_PUSH_RATE_LIMIT=2, SYNC_PULL_RATE_LIMIT=2))
    async with limited.router.lifespan_context(limited):
        await make_user(limited, "rl@example.com")
        transport = httpx.ASGITransport(app=limited)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
            login = await c.post(
                "/v1/auth/login", json={"email": "rl@example.com", "password": PASSWORD}
            )
            h = {"Authorization": f"Bearer {login.json()['access_token']}"}
            for _ in range(2):
                assert (await push(c, h, [entry_op(entry())])).status_code == 200
            blocked = await push(c, h, [entry_op(entry())])
            assert blocked.status_code == 429
            assert blocked.json()["code"] == "rate_limited"
            assert int(blocked.headers["Retry-After"]) >= 1
            for _ in range(2):
                assert (await pull(c, h)).status_code == 200
            assert (await pull(c, h)).status_code == 429
