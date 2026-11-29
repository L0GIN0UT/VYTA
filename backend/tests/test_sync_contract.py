"""The shared client/server wire contract: contracts/sync/push-golden.json.

The fixture is owned by the client side (its encoders must produce exactly this JSON); the server
must accept every op in it.
"""

import json
import os
from pathlib import Path
from typing import Any

import httpx
import pytest
from fastapi import FastAPI

from tests.helpers import fetch_all
from tests.sync_support import JSON, pull_all, push

FIXTURE = Path(__file__).resolve().parents[2] / "contracts" / "sync" / "push-golden.json"

Headers = dict[str, str]


def _load() -> list[JSON]:
    if not FIXTURE.is_file():
        pytest.fail(f"contract fixture is missing: {FIXTURE} (owned by the client side)")
    ops: list[JSON] = json.loads(FIXTURE.read_text(encoding="utf-8"))["ops"]
    return ops


async def test_every_golden_op_is_applied(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    ops = _load()
    resp = await push(api, alice_h, ops)
    assert resp.status_code == 200, resp.text
    results = resp.json()["results"]
    assert [r["op_id"] for r in results] == [o["op_id"] for o in ops]
    assert [(r["status"], r.get("code"), r.get("detail")) for r in results] == [
        ("applied", None, None)
    ] * len(ops)

    # Replaying the whole fixture is a no-op returning the same results.
    assert (await push(api, alice_h, ops)).json()["results"] == results

    entities = {o["entity"] for o in ops}
    pulled = {c["entity"] for c in await pull_all(api, alice_h)}
    assert pulled == entities


async def test_golden_food_is_stored_as_a_pending_user_food(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    ops = _load()
    foods: list[Any] = [o for o in ops if o["entity"] == "food"]
    assert any(o["payload"].get("source") == "admin" for o in foods), "fixture lost its trap"
    await push(api, alice_h, ops)
    rows = await fetch_all(api_app, "SELECT source::text, status::text FROM foods")
    assert {tuple(r) for r in rows} == {("user", "pending")}


PULL_FIXTURE = FIXTURE.with_name("pull-golden.json")
UPDATE_GOLDEN_ENV = "VYTA_UPDATE_GOLDEN"
LF = chr(10)


async def test_pull_of_the_golden_push_matches_pull_golden(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    """What the server hands back for the golden push; the client applies this file in its tests.

    Regenerate deliberately with VYTA_UPDATE_GOLDEN=1 when the pull wire format changes.
    """
    resp = await push(api, alice_h, _load())
    assert resp.status_code == 200, resp.text
    changes = sorted(await pull_all(api, alice_h), key=lambda c: (c["entity"], c["entity_id"]))
    rendered = json.dumps({"changes": changes}, indent=2, ensure_ascii=False) + LF
    if os.environ.get(UPDATE_GOLDEN_ENV) == "1":
        PULL_FIXTURE.write_text(rendered, encoding="utf-8", newline=LF)
    if not PULL_FIXTURE.is_file():
        pytest.fail(f"{PULL_FIXTURE} is missing; generate it with {UPDATE_GOLDEN_ENV}=1")
    expected = json.loads(PULL_FIXTURE.read_text(encoding="utf-8"))
    assert {"changes": changes} == expected, (
        f"server pull output changed; if intended, regenerate with {UPDATE_GOLDEN_ENV}=1"
    )
