import base64
import json

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text

from app.main import create_app
from app.services.sync.epoch import bump_sync_epoch
from tests.conftest import make_settings
from tests.sync_support import entry, entry_op, pull, push_ok

Headers = dict[str, str]


def raw_cursor(payload: dict[str, int]) -> str:
    raw = json.dumps(payload, separators=(",", ":")).encode()
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


def decode(cursor: str) -> dict[str, int]:
    padded = cursor + "=" * (-len(cursor) % 4)
    decoded: dict[str, int] = json.loads(base64.urlsafe_b64decode(padded))
    return decoded


async def bump(app: FastAPI) -> int:
    async with app.state.sessionmaker() as session:
        epoch = await bump_sync_epoch(session)
        await session.commit()
    return epoch


async def test_cursor_v2_carries_the_epoch(api: httpx.AsyncClient, alice_h: Headers) -> None:
    body = (await pull(api, alice_h)).json()
    assert decode(body["next_cursor"]) == {"v": 2, "seq": 0, "e": 1}


async def test_v1_cursor_is_accepted_in_epoch_one(api: httpx.AsyncClient, alice_h: Headers) -> None:
    await push_ok(api, alice_h, entry_op(entry()))
    resp = await pull(api, alice_h, raw_cursor({"v": 1, "seq": 0}))
    assert resp.status_code == 200
    assert len(resp.json()["changes"]) == 1
    assert decode(resp.json()["next_cursor"])["v"] == 2


async def test_old_cursors_reset_after_the_epoch_is_bumped(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, entry_op(entry()))
    v2 = (await pull(api, alice_h)).json()["next_cursor"]
    epoch = await bump(api_app)
    assert epoch > 1
    for stale in (v2, raw_cursor({"v": 1, "seq": 0}), raw_cursor({"v": 2, "seq": 0, "e": 1})):
        resp = await pull(api, alice_h, stale)
        assert resp.status_code == 409
        assert resp.json()["code"] == "cursor_reset"
        assert resp.json()["reason"] == "epoch_changed"
    fresh = await pull(api, alice_h)
    assert fresh.status_code == 200
    assert len(fresh.json()["changes"]) == 1
    assert decode(fresh.json()["next_cursor"])["e"] == epoch
    again = await pull(api, alice_h, fresh.json()["next_cursor"])
    assert again.status_code == 200


async def test_epoch_mismatch_wins_over_the_ahead_check(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    await bump(api_app)
    resp = await pull(api, alice_h, raw_cursor({"v": 2, "seq": 999, "e": 1}))
    assert resp.json()["reason"] == "epoch_changed"


async def test_cursor_from_a_future_epoch_is_reset(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    resp = await pull(api, alice_h, raw_cursor({"v": 2, "seq": 0, "e": 7}))
    assert resp.status_code == 409
    assert resp.json()["reason"] == "epoch_changed"


@pytest.mark.parametrize(
    "payload",
    [
        {"v": 2, "seq": 0},
        {"v": 2, "seq": 0, "e": 0},
        {"v": 2, "seq": -1, "e": 1},
        {"v": 1, "seq": 0, "e": 1},
        {"v": 3, "seq": 0, "e": 1},
    ],
)
async def test_malformed_cursors_are_422(
    api: httpx.AsyncClient, alice_h: Headers, payload: dict[str, int]
) -> None:
    resp = await pull(api, alice_h, raw_cursor(payload))
    assert resp.status_code == 422
    assert resp.json()["code"] == "invalid_cursor"


async def test_ahead_cursor_in_the_same_epoch_is_reset(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    resp = await pull(api, alice_h, raw_cursor({"v": 2, "seq": 50, "e": 1}))
    assert resp.status_code == 409
    assert resp.json()["reason"] == "ahead"


async def test_pull_fails_closed_without_server_state(api_app: FastAPI, alice_h: Headers) -> None:
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text("DELETE FROM server_state"))
    transport = httpx.ASGITransport(app=api_app, raise_app_exceptions=False)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        resp = await pull(client, alice_h)
    assert resp.status_code == 500


async def test_other_process_sees_the_bumped_epoch(
    api_app: FastAPI, clean_db: str, alice_h: Headers
) -> None:
    epoch = await bump(api_app)
    other = create_app(make_settings(clean_db))
    async with other.router.lifespan_context(other):
        transport = httpx.ASGITransport(app=other)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
            body = (await pull(client, alice_h)).json()
    assert decode(body["next_cursor"])["e"] == epoch


async def test_epoch_stays_monotonic_when_an_older_dump_is_restored(api_app: FastAPI) -> None:
    first = await bump(api_app)
    second = await bump(api_app)
    assert second > first
    # Restoring an older dump brings its old epoch back; the next bump must still exceed
    # every epoch that was ever issued in between.
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text("UPDATE server_state SET sync_epoch = 1"))
    third = await bump(api_app)
    assert third > second


def test_deeply_nested_cursor_is_invalid_not_a_crash() -> None:
    from app.core.errors import InvalidCursor
    from app.services.sync.pull import decode_cursor

    nested = base64.urlsafe_b64encode(b"[" * 200_000).decode().rstrip("=")
    with pytest.raises(InvalidCursor):
        decode_cursor(nested)
