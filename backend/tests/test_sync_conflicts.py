"""LWW, delete-wins tombstones, tie-breaks and two-device convergence (decisions D1/D2)."""

import itertools
import json

import httpx
import pytest
from fastapi import FastAPI

from tests.helpers import fetch_scalar
from tests.sync_support import (
    DAY,
    JSON,
    T0,
    diary_day,
    entry,
    entry_op,
    favorite,
    find,
    food,
    food_op,
    meal_slot,
    new_id,
    op,
    op_id_at,
    pull_all,
    push_ok,
    recipe_item,
    tombstone,
    unit,
)

Headers = dict[str, str]


def at(e: JSON, t: int, **kw: object) -> JSON:
    return {**e, "updated_at": t, **kw}


async def test_newer_upsert_wins_older_is_stale_with_server_updated_at(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    await push_ok(api, alice_h, entry_op(at(e, T0 + 10, grams=100.0)))
    [newer] = await push_ok(api, alice_h, entry_op(at(e, T0 + 20, grams=200.0)))
    [older] = await push_ok(api, alice_h, entry_op(at(e, T0 + 15, grams=150.0)))
    assert newer["status"] == "applied"
    assert (older["status"], older["updated_at"]) == ("stale", T0 + 20)
    [change] = await pull_all(api, alice_h)
    assert change["data"]["grams"] == 200.0


async def test_equal_updated_at_higher_op_id_wins_in_both_arrival_orders(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, bob_h: Headers
) -> None:
    e = entry()
    low = entry_op(at(e, T0 + 1, grams=100.0), op_id=op_id_at(1))
    high = entry_op(at(e, T0 + 1, grams=200.0), op_id=op_id_at(2))
    r_low_first = await push_ok(api, alice_h, low, high)
    r_high_first = await push_ok(api, bob_h, high, {**low, "op_id": op_id_at(1)})
    assert [r["status"] for r in r_low_first] == ["applied", "applied"]
    assert [r["status"] for r in r_high_first] == ["applied", "stale"]
    for headers in (alice_h, bob_h):
        [change] = await pull_all(api, headers)
        assert change["data"]["grams"] == 200.0
        assert change["op_id"] == op_id_at(2)
    assert await fetch_scalar(api_app, "SELECT count(*) FROM diary_entries") == 2


@pytest.mark.parametrize("order", list(itertools.permutations(range(3))))
async def test_three_concurrent_edits_converge_whatever_the_arrival_order(
    api: httpx.AsyncClient, alice_h: Headers, order: tuple[int, ...]
) -> None:
    e = entry()
    versions = [
        entry_op(at(e, T0 + 5, grams=10.0), op_id=op_id_at(1)),
        entry_op(at(e, T0 + 9, grams=20.0), op_id=op_id_at(2)),
        entry_op(at(e, T0 + 9, grams=30.0), op_id=op_id_at(3)),
    ]
    for i in order:
        await push_ok(api, alice_h, versions[i])
    [change] = await pull_all(api, alice_h)
    assert (change["data"]["grams"], change["op_id"]) == (30.0, op_id_at(3))


async def test_stale_ops_do_not_consume_sequence_numbers(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    e = entry()
    await push_ok(api, alice_h, entry_op(at(e, T0 + 10)))
    seq = await fetch_scalar(api_app, "SELECT last_seq FROM user_sync_state")
    await push_ok(api, alice_h, entry_op(at(e, T0 + 5)))
    assert await fetch_scalar(api_app, "SELECT last_seq FROM user_sync_state") == seq


async def test_delete_wins_over_older_and_newer_upserts(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    await push_ok(api, alice_h, entry_op(at(e, T0 + 1)))
    [deleted] = await push_ok(api, alice_h, entry_op(tombstone(e, T0 + 10), "delete"))
    [older] = await push_ok(api, alice_h, entry_op(at(e, T0 + 5)))
    [newer] = await push_ok(api, alice_h, entry_op(at(e, T0 + 20)))
    assert deleted["status"] == "applied"
    assert (older["status"], newer["status"]) == ("stale", "stale")
    assert newer["updated_at"] == T0 + 10
    [change] = await pull_all(api, alice_h)
    assert change["data"]["deleted_at"] == T0 + 10


async def test_delete_older_than_stored_row_still_tombstones_at_stored_time(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    await push_ok(api, alice_h, entry_op(at(e, T0 + 20)))
    [r] = await push_ok(api, alice_h, entry_op(tombstone(e, T0 + 10), "delete"))
    assert (r["status"], r["updated_at"]) == ("applied", T0 + 20)
    [change] = await pull_all(api, alice_h)
    assert change["data"]["updated_at"] == change["data"]["deleted_at"] == T0 + 20
    # Content of the live row survives in the tombstone.
    assert change["data"]["grams"] == e["grams"]


async def test_second_delete_is_stale_and_keeps_the_tombstone(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    e = entry()
    await push_ok(api, alice_h, entry_op(tombstone(e, T0 + 10), "delete"))
    seq = await fetch_scalar(api_app, "SELECT last_seq FROM user_sync_state")
    [r] = await push_ok(api, alice_h, entry_op(tombstone(e, T0 + 30), "delete"))
    assert r["status"] == "stale"
    assert await fetch_scalar(api_app, "SELECT last_seq FROM user_sync_state") == seq


async def test_updating_a_row_moves_it_to_a_newer_sequence_position(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    a, b = entry(), entry()
    await push_ok(api, alice_h, entry_op(a), entry_op(b))
    await push_ok(api, alice_h, entry_op(at(a, T0 + 1)))
    changes = await pull_all(api, alice_h)
    assert [c["entity_id"] for c in changes] == [b["id"], a["id"]]


async def test_favorite_is_revivable_and_plain_lww(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    fid = new_id()
    await push_ok(api, alice_h, op("favorite", fid, favorite(fid, T0)))
    [deleted] = await push_ok(
        api, alice_h, op("favorite", fid, favorite(fid, T0 + 10, deleted_at=T0 + 10), "delete")
    )
    [old_add] = await push_ok(api, alice_h, op("favorite", fid, favorite(fid, T0 + 5)))
    [new_add] = await push_ok(api, alice_h, op("favorite", fid, favorite(fid, T0 + 20)))
    assert deleted["status"] == "applied"
    assert old_add["status"] == "stale"
    assert new_add["status"] == "applied"
    [change] = await pull_all(api, alice_h)
    assert change["data"] == favorite(fid, T0 + 20)
    # An older delete does not beat a newer re-add (not delete-wins for favorites).
    [stale_del] = await push_ok(
        api, alice_h, op("favorite", fid, favorite(fid, T0 + 15, deleted_at=T0 + 15), "delete")
    )
    assert stale_del["status"] == "stale"


async def test_non_tombstone_entities_are_plain_lww(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, op("meal_slot", "breakfast", meal_slot(updated_at=0)))
    [newer] = await push_ok(
        api, alice_h, op("meal_slot", "breakfast", meal_slot(name="Утро", updated_at=T0))
    )
    [older] = await push_ok(
        api, alice_h, op("meal_slot", "breakfast", meal_slot(name="Старое", updated_at=5))
    )
    [day] = await push_ok(api, alice_h, op("diary_day", DAY, diary_day(completed=False)))
    [day2] = await push_ok(
        api, alice_h, op("diary_day", DAY, diary_day(completed=True, updated_at=T0 + 1))
    )
    assert (newer["status"], older["status"]) == ("applied", "stale")
    assert (day["status"], day2["status"]) == ("applied", "applied")
    changes = await pull_all(api, alice_h)
    assert find(changes, "meal_slot", "breakfast")["data"]["name"] == "Утро"
    assert find(changes, "diary_day", DAY)["data"]["completed"] is True


async def test_recipe_item_tombstone_is_sticky(api: httpx.AsyncClient, alice_h: Headers) -> None:
    ri = recipe_item(new_id())
    await push_ok(api, alice_h, op("recipe_item", ri["id"], ri))
    await push_ok(api, alice_h, op("recipe_item", ri["id"], tombstone(ri, T0 + 1), "delete"))
    [r] = await push_ok(api, alice_h, op("recipe_item", ri["id"], at(ri, T0 + 99)))
    assert r["status"] == "stale"


async def test_two_devices_converge_on_the_same_server_row(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    """The same ops pushed in opposite orders by two independent accounts end identical."""
    e = entry()
    ops = [
        entry_op(at(e, T0 + 1, grams=11.0), op_id=op_id_at(10)),
        entry_op(at(e, T0 + 3, grams=33.0), op_id=op_id_at(11)),
        entry_op(at(e, T0 + 3, grams=44.0), op_id=op_id_at(12)),
    ]
    await push_ok(api, alice_h, *ops)
    await push_ok(api, bob_h, *reversed(ops))
    [a] = await pull_all(api, alice_h)
    [b] = await pull_all(api, bob_h)
    assert a["data"] == b["data"]
    assert a["data"]["grams"] == 44.0


async def test_delete_converges_to_a_tombstone_whatever_the_arrival_order(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    # Liveness is order-independent (delete wins). The tombstone's timestamp is
    # max(delete time, stored updated_at at arrival), so it may differ between orders.
    e = entry()
    ops = [
        entry_op(at(e, T0 + 3, grams=33.0), op_id=op_id_at(11)),
        entry_op(tombstone(e, T0 + 2), "delete", op_id=op_id_at(12)),
    ]
    await push_ok(api, alice_h, *ops)
    await push_ok(api, bob_h, *reversed(ops))
    [a] = await pull_all(api, alice_h)
    [b] = await pull_all(api, bob_h)
    assert a["data"]["deleted_at"] is not None
    assert b["data"]["deleted_at"] is not None


async def test_stale_result_carries_the_winning_row(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    winner = entry_op(at(e, T0 + 20, grams=200.0), op_id=op_id_at(5))
    [applied] = await push_ok(api, alice_h, winner)
    assert "current" not in applied
    [stale] = await push_ok(api, alice_h, entry_op(at(e, T0 + 10, grams=100.0)))
    assert stale["status"] == "stale"
    [pulled] = await pull_all(api, alice_h)
    assert stale["current"] == {
        "entity": "diary_entry",
        "entity_id": e["id"],
        "op_id": op_id_at(5),
        "data": pulled["data"],
    }
    assert stale["current"]["data"]["grams"] == 200.0


async def test_stale_against_a_tombstone_carries_deleted_at(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    await push_ok(api, alice_h, entry_op(tombstone(e, T0 + 10), "delete"))
    [stale] = await push_ok(api, alice_h, entry_op(at(e, T0 + 99)))
    assert stale["status"] == "stale"
    assert stale["current"]["data"]["deleted_at"] == T0 + 10


async def test_rejected_results_have_no_current(api: httpx.AsyncClient, alice_h: Headers) -> None:
    [r] = await push_ok(api, alice_h, entry_op(entry(grams=0)))
    assert r["status"] == "rejected"
    assert "current" not in r


async def test_replayed_stale_returns_the_row_as_it_is_now(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    await push_ok(api, alice_h, entry_op(at(e, T0 + 20, grams=200.0)))
    stale_op = entry_op(at(e, T0 + 10, grams=100.0))
    [first] = await push_ok(api, alice_h, stale_op)
    assert first["current"]["data"]["grams"] == 200.0
    await push_ok(api, alice_h, entry_op(at(e, T0 + 30, grams=300.0)))
    [replay] = await push_ok(api, alice_h, stale_op)
    assert replay["status"] == "stale"
    assert replay["current"]["data"]["grams"] == 300.0
    assert replay["updated_at"] == first["updated_at"]  # the stored result itself is unchanged


async def test_rejected_edit_of_an_existing_row_carries_the_servers_version(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    await push_ok(api, alice_h, entry_op(e))
    bad = entry_op(at(e, T0 + 5, grams=0))  # fails validation, but the row exists
    [r] = await push_ok(api, alice_h, bad)
    assert (r["status"], r["detail"]) == ("rejected", "grams")
    [pulled] = await pull_all(api, alice_h)
    assert r["current"] == {
        "entity": "diary_entry",
        "entity_id": e["id"],
        "op_id": pulled["op_id"],
        "data": pulled["data"],
    }
    # Replay re-reads: after the row moves on, the stored rejection shows the new version.
    await push_ok(api, alice_h, entry_op(at(e, T0 + 50, grams=77.0)))
    [replay] = await push_ok(api, alice_h, bad)
    assert replay["status"] == "rejected"
    assert replay["current"]["data"]["grams"] == 77.0


async def test_rejected_op_for_a_row_that_does_not_exist_has_no_current(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    [r] = await push_ok(api, alice_h, entry_op(entry(grams=0)))
    assert r["status"] == "rejected"
    assert "current" not in r


async def test_rejections_that_never_reach_a_row_have_no_current(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    original = entry_op(e)
    await push_ok(api, alice_h, original)
    reused = {**original, "payload": {**e, "grams": 9.0, "updated_at": T0 + 1}}
    spoofed = {**entry_op(at(e, T0 + 2)), "entity": "diary\x00entry"}
    unknown = op("weight_entry", e["id"], {"x": 1})
    results = await push_ok(api, alice_h, reused, unknown)
    assert [r["code"] for r in results] == ["op_id_reused", "unknown_entity"]
    assert all("current" not in r for r in results)
    body = {"ops": [spoofed]}
    resp = await api.post("/v1/sync/push", json=body, headers=alice_h)
    assert resp.json()["results"][0]["code"] == "validation_error"
    assert "current" not in resp.json()["results"][0]


async def test_rejection_never_shows_another_users_food_or_unit(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    f = food(name="Alice food")
    u = unit(f["id"])
    await push_ok(api, alice_h, food_op(f), op("food_unit", u["id"], u))
    results = await push_ok(
        api,
        bob_h,
        food_op({**f, "name": "Bob", "updated_at": T0 + 9}),
        food_op({**f, "per100": {"kcal": 9999.0, "protein": 0, "fat": 0, "carbs": 0}}),
        op("food_unit", u["id"], {**u, "name": "x", "updated_at": T0 + 9}),
        op("food_unit", u["id"], {**u, "grams": 0}),
    )
    assert [r["status"] for r in results] == ["rejected"] * 4
    assert all("current" not in r for r in results)
    assert "Alice" not in json.dumps(results)
