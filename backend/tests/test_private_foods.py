"""Private-by-default user foods (ADR-0013): status derivation, privacy, admin invisibility."""

import json
import uuid
from pathlib import Path

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import select, text
from sqlalchemy.exc import IntegrityError

from app.models import Food, FoodStatus, UserRole
from app.services.sync.catalog import derive_user_food_status
from tests.catalog_support import GTIN_A, T0, insert_food, off_product, user_id_of
from tests.conftest import OffStub
from tests.helpers import PASSWORD, fetch_all, fetch_scalar, make_user
from tests.sync_support import JSON, food, food_op, pull_all, push, push_ok

H = dict[str, str]
TRANSITIONS = (
    Path(__file__).resolve().parents[2] / "contracts" / "catalog" / "share-transitions.json"
)
ADMIN_EMAIL = "moderator@example.com"


def _cases() -> list[JSON]:
    cases: list[JSON] = json.loads(TRANSITIONS.read_text(encoding="utf-8"))["cases"]
    return cases


@pytest.mark.parametrize("case", _cases(), ids=lambda c: str(c["name"]))
def test_share_transition_table(case: JSON) -> None:
    stored = case["stored"]
    row = (
        None
        if stored is None
        else Food(status=FoodStatus(stored["status"]), share_requested=stored["share_requested"])
    )
    got = derive_user_food_status(
        row, changed=case["content_changed"], share=case["share_requested"]
    )
    assert got.value == case["expected_status"]


async def _state(app: FastAPI) -> tuple[str, bool, int]:
    [row] = await fetch_all(app, "SELECT status::text, share_requested, server_seq FROM foods")
    return str(row[0]), bool(row[1]), int(row[2])


async def _set(app: FastAPI, status: str, share: bool) -> None:
    async with app.state.engine.begin() as conn:
        await conn.execute(
            text("UPDATE foods SET status = CAST(:s AS food_status), share_requested = :f"),
            {"s": status, "f": share},
        )


# ---- sync push ----


@pytest.mark.parametrize(
    ("extra", "status", "flag"),
    [
        ({}, "private", False),
        ({"share_requested": False}, "private", False),
        ({"share_requested": None}, "private", False),
        ({"share_requested": True}, "pending", True),
    ],
)
async def test_new_food_is_private_unless_shared(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: H, extra: JSON, status: str, flag: bool
) -> None:
    await push_ok(api, alice_h, food_op(food(**extra)))
    assert (await _state(api_app))[:2] == (status, flag)
    [change] = await pull_all(api, alice_h)
    assert change["data"]["status"] == status
    assert change["data"]["share_requested"] is flag


async def test_share_flag_must_be_a_real_boolean(api: httpx.AsyncClient, alice_h: H) -> None:
    for bad in ("true", 1, "yes"):
        resp = await push(api, alice_h, [food_op(food(share_requested=bad))])
        assert resp.status_code == 422 or resp.json()["results"][0]["status"] == "rejected"
    assert await pull_all(api, alice_h) == []


async def test_withdrawing_makes_the_food_private_with_a_new_seq(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: H
) -> None:
    f = food(share_requested=True)
    await push_ok(api, alice_h, food_op(f))
    pending_seq = (await _state(api_app))[2]
    await push_ok(api, alice_h, food_op({**f, "share_requested": False, "updated_at": T0 + 1}))
    status, flag, seq = await _state(api_app)
    assert (status, flag) == ("private", False)
    assert seq > pending_seq
    [change] = [c for c in await pull_all(api, alice_h) if c["entity"] == "food"]
    assert change["data"]["status"] == "private"


async def test_null_flag_keeps_the_stored_one(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: H
) -> None:
    f = food(share_requested=True)
    await push_ok(api, alice_h, food_op(f))
    await _set(api_app, "approved", True)
    absent = {k: v for k, v in f.items() if k != "share_requested"}
    await push_ok(api, alice_h, food_op({**absent, "updated_at": T0 + 1}))
    assert (await _state(api_app))[:2] == ("approved", True)
    await push_ok(api, alice_h, food_op({**f, "share_requested": None, "updated_at": T0 + 2}))
    assert (await _state(api_app))[:2] == ("approved", True)


async def test_editing_shared_content_goes_back_to_review_but_unshared_stays_private(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: H
) -> None:
    f = food(share_requested=True)
    await push_ok(api, alice_h, food_op(f))
    await _set(api_app, "approved", True)
    await push_ok(api, alice_h, food_op({**f, "name": "Другая", "updated_at": T0 + 1}))
    assert (await _state(api_app))[:2] == ("pending", True)
    # Not shared: edits never reach moderation.
    private = food()
    await push_ok(api, alice_h, food_op(private))
    await push_ok(api, alice_h, food_op({**private, "name": "Ещё", "updated_at": T0 + 1}))
    rows = await fetch_all(api_app, "SELECT status::text FROM foods WHERE name = 'Ещё'")
    assert [r[0] for r in rows] == ["private"]


async def test_resubmitting_a_rejected_food_goes_through_private_to_pending(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: H
) -> None:
    f = food(share_requested=True)
    await push_ok(api, alice_h, food_op(f))
    await _set(api_app, "rejected", True)
    await push_ok(api, alice_h, food_op({**f, "share_requested": False, "updated_at": T0 + 1}))
    assert (await _state(api_app))[:2] == ("private", False)
    await push_ok(api, alice_h, food_op({**f, "share_requested": True, "updated_at": T0 + 2}))
    assert (await _state(api_app))[:2] == ("pending", True)


async def test_hidden_is_sticky_for_any_share_change(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: H
) -> None:
    f = food(share_requested=True)
    await push_ok(api, alice_h, food_op(f))
    await _set(api_app, "hidden", True)
    for at, flag in ((1, False), (2, True)):
        await push_ok(api, alice_h, food_op({**f, "share_requested": flag, "updated_at": T0 + at}))
        assert (await _state(api_app))[0] == "hidden"


# ---- privacy of private foods ----


async def test_private_food_is_visible_only_to_its_author(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, bob_c: H, off_stub: OffStub
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    private = await insert_food(
        catalog_app, owner=alice, status=FoodStatus.PRIVATE, name="Секретный", gtin=GTIN_A
    )
    ids = {"ids": str(private)}
    mine = (await capi.get("/v1/foods", params=ids, headers=alice_c)).json()
    assert [f["status"] for f in mine["foods"]] == ["private"]
    assert mine["foods"][0]["owned"] is True
    theirs = (await capi.get("/v1/foods", params=ids, headers=bob_c)).json()
    assert theirs == {"foods": [], "missing": [str(private)]}

    search = {"q": "Секретный"}
    found = (await capi.get("/v1/foods/search", params=search, headers=alice_c)).json()
    assert [f["name"] for f in found["foods"]] == ["Секретный"]
    other = (await capi.get("/v1/foods/search", params=search, headers=bob_c)).json()
    assert other["foods"] == []

    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 200
    off_stub.set_product(GTIN_A, off_product())
    # No GTIN poisoning: Bob gets the OFF product, never Alice's private food.
    bobs = (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=bob_c)).json()
    assert bobs["food"]["name"] == "Йогурт"
    assert bobs["food"]["owned"] is False


async def test_private_food_is_not_in_other_users_pull(
    api: httpx.AsyncClient, alice_h: H, bob_h: H
) -> None:
    await push_ok(api, alice_h, food_op(food()))
    assert len(await pull_all(api, alice_h)) == 1
    assert await pull_all(api, bob_h) == []


# ---- admin ----


@pytest.fixture
async def admin_c(capi: httpx.AsyncClient, catalog_app: FastAPI) -> H:
    await make_user(catalog_app, ADMIN_EMAIL, role=UserRole.ADMIN)
    resp = await capi.post("/v1/auth/login", json={"email": ADMIN_EMAIL, "password": PASSWORD})
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


async def _private_food(app: FastAPI) -> uuid.UUID:
    alice = await user_id_of(app, "alice@example.com")
    return await insert_food(app, owner=alice, status=FoodStatus.PRIVATE)


async def test_admin_never_lists_private_foods(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, admin_c: H
) -> None:
    private = await _private_food(catalog_app)
    queue = (await capi.get("/v1/admin/foods", headers=admin_c)).json()
    assert queue["items"] == []
    for status in ("pending", "approved", "rejected", "hidden"):
        body = (
            await capi.get("/v1/admin/foods", params={"status": status}, headers=admin_c)
        ).json()
        assert str(private) not in [i["id"] for i in body["items"]]
    resp = await capi.get("/v1/admin/foods", params={"status": "private"}, headers=admin_c)
    assert resp.status_code == 422


async def test_admin_does_not_see_a_hidden_food_whose_author_withdrew_the_request(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, admin_c: H
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    shown = await insert_food(catalog_app, owner=alice, status=FoodStatus.HIDDEN, name="Скрытый")
    withdrawn = await insert_food(
        catalog_app, owner=alice, status=FoodStatus.HIDDEN, name="Отозванный"
    )
    async with catalog_app.state.engine.begin() as conn:
        await conn.execute(
            text("UPDATE foods SET share_requested = true WHERE id = :i"), {"i": shown}
        )
    queue = (await capi.get("/v1/admin/foods", params={"status": "hidden"}, headers=admin_c)).json()
    assert [i["id"] for i in queue["items"]] == [str(shown)]
    assert (await capi.get(f"/v1/admin/foods/{shown}", headers=admin_c)).status_code == 200
    assert (await capi.get(f"/v1/admin/foods/{withdrawn}", headers=admin_c)).status_code == 404


async def test_admin_get_and_decisions_on_private_food_are_404(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, admin_c: H
) -> None:
    private = await _private_food(catalog_app)
    food_row = await _reload(catalog_app, private)
    assert (await capi.get(f"/v1/admin/foods/{private}", headers=admin_c)).status_code == 404
    for action in ("approve", "reject", "hide", "fix"):
        body: JSON = {"expected_updated_at": food_row.updated_at, "expected_status": "pending"}
        if action == "fix":
            body["fixes"] = {"name": "X"}
        resp = await capi.post(f"/v1/admin/foods/{private}/{action}", json=body, headers=admin_c)
        assert resp.status_code == 404, action
    assert (await _reload(catalog_app, private)).status is FoodStatus.PRIVATE
    named = {"expected_updated_at": 0, "expected_status": "private"}
    resp = await capi.post(f"/v1/admin/foods/{private}/approve", json=named, headers=admin_c)
    assert resp.status_code == 422


async def test_withdrawing_during_review_conflicts_with_the_decision(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, admin_c: H
) -> None:
    f = food(share_requested=True)
    await push_ok(capi, alice_c, food_op(f))
    [row] = (await capi.get("/v1/admin/foods", headers=admin_c)).json()["items"]
    assert row["id"] == f["id"]
    await push_ok(capi, alice_c, food_op({**f, "share_requested": False, "updated_at": T0 + 5}))
    resp = await capi.post(
        f"/v1/admin/foods/{f['id']}/approve",
        json={"expected_updated_at": row["updated_at"], "expected_status": "pending"},
        headers=admin_c,
    )
    assert resp.status_code == 409
    assert (await _reload(catalog_app, uuid.UUID(f["id"]))).status is FoodStatus.PRIVATE


async def test_submitted_food_reaches_the_queue_and_approval_reaches_the_author(
    capi: httpx.AsyncClient, alice_c: H, admin_c: H
) -> None:
    f = food(share_requested=True)
    await push_ok(capi, alice_c, food_op(f))
    [row] = (await capi.get("/v1/admin/foods", headers=admin_c)).json()["items"]
    assert row["status"] == "pending"
    resp = await capi.post(
        f"/v1/admin/foods/{f['id']}/approve",
        json={"expected_updated_at": row["updated_at"], "expected_status": "pending"},
        headers=admin_c,
    )
    assert resp.status_code == 200
    [change] = [c for c in await pull_all(capi, alice_c) if c["entity"] == "food"]
    assert (change["data"]["status"], change["data"]["share_requested"]) == ("approved", True)


async def _reload(app: FastAPI, food_id: uuid.UUID) -> Food:
    async with app.state.sessionmaker() as session:
        row = await session.scalar(select(Food).where(Food.id == food_id))
    assert row is not None
    return row


# ---- schema CHECKs ----

_USER_ROW = (
    "INSERT INTO foods (id, name, kcal, protein, fat, carbs, source, status, share_requested, "
    "created_at, updated_at, server_seq, last_op_id) VALUES (gen_random_uuid(), 'f', 1, 0, 0, 0, "
    "'{source}', '{status}', {share}, 1, 1, {seq}, {op})"
)


def _row(source: str, status: str, share: bool) -> str:
    user = source == "user"
    return _USER_ROW.format(
        source=source,
        status=status,
        share=str(share).lower(),
        seq=1 if user else "NULL",
        op="gen_random_uuid()" if user else "NULL",
    )


@pytest.mark.parametrize(
    ("source", "status", "share"),
    [
        ("off", "private", False),  # private is for user foods only
        ("admin", "private", False),
        ("off", "approved", True),  # only user foods can be shared
        ("user", "pending", False),  # moderation needs a request
        ("user", "approved", False),
        ("user", "rejected", False),
        ("user", "private", True),  # a requested food is not private
    ],
)
async def test_check_constraints_reject_inconsistent_rows(
    api_app: FastAPI, source: str, status: str, share: bool
) -> None:
    async with api_app.state.engine.connect() as conn:
        with pytest.raises(IntegrityError):
            await conn.execute(text(_row(source, status, share)))


@pytest.mark.parametrize(
    ("source", "status", "share"),
    [
        ("user", "private", False),
        ("user", "hidden", False),
        ("user", "hidden", True),
        ("user", "pending", True),
        ("user", "approved", True),
        ("admin", "approved", False),
    ],
)
async def test_check_constraints_accept_consistent_rows(
    api_app: FastAPI, source: str, status: str, share: bool
) -> None:
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text(_row(source, status, share)))


async def test_moderation_queue_index_excludes_private(api_app: FastAPI) -> None:
    definition = await fetch_scalar(
        api_app,
        "SELECT indexdef FROM pg_indexes WHERE indexname = 'ix_foods_moderation_queue'",
    )
    assert "private" in definition and "approved" in definition


async def test_export_carries_the_share_flag(api: httpx.AsyncClient, alice_h: H) -> None:
    f = food(share_requested=True)
    await push_ok(api, alice_h, food_op(f), food_op(food(name="Тайное")))
    resp = await api.get("/v1/me/export", headers=alice_h)
    assert resp.status_code == 200, resp.text
    flags = {x["name"]: (x["status"], x["share_requested"]) for x in resp.json()["foods"]}
    assert flags == {"Овсянка": ("pending", True), "Тайное": ("private", False)}
