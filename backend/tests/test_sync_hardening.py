"""Judge-round regressions: control characters, DB-level rejections, nutrition bounds, limits."""

import asyncio
import dataclasses
import json
from datetime import UTC, datetime, timedelta
from typing import Any

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.exc import IntegrityError

from app.core.config import Settings
from app.main import create_app
from app.services.sync import handlers, registry
from app.services.sync.purge import purge_sync_ops
from tests.conftest import MutableClock, make_settings
from tests.helpers import PASSWORD, count_rows, fetch_all, fetch_scalar, make_user
from tests.sync_support import (
    JSON,
    T0,
    entry,
    entry_op,
    food,
    food_op,
    meal_slot,
    op,
    pull,
    pull_all,
    push,
    push_ok,
    recipe,
    unit,
    water,
)

Headers = dict[str, str]
LAST_SEQ = "SELECT coalesce(max(last_seq), 0) FROM user_sync_state"
HIGH_SURROGATE = chr(0xD800)
LOW_SURROGATE = chr(0xDFFF)


def _flat(**kw: float) -> JSON:
    return {"kcal": 0.0, "protein": 0.0, "fat": 0.0, "carbs": 0.0, **kw}


# --- 1. control characters and surrogates ------------------------------------------------------

BAD_TEXT = ["\x00", "a\x00b", "\x1f", "line\nbreak", HIGH_SURROGATE, "tail" + LOW_SURROGATE]


def _is_surrogate(value: str) -> bool:
    return any(0xD800 <= ord(c) <= 0xDFFF for c in value)


def _text_cases(bad: str) -> list[tuple[JSON, str]]:
    f, r = food(), recipe()
    u = unit(f["id"])
    slot = meal_slot()
    return [
        (op("food", f["id"], {**f, "name": bad}), "name"),
        (op("food", f["id"], {**f, "gtin": bad}), "gtin"),
        (op("food", f["id"], {**f, "brand": bad}), "brand"),
        (op("food_unit", u["id"], {**u, "name": bad}), "name"),
        (op("recipe", r["id"], {**r, "name": bad}), "name"),
        (op("meal_slot", "breakfast", {**slot, "name": bad}), "name"),
        (op("meal_slot", bad, {**slot, "key": bad}), "entity_id"),
        (entry_op(entry(meal_slot=bad)), "meal_slot"),
    ]


async def _raw_push(api: httpx.AsyncClient, headers: Headers, ops: list[JSON]) -> httpx.Response:
    body = json.dumps({"ops": ops}, ensure_ascii=True).encode()  # lone surrogates -> escapes
    return await api.post(
        "/v1/sync/push", content=body, headers={**headers, "Content-Type": "application/json"}
    )


@pytest.mark.parametrize("bad", BAD_TEXT)
async def test_control_chars_and_surrogates_reject_only_that_op(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, bad: str
) -> None:
    cases = _text_cases(bad)
    if _is_surrogate(bad):
        # Pydantic itself refuses a surrogate in the envelope: a 422 for the batch (see below).
        cases = [c for c in cases if c[1] != "entity_id"]
    ops = [c[0] for c in cases] + [entry_op(entry())]
    resp = await _raw_push(api, alice_h, ops)
    assert resp.status_code == 200, resp.text
    results = resp.json()["results"]
    for result, (_, detail) in zip(results, cases, strict=False):
        assert result["status"] == "rejected", detail
        assert result["code"] == "validation_error"
        # A lone surrogate cannot even be serialized, so only the whole payload can be blamed.
        assert result["detail"] == ("payload" if _is_surrogate(bad) else detail)
    assert results[-1]["status"] == "applied"
    assert await fetch_scalar(api_app, LAST_SEQ) == 1  # only the good op consumed a seq


async def test_lone_surrogate_in_envelope_is_a_422_not_a_500(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    bad = {**entry_op(entry()), "entity_id": "x" + HIGH_SURROGATE}
    assert (await _raw_push(api, alice_h, [bad])).status_code == 422


async def test_control_char_in_envelope_entity_is_rejected_per_op(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    bad = {**entry_op(entry()), "entity": "diary\x00entry"}
    results = (await _raw_push(api, alice_h, [bad, entry_op(entry())])).json()["results"]
    assert (results[0]["status"], results[0]["detail"]) == ("rejected", "entity")
    assert results[1]["status"] == "applied"


async def test_lone_surrogate_in_ignored_payload_key_is_rejected_not_500(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    bad = entry_op(entry(note=HIGH_SURROGATE))
    resp = await _raw_push(api, alice_h, [bad, entry_op(entry())])
    assert resp.status_code == 200
    results = resp.json()["results"]
    assert (results[0]["status"], results[0]["detail"]) == ("rejected", "payload")
    assert results[1]["status"] == "applied"


@pytest.mark.parametrize("override", [{"name": "bad\x00name"}, {"cooked_weight_g": -1.0}])
async def test_db_level_rejection_does_not_consume_seq_or_break_batch(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    alice_h: Headers,
    monkeypatch: pytest.MonkeyPatch,
    override: JSON,
) -> None:
    spec = registry.REGISTRY["recipe"]
    # Bypass Pydantic: make the handler write a value the database itself refuses.
    monkeypatch.setitem(
        registry.REGISTRY,
        "recipe",
        dataclasses.replace(spec, values=lambda x: {**spec.values(x), **override}),
    )
    r = recipe()
    results = await push_ok(
        api, alice_h, entry_op(entry()), op("recipe", r["id"], r), entry_op(entry())
    )
    assert [x["status"] for x in results] == ["applied", "rejected", "applied"]
    assert results[1]["code"] == "validation_error"
    assert await fetch_scalar(api_app, LAST_SEQ) == 2
    seqs = [row[0] for row in await fetch_all(api_app, "SELECT server_seq FROM diary_entries")]
    assert sorted(seqs) == [1, 2]


async def test_unique_violation_on_foods_pk_is_not_found(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    alice_h: Headers,
    bob_h: Headers,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    f = food()
    await push_ok(api, alice_h, food_op(f))

    async def no_row(*_: Any) -> None:  # simulate losing the cross-user insert race
        return None

    monkeypatch.setitem(
        registry.REGISTRY, "food", dataclasses.replace(registry.REGISTRY["food"], authorize=None)
    )
    monkeypatch.setattr(handlers, "load_row", no_row)
    [r] = await push_ok(api, bob_h, food_op({**f, "name": "Bob"}))
    assert (r["status"], r["code"]) == ("rejected", "not_found")
    assert [row[0] for row in await fetch_all(api_app, "SELECT name FROM foods")] == [f["name"]]


# --- 2. nutrition bounds -----------------------------------------------------------------------


def _snap_entry(grams: float, **nutrients: float) -> JSON:
    return entry(grams=grams, nutrients_snapshot=_flat(**nutrients))


@pytest.mark.parametrize(
    "payload",
    [
        _snap_entry(5000.0, kcal=45_100.0, fat=5000.0),  # 5000 g of pure fat
        _snap_entry(5000.0, kcal=45_100.5),
        _snap_entry(100.0, kcal=902.5),
        _snap_entry(100.0, protein=40.0, fat=30.0, carbs=30.9),
        _snap_entry(100.0, protein=40.0, fat=30.0, carbs=31.0),
        _snap_entry(5000.0, kcal=45_100.0, protein=2000.0, fat=2000.0, carbs=1000.0),
        _snap_entry(100.0, kcal=902.0, fat=100.0),
        _snap_entry(100.0, kcal=100.0, protein=30.0, fat=30.0, carbs=30.0, fiber=10.5),
        _snap_entry(100.0, kcal=100.0, carbs=10.0, sugar=10.5),
        _snap_entry(1.0, kcal=9.02, fat=1.0),
        _snap_entry(0.001, kcal=0.0, salt=0.5),  # absolute slack covers rounding of tiny rows
        entry(grams=5000.0),
        entry(status="draft", nutrients_snapshot=None),
    ],
)
async def test_plausible_snapshots_are_accepted(
    api: httpx.AsyncClient, alice_h: Headers, payload: JSON
) -> None:
    [r] = await push_ok(api, alice_h, entry_op(payload))
    assert r["status"] == "applied", r


@pytest.mark.parametrize(
    ("payload", "detail"),
    [
        (_snap_entry(100.0, kcal=902.0 * 1.01 + 1), "nutrients_snapshot.kcal"),
        (_snap_entry(100.0, kcal=902.51), "nutrients_snapshot.kcal"),
        (_snap_entry(5000.0, kcal=45_100.6), "nutrients_snapshot.kcal"),
        (_snap_entry(100.0, protein=40.0, fat=30.0, carbs=31.1), "nutrients_snapshot"),
        (_snap_entry(100.0, kcal=10.0, protein=101.0), "nutrients_snapshot.protein"),
        (_snap_entry(100.0, kcal=10.0, salt=101.0), "nutrients_snapshot.salt"),
        (
            _snap_entry(100.0, kcal=10.0, protein=50.0, fat=40.0, carbs=20.0),
            "nutrients_snapshot",
        ),
    ],
)
async def test_implausible_snapshots_are_rejected(
    api: httpx.AsyncClient, alice_h: Headers, payload: JSON, detail: str
) -> None:
    [r] = await push_ok(api, alice_h, entry_op(payload))
    assert (r["status"], r["detail"]) == ("rejected", detail)


async def test_recipe_cooked_weight_bound(api: httpx.AsyncClient, alice_h: Headers) -> None:
    ok, too_big = recipe(cooked_weight_g=50_000.0), recipe(cooked_weight_g=50_000.5)
    results = await push_ok(
        api, alice_h, op("recipe", ok["id"], ok), op("recipe", too_big["id"], too_big)
    )
    assert [r["status"] for r in results] == ["applied", "rejected"]


@pytest.mark.parametrize(
    "per100",
    [
        _flat(kcal=902.0, fat=100.0),
        _flat(kcal=400.0, protein=30.0, fat=30.0, carbs=30.0, fiber=10.5),
        _flat(kcal=100.0, carbs=5.0, sugar=5.5),
    ],
)
async def test_plausible_food_boundaries_are_accepted(
    api: httpx.AsyncClient, alice_h: Headers, per100: JSON
) -> None:
    [r] = await push_ok(api, alice_h, food_op(food(per100=per100)))
    assert r["status"] == "applied"


async def test_absent_optional_nutrients_stay_absent_through_pull(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    f = food(per100={"kcal": 100.0, "protein": 1.0, "fat": 1.0, "carbs": 1.0})
    e = entry(nutrients_snapshot={"kcal": 10.0, "protein": 1.0, "fat": 1.0, "carbs": 1.0})
    await push_ok(api, alice_h, food_op(f), entry_op(e))
    changes = {c["entity"]: c["data"] for c in await pull_all(api, alice_h)}
    assert changes["food"]["per100"] == f["per100"]
    assert changes["diary_entry"]["nutrients_snapshot"] == e["nutrients_snapshot"]


async def test_food_unit_and_water_boundaries(api: httpx.AsyncClient, alice_h: Headers) -> None:
    f = food()
    u_ok, u_bad = unit(f["id"], grams=2000.0), unit(f["id"], grams=2000.5)
    w1, w5k, w0 = water(ml=1), water(ml=5000), water(ml=5001)
    results = await push_ok(
        api,
        alice_h,
        food_op(f),
        op("food_unit", u_ok["id"], u_ok),
        op("food_unit", u_bad["id"], u_bad),
        op("water_entry", w1["id"], w1),
        op("water_entry", w5k["id"], w5k),
        op("water_entry", w0["id"], w0),
    )
    assert [r["status"] for r in results] == (
        ["applied"] * 2 + ["rejected"] + ["applied"] * 2 + ["rejected"]
    )


async def test_food_moderation_status_rules(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    f = food(gtin="4601234567893", name="Другое", share_requested=True)
    await push_ok(api, alice_h, food_op(f))

    async def set_status(status: str) -> None:
        async with api_app.state.engine.begin() as conn:
            await conn.execute(
                text("UPDATE foods SET status = CAST(:s AS food_status)"), {"s": status}
            )

    async def status() -> str:
        return str(await fetch_scalar(api_app, "SELECT status::text FROM foods"))

    await set_status("rejected")
    await push_ok(api, alice_h, food_op({**f, "name": "Новое", "updated_at": T0 + 1}))
    assert await status() == "pending"  # rejected -> pending on edit
    await set_status("approved")
    await push_ok(api, alice_h, food_op({**f, "name": "Новое", "gtin": None, "updated_at": T0 + 2}))
    assert await status() == "pending"  # gtin-only change also counts


# --- 3. database invariants --------------------------------------------------------------------


async def test_only_quarantined_off_foods_may_be_implausible(api_app: FastAPI) -> None:
    sql = (
        "INSERT INTO foods (id, name, kcal, protein, fat, carbs, source, status, created_at, "
        "updated_at) VALUES (gen_random_uuid(), 'x', 950, 0, 0, 0, '{src}', '{status}', 1, 1)"
    )
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text(sql.format(src="off", status="pending")))  # quarantine
    for src, status in (("off", "approved"), ("admin", "approved"), ("admin", "pending")):
        async with api_app.state.engine.connect() as conn:
            with pytest.raises(IntegrityError):
                await conn.execute(text(sql.format(src=src, status=status)))


async def test_server_seq_must_be_positive_and_user_foods_must_be_synced(
    api_app: FastAPI, admin: Any
) -> None:
    bad = [
        "INSERT INTO water_entries (user_id, id, date, ml, created_at, updated_at, server_seq, "
        "last_op_id) VALUES (CAST(:u AS uuid), gen_random_uuid(), '2026-01-01', 1, 1, 1, 0, "
        "gen_random_uuid())",
        "INSERT INTO foods (id, name, kcal, protein, fat, carbs, source, status, created_at, "
        "updated_at) VALUES (gen_random_uuid(), 'x', 1, 0, 0, 0, 'user', 'pending', 1, 1)",
    ]
    for sql in bad:
        async with api_app.state.engine.connect() as conn:
            with pytest.raises(IntegrityError):
                await conn.execute(text(sql), {"u": str(admin.id)})


# --- 4. concurrency bounds ---------------------------------------------------------------------


async def test_second_push_while_one_is_in_flight_gets_429_sync_busy(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, entry_op(entry()))
    [state] = await fetch_all(api_app, "SELECT user_id FROM user_sync_state")
    release, locked = asyncio.Event(), asyncio.Event()

    async def hold() -> None:
        async with api_app.state.engine.begin() as conn:
            await conn.execute(
                text("SELECT 1 FROM user_sync_state WHERE user_id = :u FOR UPDATE"),
                {"u": state[0]},
            )
            locked.set()
            await release.wait()

    holder = asyncio.create_task(hold())
    await locked.wait()
    first = asyncio.create_task(push(api, alice_h, [entry_op(entry())]))
    await asyncio.sleep(0.3)
    second = await push(api, alice_h, [entry_op(entry())])
    assert second.status_code == 429
    assert second.json()["code"] == "sync_busy"
    assert int(second.headers["Retry-After"]) >= 1
    release.set()
    await holder
    assert (await first).status_code == 200
    assert (await push(api, alice_h, [entry_op(entry())])).status_code == 200  # gate released


async def _login(c: httpx.AsyncClient, email: str) -> Headers:
    login = await c.post("/v1/auth/login", json={"email": email, "password": PASSWORD})
    return {"Authorization": f"Bearer {login.json()['access_token']}"}


async def test_lock_timeout_is_a_retryable_503(clean_db: str, api_app: FastAPI) -> None:
    app = create_app(make_settings(clean_db, SYNC_LOCK_TIMEOUT_MS=200))
    async with app.router.lifespan_context(app):
        await make_user(app, "lt@example.com")
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
            h = await _login(c, "lt@example.com")
            await push_ok(c, h, entry_op(entry()))
            [state] = await fetch_all(app, "SELECT user_id FROM user_sync_state")
            async with app.state.engine.begin() as conn:
                await conn.execute(
                    text("SELECT 1 FROM user_sync_state WHERE user_id = :u FOR UPDATE"),
                    {"u": state[0]},
                )
                blocked = await push(c, h, [entry_op(entry())])
            assert blocked.status_code == 503
            assert blocked.json()["code"] == "sync_unavailable"
            assert int(blocked.headers["Retry-After"]) >= 1
            assert (await push(c, h, [entry_op(entry())])).status_code == 200


async def test_anonymous_push_only_gets_the_default_body_limit(api: httpx.AsyncClient) -> None:
    body = json.dumps({"ops": [], "pad": "x" * 100_000})
    resp = await api.post(
        "/v1/sync/push", content=body, headers={"Content-Type": "application/json"}
    )
    assert resp.status_code == 413


async def test_pull_uses_a_single_connection(clean_db: str, api_app: FastAPI) -> None:
    settings = make_settings(clean_db, DB_POOL_SIZE=1, DB_MAX_OVERFLOW=0, DB_POOL_TIMEOUT_S=2)
    app = create_app(settings)
    async with app.router.lifespan_context(app):
        await make_user(app, "pool@example.com")
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
            h = await _login(c, "pool@example.com")
            assert (await pull(c, h)).status_code == 200
            await push_ok(c, h, entry_op(entry()))
            assert (await pull(c, h)).status_code == 200


# --- clamp of created_at, retention --------------------------------------------------------------


async def test_future_created_at_is_clamped_too(
    api: httpx.AsyncClient, clock: MutableClock, alice_h: Headers
) -> None:
    now_ms = int(clock.now.timestamp() * 1000)
    far = now_ms + 3_600_000
    [r] = await push_ok(api, alice_h, entry_op(entry(created_at=far, updated_at=far + 5)))
    assert r["updated_at"] == now_ms
    [change] = await pull_all(api, alice_h)
    assert change["data"]["created_at"] == now_ms
    assert change["data"]["updated_at"] == now_ms


async def test_purge_sync_ops_removes_only_old_journal_rows(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    await push_ok(api, alice_h, entry_op(entry()), entry_op(entry()))
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text(
                "UPDATE sync_ops SET received_at = now() - interval '100 days' "
                "WHERE op_id = (SELECT op_id FROM sync_ops LIMIT 1)"
            )
        )
    retention = timedelta(days=Settings.model_fields["SYNC_OPS_RETENTION_DAYS"].default)
    async with api_app.state.sessionmaker() as session:
        removed = await purge_sync_ops(session, datetime.now(UTC) - retention)
    assert removed == 1
    assert await count_rows(api_app, "sync_ops") == 1


async def test_push_override_needs_a_wellformed_bearer_token(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    body = json.dumps({"ops": [], "pad": "x" * 200_000})
    headers = {"Content-Type": "application/json"}
    for bogus in (
        "Bearer x",
        "Bearer a.b",
        "Basic a.b.c",
        "Bearer a.b.c d",
        "Bearer " + "a." * 2000 + "b",
    ):
        resp = await api.post(
            "/v1/sync/push", content=body, headers={**headers, "Authorization": bogus}
        )
        assert resp.status_code == 413, bogus
    # A real token gets the 256 KiB limit (the empty ops list then fails validation, not size).
    real = await api.post("/v1/sync/push", content=body, headers={**headers, **alice_h})
    assert real.status_code == 422


@pytest.mark.parametrize("bad", ["a\x7fb", "a\x85b", "a\x9fb", "a\u202eb", "a\u2066b", "a\u2069b"])
async def test_del_c1_and_bidi_controls_are_rejected(
    api: httpx.AsyncClient, alice_h: Headers, bad: str
) -> None:
    f = food(name=bad)
    spoofed_entity = {**entry_op(entry()), "entity": "diary" + bad}
    results = (await _raw_push(api, alice_h, [food_op(f), spoofed_entity])).json()["results"]
    assert [(r["status"], r["detail"]) for r in results] == [
        ("rejected", "name"),
        ("rejected", "entity"),
    ]
