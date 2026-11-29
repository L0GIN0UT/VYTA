"""Moderation service: approve / reject / hide / lock_and_fix and their effect on the catalog."""

import uuid

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import select

from app.core.errors import FoodNotFound
from app.core.ids import uuid7
from app.models import Food, FoodSource, FoodStatus
from app.services.catalog import moderation
from app.services.catalog.moderation import ModerationError
from tests.catalog_support import GTIN_A, T0, insert_food, mismatching_off_product, user_id_of
from tests.conftest import MutableClock, OffStub
from tests.helpers import fetch_all

H = dict[str, str]


async def apply(app: FastAPI, action: str, food_id: uuid.UUID, *args: object) -> None:
    async with app.state.sessionmaker() as session, session.begin():
        await getattr(moderation, action)(session, food_id, *args)


async def reload(app: FastAPI, food_id: uuid.UUID) -> Food:
    async with app.state.sessionmaker() as session:
        food: Food | None = await session.scalar(select(Food).where(Food.id == food_id))
    assert food is not None
    return food


async def test_unknown_food_is_not_found(catalog_app: FastAPI) -> None:
    for action in ("approve", "reject", "hide"):
        with pytest.raises(FoodNotFound):
            await apply(catalog_app, action, uuid7())


async def test_approve_reject_hide_change_status(catalog_app: FastAPI) -> None:
    food_id = await insert_food(catalog_app, status=FoodStatus.PENDING, source=FoodSource.ADMIN)
    await apply(catalog_app, "approve", food_id)
    assert (await reload(catalog_app, food_id)).status is FoodStatus.APPROVED
    await apply(catalog_app, "reject", food_id)
    assert (await reload(catalog_app, food_id)).status is FoodStatus.REJECTED
    await apply(catalog_app, "hide", food_id)
    assert (await reload(catalog_app, food_id)).status is FoodStatus.HIDDEN


async def test_approving_implausible_values_is_refused(catalog_app: FastAPI) -> None:
    food_id = await insert_food(
        catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING, kcal=950
    )
    with pytest.raises(ModerationError):
        await apply(catalog_app, "approve", food_id)
    assert (await reload(catalog_app, food_id)).status is FoodStatus.PENDING


async def test_decision_on_a_user_food_reaches_the_author_via_pull(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    food_id = await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING)
    before = (await capi.get("/v1/sync/pull", headers=alice_c)).json()
    cursor = before["next_cursor"]

    await apply(catalog_app, "approve", food_id)
    after = (await capi.get("/v1/sync/pull", params={"cursor": cursor}, headers=alice_c)).json()
    foods = [c for c in after["changes"] if c["entity"] == "food"]
    assert [c["data"]["status"] for c in foods] == ["approved"]


async def test_hidden_off_food_disappears_and_is_not_resurrected_by_a_refetch(
    capi: httpx.AsyncClient,
    alice_c: H,
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    from tests.catalog_support import off_product

    off_stub.set_product(GTIN_A, off_product())
    first = await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)
    food_id = uuid.UUID(first.json()["food"]["id"])
    await apply(catalog_app, "hide", food_id)

    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 404
    assert off_stub.calls == 2  # re-checked once, then negative-cached: the row stays hidden
    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 404
    assert off_stub.calls == 2
    clock.advance(days=8)
    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 404
    assert (await reload(catalog_app, food_id)).status is FoodStatus.HIDDEN


async def test_lock_and_fix_approves_a_quarantined_food_and_survives_refresh(
    capi: httpx.AsyncClient,
    alice_c: H,
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    off_stub.set_product(GTIN_A, mismatching_off_product())
    draft = await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)
    assert draft.json()["result"] == "needs_review"
    (row,) = await fetch_all(catalog_app, "SELECT id FROM foods")

    await apply(
        catalog_app, "lock_and_fix", row[0], {"kcal": 120.0, "name": "  Напиток\x00 "}, clock.now
    )
    food = await reload(catalog_app, row[0])
    assert (food.status, food.kcal, food.name) == (FoodStatus.APPROVED, 120.0, "Напиток")
    assert food.locked_at is not None and food.locked_at > T0

    # Visible now, and a later refresh never overwrites the moderator's values.
    clock.advance(days=40)
    off_stub.set_product(GTIN_A, mismatching_off_product())
    served = await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)
    assert served.json()["food"]["per100"]["kcal"] == 120.0
    assert (await reload(catalog_app, row[0])).kcal == 120.0


@pytest.mark.parametrize(
    "fixes",
    [
        {"kcal": 950.0},  # implausible
        {"kcal": None},  # required
        {"protein": -1.0},
        {"fat": float("nan")},
        {"name": "  "},
        {"unknown": 1},
        {"status": "approved"},
    ],
)
async def test_lock_and_fix_rejects_bad_fixes(
    catalog_app: FastAPI, clock: MutableClock, fixes: dict[str, object]
) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    with pytest.raises(ModerationError):
        await apply(catalog_app, "lock_and_fix", food_id, fixes, clock.now)
    food = await reload(catalog_app, food_id)
    assert (food.status, food.kcal, food.locked_at) == (FoodStatus.PENDING, 100.0, None)


async def test_user_foods_cannot_be_fixed_by_moderators(
    catalog_app: FastAPI, alice_c: H, clock: MutableClock
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    food_id = await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING)
    with pytest.raises(ModerationError):
        await apply(catalog_app, "lock_and_fix", food_id, {"name": "x" * 3}, clock.now)
