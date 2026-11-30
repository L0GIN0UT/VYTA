"""Sync of the profile (singleton) and goal plans (keyed by valid_from)."""

from typing import Any

import httpx
import pytest
from fastapi import FastAPI

from tests.helpers import fetch_all
from tests.sync_support import (
    JSON,
    PLAN_DAY,
    T0,
    find,
    goal_plan,
    goal_plan_op,
    new_id,
    op,
    op_id_at,
    profile,
    profile_op,
    pull_all,
    push,
    push_ok,
    tombstone,
)

Headers = dict[str, str]


async def test_profile_and_plan_round_trip_through_pull(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    plan = goal_plan()
    results = await push_ok(api, alice_h, profile_op(), goal_plan_op(plan))
    assert [r["status"] for r in results] == ["applied", "applied"]

    changes = await pull_all(api, alice_h)
    assert [c["entity"] for c in changes] == ["profile", "goal_plan"]
    assert find(changes, "profile", "self")["data"] == profile()
    assert find(changes, "goal_plan", PLAN_DAY)["data"] == plan


async def test_maintain_plan_omits_target_weight_on_the_wire(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    plan = goal_plan(goal_type="maintain", rate_kg_week=0.0, effective_rate_kg_week=0.0)
    del plan["target_weight_kg"]
    await push_ok(api, alice_h, goal_plan_op(plan))
    data = find(await pull_all(api, alice_h), "goal_plan", PLAN_DAY)["data"]
    assert "target_weight_kg" not in data
    assert data["below_floor_confirmed"] is False


async def test_replay_returns_the_same_result(api: httpx.AsyncClient, alice_h: Headers) -> None:
    o = profile_op()
    first = await push_ok(api, alice_h, o)
    assert await push_ok(api, alice_h, o) == first
    assert len(await pull_all(api, alice_h)) == 1


async def test_older_profile_is_stale_and_returns_current(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, profile_op(profile(weight_kg=80.0, updated_at=T0 + 10)))
    [stale] = await push_ok(api, alice_h, profile_op(profile(weight_kg=99.0, updated_at=T0)))
    assert stale["status"] == "stale"
    assert stale["current"]["entity_id"] == "self"
    assert stale["current"]["data"]["weight_kg"] == 80.0
    [newer] = await push_ok(api, alice_h, profile_op(profile(weight_kg=81.0, updated_at=T0 + 20)))
    assert newer["status"] == "applied"
    assert find(await pull_all(api, alice_h), "profile", "self")["data"]["weight_kg"] == 81.0


async def test_same_updated_at_is_decided_by_op_id(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    low, high = op_id_at(1), op_id_at(2)
    await push_ok(api, alice_h, profile_op(profile(weight_kg=70.0), op_id=high))
    [r] = await push_ok(api, alice_h, profile_op(profile(weight_kg=71.0), op_id=low))
    assert r["status"] == "stale"


async def test_two_devices_same_valid_from_different_ids_keep_one_row(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    a = goal_plan(kcal_target=2100, updated_at=T0 + 1)
    b = goal_plan(kcal_target=2300, updated_at=T0 + 2)
    assert a["id"] != b["id"]
    await push_ok(api, alice_h, goal_plan_op(a))
    [r] = await push_ok(api, alice_h, goal_plan_op(b))
    assert r["status"] == "applied"
    rows = await fetch_all(api_app, "SELECT id::text, kcal_target FROM goal_plans")
    assert [tuple(x) for x in rows] == [(b["id"], 2300)]


async def test_future_clock_is_clamped(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    far = 4_000_000_000_000
    [r] = await push_ok(api, alice_h, profile_op(profile(updated_at=far)))
    assert r["status"] == "applied"
    assert r["updated_at"] < far


async def test_delete_is_rejected_for_both_entities(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    plan = goal_plan()
    await push_ok(api, alice_h, profile_op(), goal_plan_op(plan))
    results = await push_ok(
        api,
        alice_h,
        profile_op(tombstone(profile(), T0 + 5), op_type="delete"),
        goal_plan_op(tombstone(plan, T0 + 5), op_type="delete"),
    )
    assert [(r["status"], r["code"], r["detail"]) for r in results] == [
        ("rejected", "validation_error", "op_type")
    ] * 2
    assert len(await pull_all(api, alice_h)) == 2


async def test_entity_id_must_match_the_payload(api: httpx.AsyncClient, alice_h: Headers) -> None:
    plan = goal_plan()
    results = await push_ok(
        api,
        alice_h,
        op("profile", "other", profile()),
        op("goal_plan", "2026-03-02", plan),
        op("goal_plan", plan["id"], plan),
    )
    assert [(r["status"], r["code"]) for r in results] == [("rejected", "entity_id_mismatch")] * 3


BAD_PROFILES: list[tuple[str, Any]] = [
    ("sex", "other"),
    ("age_years", 17),
    ("age_years", 101),
    ("age_years", 30.5),
    ("age_recorded_on", "not-a-date"),
    ("age_recorded_on", "1999-12-31"),
    ("age_recorded_on", "2999-01-01"),
    ("height_cm", 119.9),
    ("height_cm", 230.1),
    ("weight_kg", 29.9),
    ("weight_kg", 300.1),
    ("activity", "extreme"),
    ("updated_at", -1),
]


@pytest.mark.parametrize(("field", "value"), BAD_PROFILES)
async def test_profile_bounds(
    api: httpx.AsyncClient, alice_h: Headers, field: str, value: Any
) -> None:
    [r] = await push_ok(api, alice_h, profile_op(profile(**{field: value})))
    assert (r["status"], r["code"], r["detail"]) == ("rejected", "validation_error", field)
    assert await pull_all(api, alice_h) == []


@pytest.mark.parametrize(
    ("field", "value"), [("height_cm", 120.0), ("height_cm", 230.0), ("age_years", 18)]
)
async def test_profile_bounds_are_inclusive(
    api: httpx.AsyncClient, alice_h: Headers, field: str, value: Any
) -> None:
    [r] = await push_ok(api, alice_h, profile_op(profile(**{field: value})))
    assert r["status"] == "applied"


BAD_PLANS: list[tuple[str, dict[str, Any]]] = [
    ("goal_type", {"goal_type": "bulk"}),
    ("rate_kg_week", {"rate_kg_week": -1.6}),
    ("rate_kg_week", {"goal_type": "gain", "rate_kg_week": 1.1}),
    ("rate_kg_week", {"goal_type": "cut", "rate_kg_week": 0.0}),
    ("rate_kg_week", {"goal_type": "cut", "rate_kg_week": 0.5}),
    ("rate_kg_week", {"goal_type": "gain", "rate_kg_week": -0.5, "target_weight_kg": 90.0}),
    (
        "rate_kg_week",
        {"goal_type": "maintain", "rate_kg_week": 0.1, "target_weight_kg": None},
    ),
    ("effective_rate_kg_week", {"effective_rate_kg_week": 3.1}),
    ("effective_rate_kg_week", {"effective_rate_kg_week": -3.1}),
    ("protein_g_kg", {"protein_g_kg": 0.0}),
    ("protein_g_kg", {"protein_g_kg": 5.1}),
    ("fat_g_kg", {"fat_g_kg": 0.0}),
    ("fat_g_kg", {"fat_g_kg": 5.1}),
    ("bmr", {"bmr": 0.0}),
    ("bmr", {"bmr": 5000.1}),
    ("tdee", {"tdee": 0.0}),
    ("tdee", {"tdee": 12000.1}),
    ("kcal_target", {"kcal_target": 999}),
    ("kcal_target", {"kcal_target": 13501}),
    ("kcal_target", {"kcal_target": 2200.5}),
    ("protein_g", {"protein_g": -1}),
    ("protein_g", {"protein_g": 2001}),
    ("fat_g", {"fat_g": 2001}),
    ("carb_g", {"carb_g": 2001}),
    ("below_floor_confirmed", {"below_floor_confirmed": "false"}),
    ("target_weight_kg", {"target_weight_kg": 29.9}),
    ("target_weight_kg", {"target_weight_kg": 300.1}),
    ("target_weight_kg", {"goal_type": "maintain", "rate_kg_week": 0.0}),
    ("valid_from", {"valid_from": "2026-13-01"}),
    ("valid_from", {"valid_from": "1999-12-31"}),
    ("valid_from", {"valid_from": "2999-01-01"}),
    ("id", {"id": "NOT-A-UUID"}),
    ("updated_at", {"updated_at": T0 - 1}),
]


@pytest.mark.parametrize(("detail", "changes"), BAD_PLANS)
async def test_goal_plan_bounds(
    api: httpx.AsyncClient, alice_h: Headers, detail: str, changes: dict[str, Any]
) -> None:
    payload: JSON = goal_plan(**changes)
    # The envelope key follows a (valid) payload date, so only the payload is under test.
    envelope = PLAN_DAY if "valid_from" not in changes else str(changes["valid_from"])
    [r] = await push_ok(api, alice_h, op("goal_plan", envelope, payload))
    assert (r["status"], r["code"]) == ("rejected", "validation_error")
    assert r["detail"] == detail
    assert await pull_all(api, alice_h) == []


PLAN_EDGES: list[dict[str, Any]] = [
    {"goal_type": "cut", "rate_kg_week": -1.5},
    {"goal_type": "gain", "rate_kg_week": 1.0, "target_weight_kg": 90.0},
    {"goal_type": "maintain", "rate_kg_week": 0.0, "target_weight_kg": None},
    {"kcal_target": 1000},
    {"kcal_target": 13500},
    {"effective_rate_kg_week": 3.0},
    {"effective_rate_kg_week": -3.0},
    {"protein_g_kg": 5.0},
    {"fat_g_kg": 5.0},
    {"bmr": 5000.0},
    {"tdee": 12000.0},
    {"protein_g": 2000},
    {"fat_g": 2000},
    {"carb_g": 2000},
    {"target_weight_kg": 30.0},
    {"target_weight_kg": 300.0},
    {"valid_from": "2000-01-01"},
]


@pytest.mark.parametrize("changes", PLAN_EDGES)
async def test_goal_plan_caps_are_inclusive(
    api: httpx.AsyncClient, alice_h: Headers, changes: dict[str, Any]
) -> None:
    payload = goal_plan(**changes)
    [r] = await push_ok(api, alice_h, op("goal_plan", payload["valid_from"], payload))
    assert r["status"] == "applied", r


async def test_dates_a_little_ahead_are_accepted_and_far_ones_are_not(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    import datetime as dt

    today = dt.datetime.now(dt.UTC).date()
    near = (today + dt.timedelta(days=1)).isoformat()
    far = (today + dt.timedelta(days=4)).isoformat()
    [ok] = await push_ok(api, alice_h, goal_plan_op(goal_plan(valid_from=near)))
    [bad] = await push_ok(api, alice_h, goal_plan_op(goal_plan(valid_from=far)))
    assert ok["status"] == "applied"
    assert (bad["status"], bad["code"], bad["detail"]) == (
        "rejected",
        "validation_error",
        "valid_from",
    )


async def test_a_plan_id_already_used_on_another_day_is_rejected_not_a_500(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    shared = new_id()
    [first] = await push_ok(api, alice_h, goal_plan_op(goal_plan(id=shared)))
    [second] = await push_ok(
        api, alice_h, goal_plan_op(goal_plan(valid_from="2026-03-02", id=shared))
    )

    assert first["status"] == "applied"
    assert (second["status"], second["code"], second["detail"]) == (
        "rejected",
        "validation_error",
        "id",
    )
    assert [c["entity_id"] for c in await pull_all(api, alice_h)] == [PLAN_DAY]


async def test_non_finite_numbers_are_rejected(api: httpx.AsyncClient, alice_h: Headers) -> None:
    raw = (
        '{"ops":[{"op_id":"%s","entity":"profile","entity_id":"self",'
        '"op_type":"upsert","payload":%s}]}'
    )
    body = (
        '{"sex":"male","age_years":30,"age_recorded_on":"2026-03-01","height_cm":NaN,'
        '"weight_kg":80.0,"activity":"light","updated_at":1}'
    )
    resp = await api.post(
        "/v1/sync/push",
        content=(raw % (new_id(), body)).encode(),
        headers={**alice_h, "content-type": "application/json"},
    )
    if resp.status_code == 200:
        [r] = resp.json()["results"]
        assert r["status"] == "rejected"
    else:
        assert resp.status_code == 422
    assert await pull_all(api, alice_h) == []


async def test_db_checks_back_up_the_payload_rules(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, profile_op())
    bad_updates = [
        "UPDATE user_profiles SET height_cm = 119",
        "UPDATE user_profiles SET sex = 'x'",
        "UPDATE user_profiles SET age_years = 17",
    ]
    from sqlalchemy import text
    from sqlalchemy.exc import IntegrityError

    for sql in bad_updates:
        async with api_app.state.engine.connect() as conn:
            with pytest.raises(IntegrityError):
                await conn.execute(text(sql))
            await conn.rollback()


async def test_plan_check_rejects_maintain_with_target(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    from sqlalchemy import text
    from sqlalchemy.exc import IntegrityError

    await push_ok(api, alice_h, goal_plan_op())
    for sql in (
        "UPDATE goal_plans SET goal_type = 'maintain', rate_kg_week = 0",
        "UPDATE goal_plans SET kcal_target = 999",
        "UPDATE goal_plans SET rate_kg_week = 0.5",
    ):
        async with api_app.state.engine.connect() as conn:
            with pytest.raises(IntegrityError):
                await conn.execute(text(sql))
            await conn.rollback()


async def test_user_b_cannot_see_or_change_user_a_profile_and_plans(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    plan = goal_plan()
    await push_ok(api, alice_h, profile_op(), goal_plan_op(plan))
    before = await pull_all(api, alice_h)

    assert await pull_all(api, bob_h) == []
    # Bob writes the same keys with newer clocks: his own rows, Alice's untouched.
    await push_ok(
        api,
        bob_h,
        profile_op(profile(weight_kg=55.0, updated_at=T0 + 100)),
        goal_plan_op(goal_plan(kcal_target=1500, updated_at=T0 + 100)),
    )
    assert await pull_all(api, alice_h) == before
    bobs = await pull_all(api, bob_h)
    assert find(bobs, "profile", "self")["data"]["weight_kg"] == 55.0
    # A stale push by Bob never reveals Alice's row as "current".
    [stale] = await push_ok(api, bob_h, profile_op(profile(weight_kg=60.0, updated_at=T0)))
    assert stale["current"]["data"]["weight_kg"] == 55.0


async def test_golden_style_batch_is_accepted_in_one_push(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    ops = [profile_op(), goal_plan_op(goal_plan("2026-01-01")), goal_plan_op(goal_plan())]
    resp = await push(api, alice_h, ops)
    assert [r["status"] for r in resp.json()["results"]] == ["applied"] * 3
