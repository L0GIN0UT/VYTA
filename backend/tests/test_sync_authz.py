"""User B can never read or change user A's synced data."""

import httpx
from fastapi import FastAPI
from sqlalchemy import text

from tests.helpers import fetch_all
from tests.sync_support import (
    DAY,
    JSON,
    PLAN_DAY,
    T0,
    WEIGH_DAY,
    diary_day,
    entry,
    entry_op,
    favorite,
    food,
    food_op,
    goal_plan,
    meal_slot,
    new_id,
    op,
    profile,
    pull_all,
    push_ok,
    recipe,
    recipe_item,
    tombstone,
    unit,
    water,
    weight_entry,
)

Headers = dict[str, str]


def _per_user_ops() -> list[tuple[str, str, JSON]]:
    e, w, r = entry(), water(), recipe()
    ri, fid = recipe_item(new_id()), new_id()
    return [
        ("diary_entry", e["id"], e),
        ("water_entry", w["id"], w),
        ("recipe", r["id"], r),
        ("recipe_item", ri["id"], ri),
        ("favorite", fid, favorite(fid)),
        ("diary_day", DAY, diary_day()),
        ("meal_slot", "breakfast", meal_slot()),
        ("profile", "self", profile()),
        ("goal_plan", PLAN_DAY, goal_plan()),
        ("weight_entry", WEIGH_DAY, weight_entry()),
    ]


async def test_other_users_push_never_touches_my_rows(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    originals = _per_user_ops()
    await push_ok(api, alice_h, *[op(ent, key, p) for ent, key, p in originals])
    before = await pull_all(api, alice_h)

    # Bob pushes the same ids with newer timestamps and tombstones: they land in Bob's own space.
    attacks = []
    for ent, key, p in originals:
        newer = {**p, "updated_at": T0 + 1_000}
        attacks.append(op(ent, key, newer))
        if ent not in {"diary_day", "meal_slot", "profile", "goal_plan"}:
            attacks.append(op(ent, key, tombstone(newer, T0 + 2_000), "delete"))
    await push_ok(api, bob_h, *attacks)

    assert await pull_all(api, alice_h) == before
    bobs = await pull_all(api, bob_h)
    assert len(bobs) == len(originals)  # separate rows, not Alice's
    alice_ids = {(c["entity"], c["entity_id"]) for c in before}
    assert alice_ids == {(c["entity"], c["entity_id"]) for c in bobs}  # same keys, own copies
    assert all(c["data"]["updated_at"] >= T0 + 1_000 for c in bobs)


async def test_pull_never_contains_another_users_data(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    f = food()
    u = unit(f["id"])
    await push_ok(api, alice_h, food_op(f), op("food_unit", u["id"], u), entry_op(entry()))
    assert len(await pull_all(api, alice_h)) == 3
    assert await pull_all(api, bob_h) == []
    assert (await api.get("/v1/sync/pull", headers=bob_h)).json()["changes"] == []


async def test_bob_cannot_overwrite_alices_food_or_attach_units_to_it(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, bob_h: Headers
) -> None:
    f = food(name="Alice food")
    u = unit(f["id"])
    await push_ok(api, alice_h, food_op(f), op("food_unit", u["id"], u))

    hijack_food = food_op({**f, "name": "Bob was here", "updated_at": T0 + 99})
    hijack_unit = op("food_unit", u["id"], {**u, "name": "pwned", "updated_at": T0 + 99})
    new_unit_on_alices_food = unit(f["id"])
    delete_unit = op("food_unit", u["id"], tombstone(u, T0 + 100), "delete")
    results = await push_ok(
        api,
        bob_h,
        hijack_food,
        hijack_unit,
        op("food_unit", new_unit_on_alices_food["id"], new_unit_on_alices_food),
        delete_unit,
    )
    assert [(r["status"], r["code"]) for r in results] == [("rejected", "not_found")] * 4
    rows = await fetch_all(api_app, "SELECT name FROM foods")
    assert [r[0] for r in rows] == ["Alice food"]
    assert [r[0] for r in await fetch_all(api_app, "SELECT name FROM food_units")] == ["шт"]
    assert await pull_all(api, bob_h) == []


async def test_catalog_foods_cannot_be_overwritten_by_users(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    catalog_id = new_id()
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text(
                "INSERT INTO foods (id, name, kcal, protein, fat, carbs, source, status, "
                "created_at, updated_at) VALUES (CAST(:id AS uuid), 'OFF', 1, 0, 0, 0, "
                "'off', 'approved', 1, 1)"
            ),
            {"id": catalog_id},
        )
    [r] = await push_ok(api, alice_h, food_op(food(id_=catalog_id, updated_at=T0)))
    assert (r["status"], r["code"]) == ("rejected", "not_found")
    [row] = await fetch_all(api_app, "SELECT name, source::text FROM foods")
    assert tuple(row) == ("OFF", "off")


async def test_replaying_someone_elses_op_id_does_not_leak_their_result(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    e = entry()
    shared = entry_op(e)
    await push_ok(api, alice_h, shared)
    # Same op_id from Bob is Bob's own, first-time op (idempotency is per user).
    [r] = await push_ok(api, bob_h, {**shared, "payload": {**e, "grams": 7.0}})
    assert r["status"] == "applied"
    [mine] = await pull_all(api, alice_h)
    assert mine["data"]["grams"] == e["grams"]
