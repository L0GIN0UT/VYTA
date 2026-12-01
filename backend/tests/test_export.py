import json
from typing import Any

import httpx
import pytest
from fastapi import FastAPI

from app.models import FoodStatus
from app.services.export.sections import SECTIONS
from tests.catalog_support import insert_food, user_id_of
from tests.conftest import MutableClock, make_settings
from tests.helpers import PASSWORD, make_invite, make_user
from tests.sync_support import (
    T0,
    diary_day,
    entry,
    entry_op,
    favorite,
    food,
    food_op,
    goal_plan,
    goal_plan_op,
    meal_slot,
    op,
    profile,
    profile_op,
    push_ok,
    recipe,
    recipe_item,
    tombstone,
    unit,
    water,
    weight_entry,
    weight_op,
)

Headers = dict[str, str]
JSON = dict[str, Any]
BOM = b"\xef\xbb\xbf"
SNAP = {"kcal": 123.5, "protein": 10.25, "fat": 1.0, "carbs": 20.0, "salt": 0.125}


async def seed(api: httpx.AsyncClient, headers: Headers) -> JSON:
    """One live row in every synced section plus a tombstone of a diary entry."""
    f = food(name="Мой хлеб")
    u = unit(f["id"])
    r = recipe()
    ri = recipe_item(r["id"])
    e = entry(food_id=f["id"], grams=100.0, nutrients_snapshot=dict(SNAP))
    dead = entry()
    await push_ok(
        api,
        headers,
        food_op(f),
        op("food_unit", u["id"], u),
        op("favorite", f["id"], favorite(f["id"])),
        op("recipe", r["id"], r),
        op("recipe_item", ri["id"], ri),
        entry_op(e),
        entry_op(dead),
        entry_op(tombstone(dead, 1_764_000_001_000), op_type="delete"),
        op("diary_day", "2026-03-10", diary_day()),
        op("water_entry", (w := water())["id"], w),
        op("meal_slot", "lunch", meal_slot("lunch", name="Обед")),
        profile_op(),
        goal_plan_op(goal_plan("2026-03-01")),
        goal_plan_op(goal_plan("2026-01-01")),
        weight_op(weight_entry("2026-03-02", weight_kg=81.9)),
        weight_op(weight_entry("2026-03-01")),
        weight_op(weight_entry("2026-02-01", weight_kg=90.0)),
        weight_op(tombstone(weight_entry("2026-02-01", weight_kg=90.0), T0 + 5), op_type="delete"),
    )
    return {"food": f, "entry": e, "dead": dead, "water": w}


async def export_json(api: httpx.AsyncClient, headers: Headers) -> JSON:
    resp = await api.get("/v1/me/export", headers=headers)
    assert resp.status_code == 200, resp.text
    body: JSON = json.loads(resp.content)
    return body


async def test_json_export_has_every_section_and_a_matching_end_marker(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, alice_h: Headers
) -> None:
    seeded = await seed(api, alice_h)
    alice = await user_id_of(api_app, "alice@example.com")
    await make_invite(api_app, clock, await _user(api_app, "alice@example.com"))
    resp = await api.get("/v1/me/export", headers=alice_h)
    assert resp.status_code == 200
    assert resp.headers["cache-control"] == "no-store"
    assert resp.headers["content-disposition"].startswith('attachment; filename="vyta-export-')
    assert resp.headers["content-disposition"].endswith('.json"')
    body: JSON = json.loads(resp.content)
    assert body["format"] == "vyta-export" and body["version"] == 1
    assert body["user"]["id"] == str(alice)
    assert body["user"]["email"] == "alice@example.com"
    assert set(body["user"]) == {"id", "email", "role", "created_at"}
    names = [s.name for s in SECTIONS]
    for name in names:
        assert name in body
    counts = body["end"]["row_counts"]
    assert body["end"]["complete"] is True
    assert counts == {name: len(body[name]) for name in names}
    assert [f["id"] for f in body["foods"]] == [seeded["food"]["id"]]
    assert [e["id"] for e in body["diary_entries"]] == [seeded["entry"]["id"]]
    assert body["diary_entries"][0]["nutrients_snapshot"]["salt"] == 0.125
    assert counts["invites_created"] == 1
    assert set(body["invites_created"][0]) <= {"id", "note", "created_at", "expires_at", "status"}
    assert body["invites_created"][0]["status"] == "active"
    assert counts["food_units"] == counts["favorites"] == counts["recipes"] == 1
    assert body["profile"] == [profile()]
    plans = body["goal_plans"]
    assert [x["valid_from"] for x in plans] == ["2026-01-01", "2026-03-01"]
    assert [(x["date"], x["weight_kg"]) for x in body["weight_entries"]] == [
        ("2026-03-01", 82.4),
        ("2026-03-02", 81.9),
    ]  # ordered by date; the deleted day is not exported
    assert plans[0]["target_weight_kg"] == 75.0 and plans[0]["below_floor_confirmed"] is False


async def _user(app: FastAPI, email: str) -> Any:
    from sqlalchemy import select

    from app.models import User

    async with app.state.sessionmaker() as session:
        return await session.scalar(select(User).where(User.email == email))


async def test_export_never_contains_secrets_or_other_users(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, bob_h: Headers
) -> None:
    await seed(api, alice_h)
    other = food(name="Секрет Боба")
    await push_ok(api, bob_h, food_op(other))
    resp = await api.get("/v1/me/export", headers=alice_h)
    text = resp.text
    assert "Секрет Боба" not in text and other["id"] not in text
    assert "bob@example.com" not in text
    assert "argon2" not in text and "password" not in text and "token" not in text
    bob_export = await export_json(api, bob_h)
    assert [f["id"] for f in bob_export["foods"]] == [other["id"]]
    assert bob_export["diary_entries"] == []


async def test_export_requires_auth_and_is_rate_limited(clean_db: str) -> None:
    from app.main import create_app
    from tests.conftest import alembic_upgrade

    await alembic_upgrade()
    app = create_app(make_settings(clean_db, EXPORT_RATE_LIMIT=2))
    async with app.router.lifespan_context(app):
        await make_user(app, "a@example.com")
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
            assert (await client.get("/v1/me/export")).status_code == 401
            login = await client.post(
                "/v1/auth/login", json={"email": "a@example.com", "password": PASSWORD}
            )
            headers = {"Authorization": f"Bearer {login.json()['access_token']}"}
            assert (await client.get("/v1/me/export", headers=headers)).status_code == 200
            assert (await client.get("/v1/me/export", headers=headers)).status_code == 200
            limited = await client.get("/v1/me/export", headers=headers)
            assert limited.status_code == 429
            assert int(limited.headers["retry-after"]) > 0


@pytest.mark.parametrize(
    "query",
    ["format=csv", "format=csv&dataset=weights", "format=json&dataset=diary", "format=xml"],
)
async def test_bad_export_parameters_are_422(
    api: httpx.AsyncClient, alice_h: Headers, query: str
) -> None:
    resp = await api.get(f"/v1/me/export?{query}", headers=alice_h)
    assert resp.status_code == 422


async def test_csv_diary_has_bom_header_and_neutralized_formulas(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, bob_h: Headers
) -> None:
    bob = await user_id_of(api_app, "bob@example.com")
    hidden = await insert_food(api_app, name="Чужое", owner=bob, status=FoodStatus.PENDING)
    shared = await insert_food(api_app, name="Каталог", status=FoodStatus.APPROVED)
    evil = food(name='=HYPERLINK("http://evil";"x")')
    snapshot = dict(SNAP)
    await push_ok(
        api,
        alice_h,
        food_op(evil),
        entry_op(entry(food_id=evil["id"], grams=100.04, nutrients_snapshot=snapshot)),
        entry_op(entry(food_id=str(hidden), grams=50.0, nutrients_snapshot=snapshot)),
        entry_op(entry(food_id=str(shared), grams=50.0, nutrients_snapshot=snapshot)),
        op("meal_slot", "lunch", meal_slot("lunch", name="Обед; с запятой")),
    )
    resp = await api.get("/v1/me/export?format=csv&dataset=diary", headers=alice_h)
    assert resp.status_code == 200
    assert resp.headers["content-type"].startswith("text/csv")
    assert resp.headers["content-disposition"].endswith('-diary.csv"')
    assert resp.content.startswith(BOM)
    lines = resp.content.decode("utf-8-sig").split("\r\n")
    assert lines[0] == (
        "date;meal_slot;meal_name;item_name;grams;kcal;protein_g;fat_g;carbs_g;"
        "fiber_g;sugar_g;salt_g;status"
    )
    rows = [line for line in lines[1:] if line]
    assert len(rows) == 3
    joined = "\n".join(rows)
    assert "'=HYPERLINK" in joined
    assert ";=HYPERLINK" not in joined
    assert "Чужое" not in joined
    assert '"Обед; с запятой"' in joined
    evil_row = next(r for r in rows if "HYPERLINK" in r)
    # grams 1 decimal, kcal whole (half up), macros 1 decimal, salt 2 decimals, absent -> empty
    assert evil_row.endswith(";100.0;124;10.3;1.0;20.0;;;0.13;confirmed")
    hidden_row = next(r for r in rows if "Каталог" not in r and "HYPERLINK" not in r)
    assert ";;50.0;" in hidden_row  # empty item name
    assert any("Каталог" in r for r in rows)


async def test_csv_water_and_isolation(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    await push_ok(api, alice_h, op("water_entry", (w := water(ml=300))["id"], w))
    await push_ok(api, bob_h, op("water_entry", (w2 := water(ml=999))["id"], w2))
    resp = await api.get("/v1/me/export?format=csv&dataset=water", headers=alice_h)
    lines = [x for x in resp.content.decode("utf-8-sig").split("\r\n") if x]
    assert lines[0] == "date;ml;created_at"
    assert len(lines) == 2 and lines[1].startswith("2026-03-10;300;")
    assert "999" not in resp.text


async def test_csv_weight_and_isolation(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    await push_ok(
        api,
        alice_h,
        weight_op(weight_entry("2026-03-02", weight_kg=81.94)),
        weight_op(weight_entry("2026-03-01", weight_kg=82.4)),
        weight_op(weight_entry("2026-02-01", weight_kg=90.0)),
        weight_op(tombstone(weight_entry("2026-02-01", weight_kg=90.0), T0 + 5), op_type="delete"),
    )
    await push_ok(api, bob_h, weight_op(weight_entry(weight_kg=123.0)))
    resp = await api.get("/v1/me/export?format=csv&dataset=weight", headers=alice_h)
    lines = [x for x in resp.content.decode("utf-8-sig").split("\r\n") if x]
    assert lines == ["date;weight_kg", "2026-03-01;82.4", "2026-03-02;81.9"]
    assert "123" not in resp.text


async def test_large_export_is_batched_and_complete(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    for _ in range(6):
        await push_ok(api, alice_h, *[entry_op(entry()) for _ in range(100)])
    body = await export_json(api, alice_h)
    assert len(body["diary_entries"]) == 600
    assert body["end"]["row_counts"]["diary_entries"] == 600


async def test_export_past_its_deadline_is_cut_off_without_the_complete_marker(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    from app.services.export.stream import (
        ExportDeadlineExceeded,
        ExportStreamConfig,
        stream_json_export,
    )

    await push_ok(api, alice_h, *[entry_op(entry()) for _ in range(100)])
    alice = await user_id_of(api_app, "alice@example.com")
    config = ExportStreamConfig(api_app.state.sessionmaker, 30_000, 60_000, max_duration_s=-1)
    from app.core.clock import utc_now

    chunks: list[bytes] = []
    with pytest.raises(ExportDeadlineExceeded):
        for _ in range(6):  # 600 rows: more than one batch
            await push_ok(api, alice_h, *[entry_op(entry()) for _ in range(100)])
        async for chunk in stream_json_export(config, alice, utc_now()):
            chunks.append(chunk)
    assert b'"complete"' not in b"".join(chunks)
