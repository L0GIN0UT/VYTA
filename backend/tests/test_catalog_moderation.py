"""Moderation service: approve / reject / hide / lock_and_fix and their effect on the catalog."""

import asyncio
import uuid
from datetime import timedelta
from typing import Any

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import select

from app.core.errors import FoodNotFound, ModerationConflict
from app.core.ids import uuid7
from app.models import Food, FoodSource, FoodStatus
from app.services.catalog import moderation
from app.services.catalog.moderation import ModerationError
from tests.catalog_support import (
    GTIN_A,
    T0,
    insert_food,
    mismatching_off_product,
    off_product,
    user_id_of,
)
from tests.conftest import MutableClock, OffStub
from tests.helpers import fetch_all, make_user
from tests.sync_support import food, food_op, push_ok

H = dict[str, str]


async def reload(app: FastAPI, food_id: uuid.UUID) -> Food:
    async with app.state.sessionmaker() as session:
        found: Food | None = await session.scalar(select(Food).where(Food.id == food_id))
    assert found is not None
    return found


async def apply(
    app: FastAPI,
    clock: MutableClock,
    action: str,
    food_id: uuid.UUID,
    *,
    fixes: dict[str, Any] | None = None,
    expected: int | None = None,
    expected_status: FoodStatus | None = None,
) -> None:
    """Run one moderation action as a reviewer who has just looked at the current version."""
    if expected is None or expected_status is None:
        current = await reload(app, food_id)
        expected = current.updated_at if expected is None else expected
        expected_status = current.status if expected_status is None else expected_status
    args: list[Any] = [food_id, expected, expected_status]
    if fixes is not None:
        args.append(fixes)
    args.append(clock.now)
    if action in {"reject", "hide"}:
        args.append(timedelta(hours=168))  # CATALOG_NOT_FOUND_TTL_H default
    async with app.state.sessionmaker() as session, session.begin():
        await getattr(moderation, action)(session, *args)


async def test_unknown_food_is_not_found(catalog_app: FastAPI, clock: MutableClock) -> None:
    for action in ("approve", "reject", "hide"):
        with pytest.raises(FoodNotFound):
            await apply(
                catalog_app,
                clock,
                action,
                uuid7(),
                expected=0,
                expected_status=FoodStatus.PENDING,
            )


async def test_approve_reject_hide_change_status(catalog_app: FastAPI, clock: MutableClock) -> None:
    food_id = await insert_food(catalog_app, status=FoodStatus.PENDING, source=FoodSource.ADMIN)
    await apply(catalog_app, clock, "approve", food_id)
    assert (await reload(catalog_app, food_id)).status is FoodStatus.APPROVED
    await apply(catalog_app, clock, "reject", food_id)
    assert (await reload(catalog_app, food_id)).status is FoodStatus.REJECTED
    await apply(catalog_app, clock, "hide", food_id)
    assert (await reload(catalog_app, food_id)).status is FoodStatus.HIDDEN


async def test_decision_on_a_reviewed_version_only(
    catalog_app: FastAPI, clock: MutableClock
) -> None:
    food_id = await insert_food(catalog_app, status=FoodStatus.PENDING, source=FoodSource.OFF)
    reviewed = (await reload(catalog_app, food_id)).updated_at
    clock.advance(minutes=1)
    await apply(catalog_app, clock, "reject", food_id, expected=reviewed)  # decision 1 bumps
    for action in ("approve", "reject", "hide"):
        with pytest.raises(ModerationConflict):
            await apply(catalog_app, clock, action, food_id, expected=reviewed)
    with pytest.raises(ModerationConflict):
        await apply(catalog_app, clock, "lock_and_fix", food_id, expected=reviewed, fixes={})
    assert (await reload(catalog_app, food_id)).status is FoodStatus.REJECTED


async def test_decisions_on_catalog_rows_bump_updated_at(
    catalog_app: FastAPI, clock: MutableClock
) -> None:
    food_id = await insert_food(catalog_app, status=FoodStatus.PENDING, source=FoodSource.OFF)
    clock.advance(minutes=5)
    await apply(catalog_app, clock, "approve", food_id)
    assert (await reload(catalog_app, food_id)).updated_at > T0


async def test_approving_implausible_values_is_refused(
    catalog_app: FastAPI, clock: MutableClock
) -> None:
    food_id = await insert_food(
        catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING, kcal=950
    )
    with pytest.raises(ModerationError):
        await apply(catalog_app, clock, "approve", food_id)
    assert (await reload(catalog_app, food_id)).status is FoodStatus.PENDING


async def test_decision_on_a_user_food_reaches_the_author_via_pull(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI, clock: MutableClock
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    food_id = await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING)
    before = (await capi.get("/v1/sync/pull", headers=alice_c)).json()
    cursor = before["next_cursor"]
    original = await reload(catalog_app, food_id)

    await apply(catalog_app, clock, "approve", food_id)
    after = (await capi.get("/v1/sync/pull", params={"cursor": cursor}, headers=alice_c)).json()
    foods = [c for c in after["changes"] if c["entity"] == "food"]
    assert [c["data"]["status"] for c in foods] == ["approved"]
    # updated_at is the author's LWW clock: moderation must not move it.
    assert (await reload(catalog_app, food_id)).updated_at == original.updated_at


async def test_hidden_off_food_disappears_and_is_not_resurrected_by_a_refetch(
    capi: httpx.AsyncClient,
    alice_c: H,
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    first = await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)
    food_id = uuid.UUID(first.json()["food"]["id"])
    await apply(catalog_app, clock, "hide", food_id)

    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 404
    assert off_stub.calls == 1  # hiding negative-caches the code: no new upstream request
    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 404
    assert off_stub.calls == 1
    clock.advance(days=8)  # cache expired: OFF is asked again, the hidden row still wins
    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 404
    assert off_stub.calls == 2
    assert (await reload(catalog_app, food_id)).status is FoodStatus.HIDDEN


@pytest.mark.parametrize("action", ["reject", "hide"])
async def test_rejecting_a_quarantined_food_drops_its_cached_draft(
    capi: httpx.AsyncClient,
    alice_c: H,
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
    action: str,
) -> None:
    off_stub.set_product(GTIN_A, mismatching_off_product())
    draft = await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)
    assert draft.json()["result"] == "needs_review"
    (row,) = await fetch_all(catalog_app, "SELECT id FROM foods")

    await apply(catalog_app, clock, action, row[0])
    (lookup,) = await fetch_all(
        catalog_app, "SELECT outcome::text, payload IS NULL FROM barcode_lookups"
    )
    assert tuple(lookup) == ("not_found", True)
    assert (await capi.get(f"/v1/foods/by-gtin/{GTIN_A}", headers=alice_c)).status_code == 404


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
        catalog_app, clock, "lock_and_fix", row[0], fixes={"kcal": 120.0, "name": "  Напиток\x00 "}
    )
    found = await reload(catalog_app, row[0])
    assert (found.status, found.kcal, found.name) == (FoodStatus.APPROVED, 120.0, "Напиток")
    assert found.locked_at is not None and found.locked_at > T0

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
        {"protein": "lots"},  # not a number
        {"fat": [1]},
    ],
)
async def test_lock_and_fix_rejects_bad_fixes(
    catalog_app: FastAPI, clock: MutableClock, fixes: dict[str, object]
) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    with pytest.raises(ModerationError):
        await apply(catalog_app, clock, "lock_and_fix", food_id, fixes=fixes)
    found = await reload(catalog_app, food_id)
    assert (found.status, found.kcal, found.locked_at) == (FoodStatus.PENDING, 100.0, None)


async def test_user_foods_cannot_be_fixed_by_moderators(
    catalog_app: FastAPI, alice_c: H, clock: MutableClock
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    food_id = await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING)
    with pytest.raises(ModerationError):
        await apply(catalog_app, clock, "lock_and_fix", food_id, fixes={"name": "xxx"})


async def test_moderation_and_push_of_the_same_food_do_not_deadlock(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI, clock: MutableClock
) -> None:
    """push locks the author's counter row first, then the food; moderation must do the same."""
    for round_ in range(6):
        payload = food(name=f"Каша {round_}", share_requested=True)
        await push_ok(capi, alice_c, food_op(payload))
        food_id = uuid.UUID(payload["id"])
        reviewed = (await reload(catalog_app, food_id)).updated_at
        edit = food(payload["id"], name=f"Каша {round_} v2", updated_at=reviewed + 1000)

        async def moderate(food_id: uuid.UUID = food_id, reviewed: int = reviewed) -> str:
            try:
                await apply(catalog_app, clock, "approve", food_id, expected=reviewed)
            except ModerationConflict:
                return "changed"
            return "approved"

        outcome, edited = await asyncio.wait_for(
            asyncio.gather(moderate(), push_ok(capi, alice_c, food_op(edit))), timeout=30
        )
        assert outcome in {"approved", "changed"}
        assert edited[0]["status"] in {"applied", "stale"}
        final = await reload(catalog_app, food_id)
        # An edit always sends the food back to moderation, whichever order the two ran in.
        assert final.name.endswith("v2") or final.status is FoodStatus.APPROVED


@pytest.mark.parametrize("action", ["approve", "reject", "hide"])
async def test_repeating_a_decision_on_a_user_food_is_a_noop(
    catalog_app: FastAPI, clock: MutableClock, action: str
) -> None:
    owner = (await make_user(catalog_app, "noop@example.com")).id
    status = {
        "approve": FoodStatus.APPROVED,
        "reject": FoodStatus.REJECTED,
        "hide": FoodStatus.HIDDEN,
    }[action]
    food_id = await insert_food(catalog_app, owner=owner, status=FoodStatus.PENDING)
    await apply(catalog_app, clock, action, food_id)
    first = await reload(catalog_app, food_id)
    (state,) = await fetch_all(
        catalog_app,
        f"SELECT last_seq FROM user_sync_state WHERE user_id = '{owner}'",  # noqa: S608
    )
    assert first.status is status

    clock.advance(minutes=1)
    await apply(catalog_app, clock, action, food_id)
    second = await reload(catalog_app, food_id)
    (state_after,) = await fetch_all(
        catalog_app,
        f"SELECT last_seq FROM user_sync_state WHERE user_id = '{owner}'",  # noqa: S608
    )
    assert (second.server_seq, second.updated_at, second.server_updated_at) == (
        first.server_seq,
        first.updated_at,
        first.server_updated_at,
    )
    assert tuple(state_after) == tuple(state)


async def test_noop_decision_on_a_catalog_row_does_not_bump_updated_at(
    catalog_app: FastAPI, clock: MutableClock
) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    await apply(catalog_app, clock, "approve", food_id)
    approved = await reload(catalog_app, food_id)
    clock.advance(minutes=1)
    await apply(catalog_app, clock, "approve", food_id)
    assert (await reload(catalog_app, food_id)).updated_at == approved.updated_at


async def test_stale_noop_is_still_a_conflict(catalog_app: FastAPI, clock: MutableClock) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    await apply(catalog_app, clock, "approve", food_id, expected=T0)
    clock.advance(minutes=1)
    with pytest.raises(ModerationConflict):
        await apply(catalog_app, clock, "approve", food_id, expected=T0)


async def test_conflict_changes_nothing(catalog_app: FastAPI, clock: MutableClock) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    with pytest.raises(ModerationConflict):
        await apply(catalog_app, clock, "reject", food_id, expected=T0 - 1)
    found = await reload(catalog_app, food_id)
    assert (found.status, found.updated_at) == (FoodStatus.PENDING, T0)


async def test_two_moderators_on_the_same_user_food_do_not_overwrite_each_other(
    catalog_app: FastAPI, clock: MutableClock
) -> None:
    owner = (await make_user(catalog_app, "race@example.com")).id
    food_id = await insert_food(catalog_app, owner=owner, status=FoodStatus.PENDING)
    seen = await reload(catalog_app, food_id)
    await apply(
        catalog_app,
        clock,
        "approve",
        food_id,
        expected=seen.updated_at,
        expected_status=FoodStatus.PENDING,
    )
    for action in ("reject", "hide"):
        with pytest.raises(ModerationConflict):
            await apply(
                catalog_app,
                clock,
                action,
                food_id,
                expected=seen.updated_at,
                expected_status=FoodStatus.PENDING,
            )
    assert (await reload(catalog_app, food_id)).status is FoodStatus.APPROVED
    # A repeat of the winning decision with the same reviewed version is still a no-op.
    await apply(
        catalog_app,
        clock,
        "approve",
        food_id,
        expected=seen.updated_at,
        expected_status=FoodStatus.PENDING,
    )
    # A moderator who reviewed the approved version may reverse it.
    await apply(
        catalog_app,
        clock,
        "reject",
        food_id,
        expected=seen.updated_at,
        expected_status=FoodStatus.APPROVED,
    )
    assert (await reload(catalog_app, food_id)).status is FoodStatus.REJECTED


async def test_fix_requires_the_reviewed_status(catalog_app: FastAPI, clock: MutableClock) -> None:
    food_id = await insert_food(catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING)
    with pytest.raises(ModerationConflict):
        await apply(
            catalog_app,
            clock,
            "lock_and_fix",
            food_id,
            fixes={"name": "X"},
            expected_status=FoodStatus.HIDDEN,
        )
    assert (await reload(catalog_app, food_id)).name == "Овсянка"
