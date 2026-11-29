"""Admin moderation API: queue, decisions, fixes, concurrency tokens, visibility effects."""

import uuid
from datetime import timedelta

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import select, text
from sqlalchemy.exc import DBAPIError

from app.core.errors import Forbidden, TemporarilyUnavailable
from app.models import Food, FoodSource, FoodStatus, UserRole
from app.services.admin.foods import AdminFoodService, Reviewed
from tests.catalog_support import GTIN_A, T0, insert_food, off_product, user_id_of
from tests.conftest import MutableClock, OffStub
from tests.helpers import PASSWORD, fetch_all, make_user

H = dict[str, str]
ADMIN_C_EMAIL = "moderator@example.com"


@pytest.fixture
async def admin_c(capi: httpx.AsyncClient, catalog_app: FastAPI) -> H:
    await make_user(catalog_app, ADMIN_C_EMAIL, role=UserRole.ADMIN)
    resp = await capi.post("/v1/auth/login", json={"email": ADMIN_C_EMAIL, "password": PASSWORD})
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


async def reload(app: FastAPI, food_id: str | uuid.UUID) -> Food:
    async with app.state.sessionmaker() as session:
        found: Food | None = await session.scalar(
            select(Food).where(Food.id == uuid.UUID(str(food_id)))
        )
    assert found is not None
    return found


async def decide(
    capi: httpx.AsyncClient,
    h: H,
    food_id: uuid.UUID | str,
    action: str,
    expected: int,
    status: str = "pending",
) -> httpx.Response:
    return await capi.post(
        f"/v1/admin/foods/{food_id}/{action}",
        json={"expected_updated_at": expected, "expected_status": status},
        headers=h,
    )


async def test_queue_is_oldest_first_pending_by_default_with_author_and_units(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, admin_c: H
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    newer = await insert_food(
        catalog_app, owner=alice, status=FoodStatus.PENDING, created_at=T0 + 2000, name="Новая"
    )
    older = await insert_food(
        catalog_app,
        owner=alice,
        status=FoodStatus.PENDING,
        created_at=T0 + 1000,
        name="Старая",
        units=(("ложка", 15.0),),
    )
    await insert_food(catalog_app, status=FoodStatus.APPROVED)  # not in the queue

    resp = await capi.get("/v1/admin/foods", headers=admin_c)
    assert resp.status_code == 200
    body = resp.json()
    assert [i["id"] for i in body["items"]] == [str(older), str(newer)]
    assert body["next_cursor"] is None
    first = body["items"][0]
    assert first["author"] == {"id": str(alice), "email": "alice@example.com"}
    assert first["units"][0]["name"] == "ложка"
    assert first["plausibility"] is None
    assert first["locked"] is False
    assert first["source"] == "user"
    assert set(first) == {
        "id", "name", "brand", "gtin", "per100", "source", "status", "quality_flags",
        "created_at", "updated_at", "locked", "author", "units", "plausibility",
    }  # fmt: skip


async def test_queue_filters_and_flags_implausible_values(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H
) -> None:
    off = await insert_food(
        catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING, kcal=950, gtin=GTIN_A
    )
    rejected = await insert_food(catalog_app, source=FoodSource.ADMIN, status=FoodStatus.REJECTED)

    off_only = (await capi.get("/v1/admin/foods?source=off", headers=admin_c)).json()
    assert [i["id"] for i in off_only["items"]] == [str(off)]
    assert off_only["items"][0]["plausibility"] == "kcal"
    assert off_only["items"][0]["author"] is None
    in_rejected = (await capi.get("/v1/admin/foods?status=rejected", headers=admin_c)).json()
    assert [i["id"] for i in in_rejected["items"]] == [str(rejected)]
    assert (await capi.get("/v1/admin/foods?status=bogus", headers=admin_c)).status_code == 422
    assert (await capi.get("/v1/admin/foods?source=bogus", headers=admin_c)).status_code == 422


async def test_queue_pagination_has_no_duplicates_or_gaps(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H
) -> None:
    # Equal created_at forces the id tie-break of the keyset.
    ids = {
        str(await insert_food(catalog_app, status=FoodStatus.PENDING, created_at=T0 + n // 3))
        for n in range(7)
    }
    seen: list[str] = []
    cursor: str | None = None
    for _ in range(10):
        params = {"limit": "3", **({"cursor": cursor} if cursor else {})}
        body = (await capi.get("/v1/admin/foods", params=params, headers=admin_c)).json()
        seen += [i["id"] for i in body["items"]]
        cursor = body["next_cursor"]
        if cursor is None:
            break
    assert len(seen) == len(set(seen)) == 7
    assert set(seen) == ids


@pytest.mark.parametrize(
    "query", ["cursor=%21%21", "cursor=" + "dGVzdA", "limit=0", "limit=101", "limit=x"]
)
async def test_queue_rejects_bad_paging(capi: httpx.AsyncClient, admin_c: H, query: str) -> None:
    resp = await capi.get(f"/v1/admin/foods?{query}", headers=admin_c)
    assert resp.status_code == 422


async def test_get_one_food_and_unknown_or_malformed_ids_are_404(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H
) -> None:
    food_id = await insert_food(catalog_app, status=FoodStatus.PENDING, brand="Бренд")
    found = await capi.get(f"/v1/admin/foods/{food_id}", headers=admin_c)
    assert found.status_code == 200
    assert found.json()["brand"] == "Бренд"
    for bad in (uuid.uuid4(), "not-a-uuid"):
        assert (await capi.get(f"/v1/admin/foods/{bad}", headers=admin_c)).status_code == 404
        for action in ("approve", "reject", "hide"):
            assert (await decide(capi, admin_c, bad, action, 0)).status_code == 404
        patch = await capi.patch(
            f"/v1/admin/foods/{bad}",
            json={"expected_updated_at": 0, "expected_status": "pending", "fixes": {}},
            headers=admin_c,
        )
        assert patch.status_code == 404


DECISIONS = [("approve", "approved"), ("reject", "rejected"), ("hide", "hidden")]


@pytest.mark.parametrize(("action", "status"), DECISIONS)
async def test_a_decision_on_a_user_food_reaches_the_author_and_a_repeat_is_a_noop(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, admin_c: H, action: str, status: str
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    food_id = await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING)
    cursor = (await capi.get("/v1/sync/pull", headers=alice_c)).json()["next_cursor"]
    before = await reload(catalog_app, food_id)

    resp = await decide(capi, admin_c, food_id, action, before.updated_at)
    assert resp.status_code == 200
    assert resp.json()["status"] == status
    pulled = (await capi.get("/v1/sync/pull", params={"cursor": cursor}, headers=alice_c)).json()
    foods = [c for c in pulled["changes"] if c["entity"] == "food"]
    assert [c["data"]["status"] for c in foods] == [status]
    after = await reload(catalog_app, food_id)
    assert after.updated_at == before.updated_at  # the author's LWW clock is untouched
    assert after.server_seq is not None and before.server_seq is not None
    assert after.server_seq > before.server_seq

    again = await decide(capi, admin_c, food_id, action, before.updated_at)
    assert again.status_code == 200
    assert (await reload(catalog_app, food_id)).server_seq == after.server_seq
    empty = (
        await capi.get("/v1/sync/pull", params={"cursor": pulled["next_cursor"]}, headers=alice_c)
    ).json()
    assert empty["changes"] == []


async def test_two_moderators_cannot_overwrite_each_other_on_a_user_food(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, admin_c: H
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    food_id = await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING)
    seen = (await reload(catalog_app, food_id)).updated_at  # both moderators saw (seen, pending)

    assert (await decide(capi, admin_c, food_id, "approve", seen)).status_code == 200
    late = await decide(capi, admin_c, food_id, "reject", seen)
    assert (late.status_code, late.json()["code"]) == (409, "moderation_conflict")
    assert (await reload(catalog_app, food_id)).status is FoodStatus.APPROVED
    assert (await decide(capi, admin_c, food_id, "approve", seen)).status_code == 200  # repeat
    reversed_ = await decide(capi, admin_c, food_id, "reject", seen, "approved")
    assert reversed_.status_code == 200
    assert (await reload(catalog_app, food_id)).status is FoodStatus.REJECTED


async def test_the_reviewed_status_is_required_and_validated(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H
) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    url = f"/v1/admin/foods/{food_id}/approve"
    missing = await capi.post(url, json={"expected_updated_at": T0}, headers=admin_c)
    assert missing.status_code == 422
    bad = {"expected_updated_at": T0, "expected_status": "bogus"}
    assert (await capi.post(url, json=bad, headers=admin_c)).status_code == 422
    wrong = await decide(capi, admin_c, food_id, "approve", T0, "hidden")
    assert wrong.status_code == 409
    assert (await reload(catalog_app, food_id)).status is FoodStatus.PENDING


async def test_a_disabled_admin_cannot_complete_a_decision(
    catalog_app: FastAPI, admin_c: H
) -> None:
    """Disabled after the token was checked: the service re-checks inside its transaction."""
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    admin = await user_id_of(catalog_app, ADMIN_C_EMAIL)
    async with catalog_app.state.engine.begin() as conn:
        await conn.execute(text("UPDATE users SET status = 'disabled' WHERE id = :u"), {"u": admin})
    service = AdminFoodService(
        catalog_app.state.sessionmaker, catalog_app.state.clock, timedelta(hours=1)
    )
    reviewed = Reviewed(T0, FoodStatus.PENDING)
    with pytest.raises(Forbidden):
        await service.approve(admin, food_id, reviewed)
    with pytest.raises(Forbidden):
        await service.fix(admin, food_id, reviewed, {"name": "X"})
    assert (await reload(catalog_app, food_id)).status is FoodStatus.PENDING


async def test_admin_requests_are_rate_limited_per_admin(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: H
) -> None:
    limit = api_app.state.settings.ADMIN_RATE_LIMIT
    codes = [
        (await api.get("/v1/admin/foods?limit=1", headers=admin_h)).status_code
        for _ in range(limit + 1)
    ]
    assert codes[:limit] == [200] * limit
    assert codes[limit] == 429


async def test_stale_expected_updated_at_is_a_409_and_changes_nothing(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H
) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    for action in ("approve", "reject", "hide"):
        resp = await decide(capi, admin_c, food_id, action, T0 - 1)
        assert resp.status_code == 409
        assert resp.json()["code"] == "moderation_conflict"
    patch = await capi.patch(
        f"/v1/admin/foods/{food_id}",
        json={"expected_updated_at": T0 - 1, "expected_status": "pending", "fixes": {"name": "X"}},
        headers=admin_c,
    )
    assert patch.status_code == 409
    found = await reload(catalog_app, food_id)
    assert (found.status, found.updated_at, found.name) == (FoodStatus.PENDING, T0, "Овсянка")


async def test_implausible_values_cannot_be_approved_but_can_be_fixed(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H
) -> None:
    food_id = await insert_food(
        catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING, kcal=950
    )
    refused = await decide(capi, admin_c, food_id, "approve", T0)
    assert refused.status_code == 422
    assert refused.json()["code"] == "moderation_invalid"
    assert (await reload(catalog_app, food_id)).status is FoodStatus.PENDING

    fixed = await capi.patch(
        f"/v1/admin/foods/{food_id}",
        json={
            "expected_updated_at": T0,
            "expected_status": "pending",
            "fixes": {"kcal": 120.0, "brand": None, "name": "Йогурт"},
        },
        headers=admin_c,
    )
    assert fixed.status_code == 200, fixed.text
    body = fixed.json()
    assert (body["status"], body["locked"], body["per100"]["kcal"], body["name"]) == (
        "approved",
        True,
        120.0,
        "Йогурт",
    )
    assert body["updated_at"] > T0
    assert body["plausibility"] is None


@pytest.mark.parametrize(
    "fixes",
    [
        {"kcal": 950.0},
        {"kcal": None},
        {"name": None},
        {"name": "   "},
        {"kcal": -1},
        {"kcal": "lots"},
        {"status": "approved"},
        {"source": "admin"},
        {"created_by": "x"},
    ],
)
async def test_bad_fixes_are_422_and_change_nothing(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H, fixes: dict[str, object]
) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    resp = await capi.patch(
        f"/v1/admin/foods/{food_id}",
        json={"expected_updated_at": T0, "expected_status": "pending", "fixes": fixes},
        headers=admin_c,
    )
    assert resp.status_code == 422
    found = await reload(catalog_app, food_id)
    assert (found.status, found.kcal, found.locked_at) == (FoodStatus.PENDING, 100.0, None)


async def test_user_foods_cannot_be_fixed(
    capi: httpx.AsyncClient, catalog_app: FastAPI, alice_c: H, admin_c: H
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    food_id = await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING)
    resp = await capi.patch(
        f"/v1/admin/foods/{food_id}",
        json={"expected_updated_at": T0, "expected_status": "pending", "fixes": {"name": "Чужое"}},
        headers=admin_c,
    )
    assert resp.status_code == 422
    assert (await reload(catalog_app, food_id)).name == "Овсянка"


async def test_decision_bodies_are_strict(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H
) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    url = f"/v1/admin/foods/{food_id}/approve"
    assert (await capi.post(url, json={}, headers=admin_c)).status_code == 422
    assert (
        await capi.post(
            url, json={"expected_updated_at": -1, "expected_status": "pending"}, headers=admin_c
        )
    ).status_code == 422
    extra = {"expected_updated_at": T0, "expected_status": "pending", "status": "hidden"}
    assert (await capi.post(url, json=extra, headers=admin_c)).status_code == 422


async def test_hiding_an_off_food_makes_the_barcode_unknown(
    capi: httpx.AsyncClient, alice_c: H, admin_c: H, off_stub: OffStub, catalog_app: FastAPI
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    first = await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)
    assert first.status_code == 200
    food = first.json()["food"]

    resp = await decide(capi, admin_c, food["id"], "hide", food["updated_at"], "approved")
    assert resp.status_code == 200
    assert resp.json()["status"] == "hidden"
    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 404
    assert off_stub.calls == 1


async def test_rejecting_removes_the_food_from_the_pending_queue(
    capi: httpx.AsyncClient, catalog_app: FastAPI, admin_c: H, clock: MutableClock
) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.ADMIN, status=FoodStatus.PENDING)
    assert (await decide(capi, admin_c, food_id, "reject", T0)).status_code == 200
    queue = (await capi.get("/v1/admin/foods", headers=admin_c)).json()
    assert queue["items"] == []
    rows = await fetch_all(catalog_app, f"SELECT status::text FROM foods WHERE id = '{food_id}'")  # noqa: S608
    assert rows[0][0] == "rejected"


async def test_a_deadlock_in_a_decision_is_a_temporary_failure(
    catalog_app: FastAPI, admin_c: H, monkeypatch: pytest.MonkeyPatch
) -> None:
    class FakeDriverError(Exception):
        sqlstate = "40P01"

    async def deadlocked(*_: object, **__: object) -> bool:
        raise DBAPIError("UPDATE foods", {}, FakeDriverError())

    monkeypatch.setattr("app.services.catalog.moderation.approve", deadlocked)
    admin = await user_id_of(catalog_app, ADMIN_C_EMAIL)
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    service = AdminFoodService(
        catalog_app.state.sessionmaker, catalog_app.state.clock, timedelta(hours=1)
    )
    with pytest.raises(TemporarilyUnavailable):
        await service.approve(admin, food_id, Reviewed(T0, FoodStatus.PENDING))
