import json

import httpx
import pytest
import structlog
from fastapi import FastAPI
from sqlalchemy import text

from tests.conftest import MutableClock
from tests.helpers import count_rows, fetch_all, fetch_scalar
from tests.sync_support import (
    DAY,
    JSON,
    T0,
    diary_day,
    entry,
    entry_op,
    favorite,
    food,
    food_op,
    meal_slot,
    new_id,
    op,
    pull_all,
    push,
    push_ok,
    recipe,
    recipe_item,
    tombstone,
    unit,
    water,
)

Headers = dict[str, str]


async def test_push_and_pull_require_auth(api: httpx.AsyncClient) -> None:
    assert (await api.post("/v1/sync/push", json={"ops": []})).status_code == 401
    assert (await api.get("/v1/sync/pull")).status_code == 401


async def test_every_entity_applies_and_round_trips_through_pull(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    f = food()
    u = unit(f["id"])
    e = entry(food_id=f["id"], unit_id=u["id"])
    w = water()
    r = recipe()
    ri = recipe_item(r["id"], food_id=f["id"])
    ops = [
        food_op(f),
        op("food_unit", u["id"], u),
        op("favorite", f["id"], favorite(f["id"])),
        op("recipe", r["id"], r),
        op("recipe_item", ri["id"], ri),
        entry_op(e),
        op("diary_day", DAY, diary_day()),
        op("water_entry", w["id"], w),
        op("meal_slot", "breakfast", meal_slot()),
    ]
    results = await push_ok(api, alice_h, *ops)
    assert [r_["status"] for r_ in results] == ["applied"] * len(ops)
    assert all(r_["updated_at"] == T0 for r_ in results)

    changes = await pull_all(api, alice_h)
    assert [c["entity"] for c in changes] == [o["entity"] for o in ops]
    assert [c["op_id"] for c in changes] == [o["op_id"] for o in ops]
    by_entity = {c["entity"]: c["data"] for c in changes}
    assert by_entity["diary_entry"] == e
    assert by_entity["food_unit"] == u
    assert by_entity["recipe"] == r
    assert by_entity["recipe_item"] == ri
    assert by_entity["water_entry"] == w
    assert by_entity["meal_slot"] == meal_slot()
    assert by_entity["diary_day"] == diary_day()
    assert by_entity["favorite"] == favorite(f["id"])
    assert by_entity["food"]["per100"] == f["per100"]
    assert by_entity["food"]["status"] == "private"


async def test_replay_returns_same_results_and_changes_nothing(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    f = food()
    e = entry()
    older = {**e, "created_at": T0 - 10, "updated_at": T0 - 5}
    ops = [food_op(f), entry_op(e), entry_op(older)]  # the last one loses LWW: stale
    first = await push(api, alice_h, ops)
    seq_before = await fetch_scalar(api_app, "SELECT last_seq FROM user_sync_state")
    rows_before = await fetch_all(api_app, "SELECT * FROM diary_entries")
    second = await push(api, alice_h, ops)
    assert first.status_code == second.status_code == 200
    assert first.json()["results"] == second.json()["results"]
    assert await fetch_scalar(api_app, "SELECT last_seq FROM user_sync_state") == seq_before
    assert await fetch_all(api_app, "SELECT * FROM diary_entries") == rows_before
    assert await count_rows(api_app, "sync_ops") == 3


async def test_same_op_id_with_different_payload_is_rejected(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    original = entry_op(e)
    await push_ok(api, alice_h, original)
    changed = {**original, "payload": {**e, "grams": 99.0, "updated_at": T0 + 1}}
    [result] = await push_ok(api, alice_h, changed)
    assert result["status"] == "rejected"
    assert result["code"] == "op_id_reused"


async def test_duplicate_op_id_inside_one_batch_is_idempotent(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    o = entry_op(entry())
    results = await push_ok(api, alice_h, o, o)
    assert [r["status"] for r in results] == ["applied", "applied"]
    assert len(await pull_all(api, alice_h)) == 1


async def test_rejected_op_does_not_block_the_rest(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    good1, bad, good2 = entry(), entry(grams=0), entry()
    results = await push_ok(api, alice_h, entry_op(good1), entry_op(bad), entry_op(good2))
    assert [r["status"] for r in results] == ["applied", "rejected", "applied"]
    assert results[1] == {
        "op_id": results[1]["op_id"],
        "status": "rejected",
        "code": "validation_error",
        "detail": "grams",
    }
    assert len(await pull_all(api, alice_h)) == 2


def _flat(**kw: float) -> JSON:
    return {"kcal": 100.0, "protein": 0.0, "fat": 0.0, "carbs": 0.0, **kw}


BAD_PAYLOADS: list[tuple[str, JSON, str]] = [
    ("diary_entry", entry(grams=0), "grams"),
    ("diary_entry", entry(grams=5000.5), "grams"),
    ("diary_entry", entry(status="weird"), "status"),
    ("diary_entry", entry(recipe_id=new_id()), "recipe_id"),
    ("diary_entry", entry(nutrients_snapshot=None), "nutrients_snapshot"),
    ("diary_entry", entry(date="2026-13-45"), "date"),
    ("diary_entry", entry(meal_slot=""), "meal_slot"),
    ("diary_entry", entry(updated_at=T0 - 1), "updated_at"),
    ("diary_entry", entry(created_at="x"), "created_at"),
    ("diary_entry", entry(id="not-a-uuid"), "id"),
    ("diary_entry", {k: v for k, v in entry().items() if k != "grams"}, "grams"),
    ("diary_entry", entry(nutrients_snapshot=_flat(kcal=-1.0)), "nutrients_snapshot.kcal"),
    ("water_entry", water(ml=0), "ml"),
    ("water_entry", water(ml=5001), "ml"),
    ("recipe", recipe(name="   "), "name"),
    ("recipe", recipe(name="x" * 201), "name"),
    ("recipe", recipe(cooked_weight_g=0), "cooked_weight_g"),
    ("recipe_item", recipe_item(new_id(), grams=5001.0), "grams"),
    ("food_unit", unit(new_id(), grams=2001.0), "grams"),
    ("meal_slot", meal_slot(name=" "), "name"),
    ("meal_slot", meal_slot(name="x" * 101), "name"),
    ("meal_slot", meal_slot(default_minute=1440), "default_minute"),
    ("meal_slot", meal_slot(sort_order=-1), "sort_order"),
    ("diary_day", diary_day(date="2026-02-30"), "date"),
    ("food", food(per100=_flat(kcal=903.0)), "per100.kcal"),
    ("food", food(per100=_flat(protein=101.0)), "per100.protein"),
    ("food", food(per100=_flat(protein=50.0, fat=40.0, carbs=20.0)), "macros"),
    ("food", food(per100=_flat(carbs=5.0, sugar=6.0)), "sugar"),
    ("food", food(per100=_flat(kcal=-1.0)), "per100.kcal"),
    ("food", food(name=""), "name"),
    ("food", food(name="x" * 201), "name"),
    ("food", food(created_at=T0 + 5, updated_at=T0), "updated_at"),
]


@pytest.mark.parametrize(("entity", "payload", "detail"), BAD_PAYLOADS)
async def test_check_violations_are_rejected_per_op(
    api: httpx.AsyncClient, alice_h: Headers, entity: str, payload: JSON, detail: str
) -> None:
    key = payload.get("id") or payload.get("key") or payload.get("date") or new_id()
    bad = op(entity, str(key), payload)
    good = entry_op(entry())
    results = await push_ok(api, alice_h, bad, good)
    assert results[0]["status"] == "rejected"
    assert results[0]["code"] == "validation_error"
    assert results[0]["detail"] == detail
    assert results[1]["status"] == "applied"


async def test_rejection_detail_never_echoes_values(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    secret = "SECRET-VALUE-123"
    resp = await push(api, alice_h, [entry_op(entry(grams=secret))])
    assert secret not in resp.text


async def test_entity_id_must_match_payload_key(api: httpx.AsyncClient, alice_h: Headers) -> None:
    results = await push_ok(
        api,
        alice_h,
        op("diary_entry", new_id(), entry()),
        op("meal_slot", "lunch", meal_slot("breakfast")),
        op("diary_day", "2026-03-11", diary_day()),
    )
    assert [(r["status"], r.get("code")) for r in results] == [
        ("rejected", "entity_id_mismatch")
    ] * 3


async def test_unknown_entity_and_unsupported_delete_are_rejected(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    f = food()
    results = await push_ok(
        api,
        alice_h,
        op("weight_entry", new_id(), {"x": 1}),
        food_op(f, op_type="delete"),
        op("meal_slot", "breakfast", meal_slot(), op_type="delete"),
        op("diary_day", DAY, diary_day(), op_type="delete"),
    )
    assert results[0]["code"] == "unknown_entity"
    assert [r["code"] for r in results[1:]] == ["validation_error"] * 3
    assert [r["detail"] for r in results[1:]] == ["op_type"] * 3


async def test_upsert_carrying_deleted_at_is_rejected(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = tombstone(entry(), T0)
    [r] = await push_ok(api, alice_h, entry_op(e))
    assert (r["status"], r["detail"]) == ("rejected", "deleted_at")


async def test_oversize_op_payload_is_rejected_not_the_batch(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    big = entry(extra="x" * 9000)
    results = await push_ok(api, alice_h, entry_op(big), entry_op(entry()))
    assert results[0]["status"] == "rejected"
    assert results[0]["detail"] == "payload"
    assert results[1]["status"] == "applied"


async def test_batch_limits(api: httpx.AsyncClient, alice_h: Headers) -> None:
    too_many = [entry_op(entry()) for _ in range(101)]
    resp = await push(api, alice_h, too_many)
    assert resp.status_code == 422
    assert resp.json()["code"] == "validation_error"
    assert (await push(api, alice_h, [])).status_code == 422
    assert len(await push_ok(api, alice_h, *too_many[:100])) == 100


def _envelope(**kw: object) -> JSON:
    base: JSON = {
        "op_id": new_id(),
        "entity": "food",
        "entity_id": "x",
        "op_type": "upsert",
        "payload": {},
    }
    base.update(kw)
    return base


@pytest.mark.parametrize(
    "broken",
    [
        _envelope(op_id="nope"),
        _envelope(entity="e" * 33),
        _envelope(entity_id="x" * 65),
        _envelope(op_type="merge"),
        _envelope(payload=5),
        {k: v for k, v in _envelope().items() if k != "payload"},
    ],
)
async def test_broken_envelope_is_422(
    api: httpx.AsyncClient, alice_h: Headers, broken: JSON
) -> None:
    resp = await push(api, alice_h, [broken])
    assert resp.status_code == 422
    assert resp.json()["code"] == "validation_error"


async def test_push_body_over_limit_is_413(api: httpx.AsyncClient, alice_h: Headers) -> None:
    body = json.dumps({"ops": [], "pad": "x" * 300_000})
    resp = await api.post(
        "/v1/sync/push",
        content=body,
        headers={**alice_h, "Content-Type": "application/json"},
    )
    assert resp.status_code == 413


async def test_push_body_between_global_and_push_limit_is_accepted(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    # 100 ops of ~1.5 KiB each: well above the 64 KiB global limit, below the push limit.
    ops = [entry_op(entry(note="x" * 1500)) for _ in range(100)]
    resp = await push(api, alice_h, ops)
    assert resp.status_code == 200
    assert {r["status"] for r in resp.json()["results"]} == {"applied"}


@pytest.mark.parametrize("skew_ms", [10 * 60_000, 5 * 60_000 + 1])
async def test_future_updated_at_is_clamped_and_logged(
    api: httpx.AsyncClient, clock: MutableClock, alice_h: Headers, skew_ms: int
) -> None:
    now_ms = int(clock.now.timestamp() * 1000)
    e = entry(created_at=now_ms, updated_at=now_ms + skew_ms)
    with structlog.testing.capture_logs() as logs:
        [r] = await push_ok(api, alice_h, entry_op(e))
    assert r["status"] == "applied"
    assert r["updated_at"] == now_ms
    clamped = [line for line in logs if line["event"] == "sync_clock_clamped"]
    assert len(clamped) == 1
    assert clamped[0]["skew_ms"] == skew_ms
    assert "payload" not in clamped[0] and "grams" not in clamped[0]
    [change] = await pull_all(api, alice_h)
    assert change["data"]["updated_at"] == now_ms


async def test_updated_at_within_tolerance_is_stored_as_sent(
    api: httpx.AsyncClient, clock: MutableClock, alice_h: Headers
) -> None:
    now_ms = int(clock.now.timestamp() * 1000)
    sent = now_ms + 4 * 60_000
    with structlog.testing.capture_logs() as logs:
        [r] = await push_ok(api, alice_h, entry_op(entry(created_at=now_ms, updated_at=sent)))
    assert r["updated_at"] == sent
    assert not [line for line in logs if line["event"] == "sync_clock_clamped"]


async def test_future_tombstone_is_clamped_with_deleted_at_equal(
    api: httpx.AsyncClient, clock: MutableClock, alice_h: Headers
) -> None:
    now_ms = int(clock.now.timestamp() * 1000)
    e = entry(created_at=now_ms - 10, updated_at=now_ms - 10)
    future = tombstone(e, now_ms + 3_600_000)
    [r] = await push_ok(api, alice_h, entry_op(future, "delete"))
    assert r["updated_at"] == now_ms
    [change] = await pull_all(api, alice_h)
    assert change["data"]["updated_at"] == change["data"]["deleted_at"] == now_ms


async def test_food_source_and_status_are_server_controlled(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    f = food(source="admin", status="approved")
    await push_ok(api, alice_h, food_op(f))
    [row] = await fetch_all(api_app, "SELECT source::text, status::text, created_by FROM foods")
    assert (row[0], row[1]) == ("user", "private")  # no share_requested: private (ADR-0013)
    assert row[2] is not None


async def test_food_status_moves_back_to_pending_only_on_content_change(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    f = food(share_requested=True)
    await push_ok(api, alice_h, food_op(f))

    async def set_status(status: str) -> None:
        async with api_app.state.engine.begin() as conn:
            await conn.execute(
                text("UPDATE foods SET status = CAST(:s AS food_status)"), {"s": status}
            )

    async def status() -> str:
        return str(await fetch_scalar(api_app, "SELECT status::text FROM foods"))

    await set_status("approved")
    # Same content, newer timestamp: stays approved.
    await push_ok(api, alice_h, food_op({**f, "updated_at": T0 + 1}))
    assert await status() == "approved"
    # Content change: back to moderation.
    await push_ok(api, alice_h, food_op({**f, "name": "Другая", "updated_at": T0 + 2}))
    assert await status() == "pending"
    # Hidden stays hidden even when edited.
    await set_status("hidden")
    await push_ok(api, alice_h, food_op({**f, "name": "Третья", "updated_at": T0 + 3}))
    assert await status() == "hidden"


async def test_food_unit_requires_an_owned_food(api: httpx.AsyncClient, alice_h: Headers) -> None:
    orphan = unit(new_id())
    [r] = await push_ok(api, alice_h, op("food_unit", orphan["id"], orphan))
    assert (r["status"], r["code"]) == ("rejected", "not_found")


async def test_delete_of_unknown_row_inserts_a_tombstone(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = tombstone(entry(), T0 + 5)
    [r] = await push_ok(api, alice_h, entry_op(e, "delete"))
    assert r["status"] == "applied"
    [change] = await pull_all(api, alice_h)
    assert change["data"]["deleted_at"] == T0 + 5


async def test_tombstone_with_mismatched_deleted_at_is_normalised_not_rejected(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    # The client golden tombstone has updated_at=2, deleted_at=3.
    e = entry(created_at=1, updated_at=2, deleted_at=3)
    [r] = await push_ok(api, alice_h, entry_op(e, "delete"))
    assert (r["status"], r["updated_at"]) == ("applied", 3)
    [change] = await pull_all(api, alice_h)
    assert change["data"]["updated_at"] == change["data"]["deleted_at"] == 3


async def test_malformed_json_body_is_422(api: httpx.AsyncClient, alice_h: Headers) -> None:
    resp = await api.post(
        "/v1/sync/push", content=b"{nope", headers={**alice_h, "Content-Type": "application/json"}
    )
    assert resp.status_code == 422


async def test_delete_without_deleted_at_is_rejected(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    [r] = await push_ok(api, alice_h, entry_op(entry(), "delete"))
    assert (r["status"], r["code"], r["detail"]) == ("rejected", "validation_error", "deleted_at")


async def test_non_canonical_uuids_are_rejected_not_normalised(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    e = entry()
    upper = {**e, "id": e["id"].upper()}
    bare = {**entry(), "id": entry()["id"].replace("-", "")}
    results = await push_ok(api, alice_h, entry_op(upper), entry_op(bare))
    assert [(r["status"], r["detail"]) for r in results] == [("rejected", "id")] * 2
    bad_envelope = {**entry_op(entry()), "op_id": new_id().upper()}
    assert (await push(api, alice_h, [bad_envelope])).status_code == 422


async def test_unknown_entity_and_op_id_reuse_are_not_journaled(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    e = entry()
    original = entry_op(e)
    await push_ok(api, alice_h, original, op("weight_entry", new_id(), {"x": 1}))
    assert await count_rows(api_app, "sync_ops") == 1
    reused = {**original, "payload": {**e, "grams": 9.0, "updated_at": T0 + 1}}
    await push_ok(api, alice_h, reused)
    assert await count_rows(api_app, "sync_ops") == 1
    [replay] = await push_ok(api, alice_h, original)
    assert replay["status"] == "applied"
