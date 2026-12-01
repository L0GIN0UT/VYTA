"""Sync of weigh-ins: one row per user and local day, key = date, tombstones, revival."""

from typing import Any

import httpx
import pytest
from fastapi import FastAPI

from tests.helpers import fetch_all
from tests.sync_support import (
    T0,
    WEIGH_DAY,
    find,
    op,
    op_id_at,
    pull_all,
    push_ok,
    tombstone,
    weight_entry,
    weight_op,
)

Headers = dict[str, str]


async def test_weigh_in_round_trips_through_pull(api: httpx.AsyncClient, alice_h: Headers) -> None:
    w = weight_entry()
    [r] = await push_ok(api, alice_h, weight_op(w))
    assert r["status"] == "applied"
    [change] = await pull_all(api, alice_h)
    assert (change["entity"], change["entity_id"]) == ("weight_entry", WEIGH_DAY)
    assert change["data"] == w  # no null keys, no server-only fields


async def test_replay_returns_the_same_result(api: httpx.AsyncClient, alice_h: Headers) -> None:
    o = weight_op()
    first = await push_ok(api, alice_h, o)
    assert await push_ok(api, alice_h, o) == first
    assert len(await pull_all(api, alice_h)) == 1


async def test_newer_weigh_in_for_the_same_day_replaces_the_older(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, weight_op(weight_entry(weight_kg=82.4)))
    [newer] = await push_ok(
        api, alice_h, weight_op(weight_entry(weight_kg=81.0, updated_at=T0 + 10))
    )
    assert newer["status"] == "applied"
    [stale] = await push_ok(
        api, alice_h, weight_op(weight_entry(weight_kg=99.0, updated_at=T0 + 5))
    )
    assert stale["status"] == "stale"
    assert stale["current"]["data"]["weight_kg"] == 81.0
    rows = await fetch_all(api_app, "SELECT weight_kg FROM weight_entries")
    assert [r[0] for r in rows] == [81.0]


async def test_same_updated_at_is_decided_by_op_id(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, weight_op(weight_entry(weight_kg=70.0), op_id=op_id_at(2)))
    [r] = await push_ok(api, alice_h, weight_op(weight_entry(weight_kg=71.0), op_id=op_id_at(1)))
    assert r["status"] == "stale"


async def test_delete_makes_a_tombstone(api: httpx.AsyncClient, alice_h: Headers) -> None:
    w = weight_entry()
    await push_ok(api, alice_h, weight_op(w))
    [r] = await push_ok(api, alice_h, weight_op(tombstone(w, T0 + 100), op_type="delete"))
    assert r["status"] == "applied"
    data = find(await pull_all(api, alice_h), "weight_entry", WEIGH_DAY)["data"]
    assert data["deleted_at"] == data["updated_at"] == T0 + 100
    assert data["weight_kg"] == w["weight_kg"]


async def test_a_later_weigh_in_revives_a_deleted_day(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    w = weight_entry()
    await push_ok(api, alice_h, weight_op(w), weight_op(tombstone(w, T0 + 100), op_type="delete"))
    [older] = await push_ok(api, alice_h, weight_op({**w, "updated_at": T0 + 50}))
    assert older["status"] == "stale"
    [revive] = await push_ok(
        api, alice_h, weight_op(weight_entry(weight_kg=80.1, updated_at=T0 + 200))
    )
    assert revive["status"] == "applied"
    data = find(await pull_all(api, alice_h), "weight_entry", WEIGH_DAY)["data"]
    assert data["weight_kg"] == 80.1 and "deleted_at" not in data
    assert data["created_at"] == T0  # the first weigh-in's creation time is kept


async def test_future_clock_is_clamped(api: httpx.AsyncClient, alice_h: Headers) -> None:
    far = 4_000_000_000_000
    [r] = await push_ok(api, alice_h, weight_op(weight_entry(updated_at=far)))
    assert r["status"] == "applied" and r["updated_at"] < far


async def test_entity_id_must_be_the_date(api: httpx.AsyncClient, alice_h: Headers) -> None:
    w = weight_entry()
    results = await push_ok(
        api, alice_h, op("weight_entry", "2026-03-11", w), op("weight_entry", "self", w)
    )
    assert [(r["status"], r["code"]) for r in results] == [("rejected", "entity_id_mismatch")] * 2


async def test_delete_op_needs_deleted_at_and_upsert_must_not_have_it(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    w = weight_entry()
    results = await push_ok(
        api, alice_h, weight_op(w, op_type="delete"), weight_op(tombstone(w, T0 + 1))
    )
    assert [(r["status"], r["detail"]) for r in results] == [("rejected", "deleted_at")] * 2


BAD_WEIGHTS: list[tuple[str, Any]] = [
    ("weight_kg", 29.9),
    ("weight_kg", 300.1),
    ("weight_kg", 0),
    ("weight_kg", -80.0),
    ("weight_kg", "80"),
    ("weight_kg", None),
    ("date", "1999-12-31"),
    ("date", "2999-01-01"),
    ("date", "not-a-date"),
    ("created_at", -1),
    ("created_at", T0 + 1),  # updated_at < created_at
    ("updated_at", -1),
]


@pytest.mark.parametrize(("field", "value"), BAD_WEIGHTS)
async def test_invalid_weigh_in_is_rejected_and_stores_nothing(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, field: str, value: Any
) -> None:
    payload = weight_entry()
    payload[field] = value
    [r] = await push_ok(api, alice_h, op("weight_entry", WEIGH_DAY, payload))
    assert r["status"] == "rejected"
    assert r["code"] in {"validation_error", "entity_id_mismatch"}
    assert await fetch_all(api_app, "SELECT 1 FROM weight_entries") == []


@pytest.mark.parametrize("kg", [30.0, 300.0, 82.35])
async def test_boundary_weights_are_accepted(
    api: httpx.AsyncClient, alice_h: Headers, kg: float
) -> None:
    [r] = await push_ok(api, alice_h, weight_op(weight_entry(weight_kg=kg)))
    assert r["status"] == "applied"


async def test_weigh_ins_of_different_days_are_separate_rows(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    await push_ok(
        api,
        alice_h,
        weight_op(weight_entry("2026-03-09", weight_kg=82.9)),
        weight_op(weight_entry("2026-03-10", weight_kg=82.4)),
    )
    days = [c["entity_id"] for c in await pull_all(api, alice_h)]
    assert days == ["2026-03-09", "2026-03-10"]


async def test_other_user_cannot_see_or_touch_my_weigh_in(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    await push_ok(api, alice_h, weight_op(weight_entry(weight_kg=82.4)))
    before = await pull_all(api, alice_h)
    assert await pull_all(api, bob_h) == []

    newer = weight_entry(weight_kg=50.0, updated_at=T0 + 1_000)
    await push_ok(
        api, bob_h, weight_op(newer), weight_op(tombstone(newer, T0 + 2_000), op_type="delete")
    )
    assert await pull_all(api, alice_h) == before  # Bob wrote only into his own space
    [bobs] = await pull_all(api, bob_h)
    assert bobs["data"]["deleted_at"] == T0 + 2_000
