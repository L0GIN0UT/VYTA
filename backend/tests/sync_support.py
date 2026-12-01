"""Payload builders and HTTP helpers shared by the sync tests.

Payload shapes mirror the client golden test (PayloadGoldenTest.kt), which is the wire contract.
"""

import uuid
from typing import Any

import httpx

from app.core.ids import uuid7

JSON = dict[str, Any]

T0 = 1_764_000_000_000  # a fixed epoch-ms in the past (2025-11-24), never clamped
DAY = "2026-03-10"
PER100: JSON = {"kcal": 370.0, "protein": 13.0, "fat": 7.0, "carbs": 60.0, "fiber": 10.0}
# Tiny on purpose: plausible for any grams a test uses (snapshot bounds scale with grams).
SNAPSHOT: JSON = {"kcal": 1.0, "protein": 0.1, "fat": 0.1, "carbs": 0.2, "fiber": 0.1}


def new_id() -> str:
    return str(uuid7())


def op_id_at(n: int) -> str:
    """Deterministic op ids with a known order (higher n sorts higher)."""
    return str(uuid.UUID(int=(0x7 << 76) | (0b10 << 62) | n))


def op(
    entity: str,
    entity_id: str,
    payload: JSON,
    op_type: str = "upsert",
    op_id: str | None = None,
) -> JSON:
    return {
        "op_id": op_id or new_id(),
        "entity": entity,
        "entity_id": entity_id,
        "op_type": op_type,
        "payload": payload,
    }


def food(id_: str | None = None, **kw: Any) -> JSON:
    fid = id_ or new_id()
    base: JSON = {
        "id": fid,
        "name": "Овсянка",
        "per100": dict(PER100),
        "source": "user",
        "status": "pending",
        "created_at": T0,
        "updated_at": T0,
    }
    base.update(kw)
    return base


def food_op(payload: JSON, **kw: Any) -> JSON:
    return op("food", payload["id"], payload, **kw)


def unit(food_id: str, id_: str | None = None, **kw: Any) -> JSON:
    base: JSON = {
        "id": id_ or new_id(),
        "food_id": food_id,
        "name": "шт",
        "grams": 55.0,
        "updated_at": T0,
    }
    base.update(kw)
    return base


def entry(id_: str | None = None, food_id: str | None = None, **kw: Any) -> JSON:
    base: JSON = {
        "id": id_ or new_id(),
        "date": DAY,
        "meal_slot": "lunch",
        "food_id": food_id or new_id(),
        "grams": 150.0,
        "nutrients_snapshot": dict(SNAPSHOT),
        "status": "confirmed",
        "created_at": T0,
        "updated_at": T0,
    }
    base.update(kw)
    return base


def entry_op(payload: JSON, op_type: str = "upsert", **kw: Any) -> JSON:
    return op("diary_entry", payload["id"], payload, op_type, **kw)


def tombstone(payload: JSON, at: int) -> JSON:
    return {**payload, "updated_at": at, "deleted_at": at}


def water(id_: str | None = None, **kw: Any) -> JSON:
    base: JSON = {
        "id": id_ or new_id(),
        "date": DAY,
        "ml": 250,
        "created_at": T0,
        "updated_at": T0,
    }
    base.update(kw)
    return base


def recipe(id_: str | None = None, **kw: Any) -> JSON:
    base: JSON = {
        "id": id_ or new_id(),
        "name": "Плов",
        "cooked_weight_g": 500.0,
        "created_at": T0,
        "updated_at": T0,
    }
    base.update(kw)
    return base


def recipe_item(recipe_id: str, id_: str | None = None, **kw: Any) -> JSON:
    base: JSON = {
        "id": id_ or new_id(),
        "recipe_id": recipe_id,
        "food_id": new_id(),
        "grams": 200.0,
        "updated_at": T0,
    }
    base.update(kw)
    return base


def favorite(food_id: str, updated_at: int = T0, **kw: Any) -> JSON:
    return {"food_id": food_id, "updated_at": updated_at, **kw}


def meal_slot(key: str = "breakfast", **kw: Any) -> JSON:
    base: JSON = {
        "key": key,
        "name": "Завтрак",
        "sort_order": 0,
        "default_minute": 480,
        "hidden": False,
        "updated_at": T0,
    }
    base.update(kw)
    return base


def diary_day(date: str = DAY, **kw: Any) -> JSON:
    return {"date": date, "completed": True, "updated_at": T0, **kw}


PLAN_DAY = "2026-03-01"


def profile(**kw: Any) -> JSON:
    base: JSON = {
        "sex": "male",
        "age_years": 30,
        "age_recorded_on": "2026-03-01",
        "height_cm": 180.0,
        "weight_kg": 82.5,
        "activity": "moderate",
        "updated_at": T0,
    }
    base.update(kw)
    return base


def profile_op(payload: JSON | None = None, **kw: Any) -> JSON:
    return op("profile", "self", payload or profile(), **kw)


def goal_plan(valid_from: str = PLAN_DAY, **kw: Any) -> JSON:
    base: JSON = {
        "id": new_id(),
        "valid_from": valid_from,
        "goal_type": "cut",
        "rate_kg_week": -0.5,
        "effective_rate_kg_week": -0.5,
        "protein_g_kg": 1.8,
        "fat_g_kg": 0.9,
        "bmr": 1780.0,
        "tdee": 2759.0,
        "kcal_target": 2200,
        "protein_g": 148,
        "fat_g": 74,
        "carb_g": 235,
        "below_floor_confirmed": False,
        "target_weight_kg": 75.0,
        "created_at": T0,
        "updated_at": T0,
    }
    base.update(kw)
    return base


def goal_plan_op(payload: JSON | None = None, **kw: Any) -> JSON:
    plan = payload or goal_plan()
    return op("goal_plan", plan["valid_from"], plan, **kw)


WEIGH_DAY = "2026-03-10"


def weight_entry(date: str = WEIGH_DAY, **kw: Any) -> JSON:
    base: JSON = {"date": date, "weight_kg": 82.4, "created_at": T0, "updated_at": T0}
    base.update(kw)
    return base


def weight_op(payload: JSON | None = None, **kw: Any) -> JSON:
    w = payload or weight_entry()
    return op("weight_entry", w["date"], w, **kw)


async def push(api: httpx.AsyncClient, headers: dict[str, str], ops: list[JSON]) -> httpx.Response:
    return await api.post("/v1/sync/push", json={"ops": ops}, headers=headers)


async def push_ok(api: httpx.AsyncClient, headers: dict[str, str], *ops: JSON) -> list[JSON]:
    resp = await push(api, headers, list(ops))
    assert resp.status_code == 200, resp.text
    results: list[JSON] = resp.json()["results"]
    assert [r["op_id"] for r in results] == [o["op_id"] for o in ops]
    return results


async def pull(
    api: httpx.AsyncClient,
    headers: dict[str, str],
    cursor: str | None = None,
    limit: int | None = None,
) -> httpx.Response:
    params: dict[str, Any] = {}
    if cursor is not None:
        params["cursor"] = cursor
    if limit is not None:
        params["limit"] = limit
    return await api.get("/v1/sync/pull", params=params, headers=headers)


async def pull_all(api: httpx.AsyncClient, headers: dict[str, str], limit: int = 200) -> list[JSON]:
    """Follow next_cursor until the server says there is no more."""
    changes: list[JSON] = []
    cursor: str | None = None
    for _ in range(10_000):
        resp = await pull(api, headers, cursor, limit)
        assert resp.status_code == 200, resp.text
        body = resp.json()
        changes.extend(body["changes"])
        cursor = body["next_cursor"]
        if not body["has_more"]:
            return changes
    raise AssertionError("pull never terminated")


def find(changes: list[JSON], entity: str, entity_id: str) -> JSON:
    matches = [c for c in changes if c["entity"] == entity and c["entity_id"] == entity_id]
    assert len(matches) == 1, f"expected exactly one {entity}/{entity_id}, got {len(matches)}"
    return matches[0]
