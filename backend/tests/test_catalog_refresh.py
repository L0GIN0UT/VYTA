"""Background refresh of stale Open Food Facts foods."""

import time
from datetime import timedelta

import httpx
import pytest
from fastapi import FastAPI

from app.models import FoodSource
from app.services.catalog.lookup import CatalogLookup
from tests.catalog_support import GTIN_A, broken_off_product, insert_food, off_product
from tests.conftest import MutableClock, OffStub
from tests.helpers import fetch_all
from tests.test_catalog_lookup import lookup


async def settle(app: FastAPI) -> None:
    """Let the background refresh started by the last request finish."""
    catalog: CatalogLookup = app.state.catalog
    await catalog.join_refreshes()


async def _stale_off_food(app: FastAPI, clock: MutableClock, **kw: object) -> None:
    await insert_food(
        app,
        name="Старое имя",
        source=FoodSource.OFF,
        gtin=GTIN_A,
        fetched_at=clock.now - timedelta(days=31),
        **kw,  # type: ignore[arg-type]
    )


async def test_stale_off_food_is_served_then_refreshed(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    await _stale_off_food(catalog_app, clock)
    off_stub.set_product(GTIN_A, off_product(product_name="Новое имя"))
    first = await lookup(capi, alice_c)
    assert first["food"]["name"] == "Старое имя"  # the response is not delayed by the refresh
    await settle(catalog_app)
    assert off_stub.calls == 1
    assert (await lookup(capi, alice_c))["food"]["name"] == "Новое имя"
    assert off_stub.calls == 1  # fresh now


async def test_locked_food_is_never_refreshed(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    await _stale_off_food(catalog_app, clock, locked_at=1)
    off_stub.set_product(GTIN_A, off_product(product_name="Новое имя"))
    assert (await lookup(capi, alice_c))["food"]["name"] == "Старое имя"
    await settle(catalog_app)
    assert off_stub.calls == 0


async def test_failed_refresh_keeps_the_food_and_backs_off(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    assert off_stub.calls == 1

    clock.advance(days=31)
    off_stub.responses[GTIN_A] = httpx.Response(500)
    for _ in range(3):
        assert (await lookup(capi, alice_c))["food"]["name"] == "Йогурт"
        await settle(catalog_app)
    assert off_stub.calls == 2  # one failed refresh, then deferred

    clock.advance(hours=25)
    off_stub.set_product(GTIN_A, off_product(product_name="Новое имя"))
    assert (await lookup(capi, alice_c))["food"]["name"] == "Йогурт"
    await settle(catalog_app)
    assert off_stub.calls == 3
    assert (await lookup(capi, alice_c))["food"]["name"] == "Новое имя"


async def test_failed_refresh_of_a_food_without_lookup_row_still_backs_off(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    await _stale_off_food(catalog_app, clock)  # inserted directly: no barcode_lookups row
    off_stub.responses[GTIN_A] = httpx.Response(500)
    for _ in range(3):
        assert (await lookup(capi, alice_c))["food"]["name"] == "Старое имя"
        await settle(catalog_app)
    assert off_stub.calls == 1
    (row,) = await fetch_all(
        catalog_app, "SELECT outcome::text, food_id IS NOT NULL FROM barcode_lookups"
    )
    assert tuple(row) == ("found", True)


async def test_refresh_does_not_replace_good_data_with_bad_data(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    clock.advance(days=31)
    off_stub.set_product(GTIN_A, broken_off_product())
    served = await lookup(capi, alice_c)
    assert served["food"]["name"] == "Йогурт"
    await settle(catalog_app)
    after = await lookup(capi, alice_c)
    assert after["food"]["name"] == "Йогурт"
    assert after["food"]["per100"]["protein"] == 5.0


async def test_refresh_keeps_unit_ids_stable(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    off_stub.set_product(GTIN_A, off_product())  # serving 125 g, package 500 g
    first = (await lookup(capi, alice_c))["food"]["units"]
    by_name = {u["name"]: u for u in first}
    clock.advance(days=31)
    off_stub.set_product(GTIN_A, off_product(serving_quantity=130, product_quantity=None))
    await lookup(capi, alice_c)
    await settle(catalog_app)
    after = (await lookup(capi, alice_c))["food"]["units"]
    assert [(u["name"], u["grams"]) for u in after] == [("порция", 130.0)]
    assert after[0]["id"] == by_name["порция"]["id"]  # same id, new grams; package removed


async def test_refresh_where_off_forgot_the_code_keeps_the_food(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    clock.advance(days=31)
    del off_stub.responses[GTIN_A]  # OFF now answers 404
    assert (await lookup(capi, alice_c))["food"]["name"] == "Йогурт"
    await settle(catalog_app)
    (row,) = await fetch_all(
        catalog_app, "SELECT outcome::text, food_id IS NOT NULL FROM barcode_lookups"
    )
    assert tuple(row) == ("found", True)  # never a not_found without the food
    assert (await lookup(capi, alice_c))["food"]["name"] == "Йогурт"
    await settle(catalog_app)
    assert off_stub.calls == 2  # not retried right away


async def test_crashing_refresh_is_logged_and_deferred(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
    monkeypatch: pytest.MonkeyPatch,
    capsys: pytest.CaptureFixture[str],
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    clock.advance(days=31)

    async def boom(*_: object, **__: object) -> None:
        raise RuntimeError("store exploded")

    monkeypatch.setattr("app.services.catalog.lookup.store_off_product", boom)
    capsys.readouterr()
    assert (await lookup(capi, alice_c))["food"]["name"] == "Йогурт"
    await settle(catalog_app)
    assert "off_refresh_failed" in capsys.readouterr().out
    calls = off_stub.calls
    assert (await lookup(capi, alice_c))["food"]["name"] == "Йогурт"
    await settle(catalog_app)
    assert off_stub.calls == calls  # deferred: no hammering


async def test_shutdown_cancels_running_refreshes(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    clock: MutableClock,
) -> None:
    await _stale_off_food(catalog_app, clock)
    off_stub.set_product(GTIN_A, off_product())
    off_stub.delay_s = 30
    await lookup(capi, alice_c)  # starts a slow background refresh
    started = time.monotonic()
    await catalog_app.state.catalog.aclose()
    assert time.monotonic() - started < 5
    await settle(catalog_app)
