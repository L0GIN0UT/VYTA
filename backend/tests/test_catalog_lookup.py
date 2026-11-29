"""GET /v1/foods/by-gtin/{gtin}: lookup order, Open Food Facts integration, caching, failures."""

import asyncio
from datetime import timedelta

import httpx
import pytest
from fastapi import FastAPI

from app.models import FoodSource, FoodStatus
from tests.catalog_support import (
    GTIN_A,
    GTIN_B,
    JSON,
    broken_off_product,
    insert_food,
    mismatching_off_product,
    off_product,
    user_id_of,
    with_check,
)
from tests.conftest import MutableClock, OffStub
from tests.helpers import count_rows, fetch_all


def url(code: str) -> str:
    return f"/v1/foods/by-gtin/{code}"


async def lookup(capi: httpx.AsyncClient, headers: dict[str, str], code: str = GTIN_A) -> JSON:
    resp = await capi.get(url(code), headers=headers)
    assert resp.status_code == 200, resp.text
    body: JSON = resp.json()
    return body


async def test_requires_auth(capi: httpx.AsyncClient, off_stub: OffStub) -> None:
    assert (await capi.get(url(GTIN_A))).status_code == 401
    assert off_stub.calls == 0


@pytest.mark.parametrize("code", ["abc", "123", "4006381333932", "123456789012345", "9" * 40, "٤٠"])
async def test_invalid_gtin_is_422_without_upstream_call(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, code: str
) -> None:
    resp = await capi.get(url(code), headers=alice_c)
    assert resp.status_code == 422
    assert resp.json()["code"] == "invalid_gtin"
    assert off_stub.calls == 0


@pytest.mark.parametrize(
    "code",
    [
        with_check("200000000001"),  # in-store (prefix 20)
        with_check("040000000001"),  # in-store (prefix 04)
        with_check("050000000001"),  # coupon
        with_check("990000000001"),  # coupon
        "9780306406157",  # ISBN book
        with_check("9460100000001"),  # GTIN-14 with indicator digit 9 (variable measure)
        with_check("0200001"),  # RCN-8
    ],
)
async def test_non_product_codes_are_404_without_upstream_call(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
    code: str,
) -> None:
    resp = await capi.get(url(code), headers=alice_c)
    assert resp.status_code == 404
    assert resp.json()["code"] == "food_not_found"
    assert off_stub.calls == 0
    assert await count_rows(catalog_app, "barcode_lookups") == 0


async def test_found_in_off_is_cleaned_stored_and_cached(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, catalog_app: FastAPI
) -> None:
    off_stub.set_product(GTIN_A.rjust(13, "0"), off_product())
    body = await lookup(capi, alice_c)
    assert body["result"] == "found"
    food = body["food"]
    assert food["gtin"] == GTIN_A
    assert food["name"] == "Йогурт"
    assert food["brand"] == "Бренд"
    assert food["source"] == "off"
    assert food["status"] == "approved"
    assert food["owned"] is False
    assert food["per100"] == {
        "kcal": 120.0,
        "protein": 5.0,
        "fat": 7.0,
        "carbs": 9.6,
        "fiber": None,
        "sugar": 9.0,
        "salt": 0.1,
    }
    assert [(u["name"], u["grams"]) for u in food["units"]] == [
        ("порция", 125.0),
        ("упаковка", 500.0),
    ]
    assert food["attribution"] == {
        "source": "off",
        "license": "ODbL-1.0",
        "url": "https://opendatacommons.org/licenses/odbl/1-0/",
    }
    assert off_stub.calls == 1

    # Served from our catalog from now on, for every user.
    again = await lookup(capi, alice_c)
    assert again == body
    assert off_stub.calls == 1
    assert await count_rows(catalog_app, "foods") == 1
    row = (await fetch_all(catalog_app, "SELECT created_by, server_seq, status::text FROM foods"))[
        0
    ]
    assert row[0] is None and row[1] is None and row[2] == "approved"


async def test_also_found_by_other_gtin_forms_of_the_same_code(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub
) -> None:
    off_stub.set_product(GTIN_A.rjust(13, "0"), off_product())
    await lookup(capi, alice_c, GTIN_A)
    assert (await lookup(capi, alice_c, "0" + GTIN_A))["food"]["gtin"] == GTIN_A
    assert off_stub.calls == 1


async def test_upstream_request_is_anonymous(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    (request,) = off_stub.requests
    assert request.url.path == f"/api/v2/product/{GTIN_A}"
    assert set(request.url.params) == {"fields"}
    assert request.headers["user-agent"] == "VYTA/0.1 (tests)"
    assert "authorization" not in request.headers
    assert "cookie" not in request.headers
    assert request.headers.get("x-request-id") is None


async def test_etag_and_conditional_get(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    first = await capi.get(url(GTIN_A), headers=alice_c)
    etag = first.headers["etag"]
    assert etag.startswith('W/"')
    assert first.headers["cache-control"] == "private, no-cache"

    cached = await capi.get(url(GTIN_A), headers={**alice_c, "If-None-Match": etag})
    assert cached.status_code == 304
    assert cached.content == b""
    assert cached.headers["etag"] == etag

    stale = await capi.get(url(GTIN_A), headers={**alice_c, "If-None-Match": 'W/"other"'})
    assert stale.status_code == 200


async def test_not_found_is_negative_cached_until_ttl(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, clock: MutableClock
) -> None:
    for _ in range(3):
        resp = await capi.get(url(GTIN_A), headers=alice_c)
        assert resp.status_code == 404
        assert resp.json()["code"] == "food_not_found"
    assert off_stub.calls == 1

    clock.advance(hours=167)
    assert (await capi.get(url(GTIN_A), headers=alice_c)).status_code == 404
    assert off_stub.calls == 1
    clock.advance(hours=2)  # past CATALOG_NOT_FOUND_TTL_H = 168
    off_stub.set_product(GTIN_A, off_product())
    assert (await lookup(capi, alice_c))["result"] == "found"
    assert off_stub.calls == 2


async def test_negative_cache_stores_no_user_data(
    capi: httpx.AsyncClient, alice_c: dict[str, str], catalog_app: FastAPI
) -> None:
    await capi.get(url(GTIN_A), headers=alice_c)
    columns = await fetch_all(
        catalog_app,
        "SELECT column_name FROM information_schema.columns WHERE table_name = 'barcode_lookups'",
    )
    assert not any("user" in c[0] for c in columns)
    assert await count_rows(catalog_app, "barcode_lookups") == 1


async def test_needs_review_draft_is_quarantined(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    bob_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
) -> None:
    off_stub.set_product(GTIN_A, broken_off_product())
    body = await lookup(capi, alice_c)
    assert body["result"] == "needs_review"
    assert body["gtin"] == GTIN_A.rjust(14, "0")
    assert body["prefill"]["name"] == "Сырок глазированный"
    assert body["prefill"]["per100"]["kcal"] == 120.0
    assert body["prefill"]["per100"]["protein"] is None
    assert "missing_protein" in body["flags"]
    assert body["attribution"]["license"] == "ODbL-1.0"
    assert "food" not in body

    assert await count_rows(catalog_app, "foods") == 0  # protein is NOT NULL: nothing to store
    for headers in (alice_c, bob_c):
        again = await capi.get(url(GTIN_A), headers=headers)
        assert again.json()["result"] == "needs_review"  # cached draft
    assert off_stub.calls == 1


async def test_implausible_product_is_stored_in_quarantine_and_invisible(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    bob_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
) -> None:
    off_stub.set_product(GTIN_A, mismatching_off_product())
    body = await lookup(capi, alice_c)
    assert body["result"] == "needs_review"
    assert "energy_mismatch" in body["flags"]
    assert body["prefill"]["per100"]["protein"] == 5.0

    sql = "SELECT status::text, created_by, source::text, quality_flags FROM foods"
    (row,) = await fetch_all(catalog_app, sql)
    assert tuple(row)[:3] == ("pending", None, "off")
    assert "energy_mismatch" in row[3]
    for headers in (alice_c, bob_c):
        assert (await capi.get(url(GTIN_A), headers=headers)).json()["result"] == "needs_review"
    assert off_stub.calls == 1


async def test_nothing_is_cached_when_upstream_is_unavailable(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, catalog_app: FastAPI
) -> None:
    off_stub.responses[GTIN_A] = httpx.Response(500)
    resp = await capi.get(url(GTIN_A), headers=alice_c)
    assert resp.status_code == 503
    assert resp.json()["code"] == "upstream_unavailable"
    assert int(resp.headers["retry-after"]) > 0
    assert await count_rows(catalog_app, "barcode_lookups") == 0
    assert await count_rows(catalog_app, "foods") == 0

    off_stub.set_product(GTIN_A, off_product())  # recovered: the next scan works at once
    assert (await lookup(capi, alice_c))["result"] == "found"


async def test_timeout_is_503(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, catalog_app: FastAPI
) -> None:
    def boom(request: httpx.Request) -> httpx.Response:
        raise httpx.ReadTimeout("slow", request=request)

    off_stub.responses[GTIN_A] = boom
    assert (await capi.get(url(GTIN_A), headers=alice_c)).status_code == 503
    assert await count_rows(catalog_app, "barcode_lookups") == 0


@pytest.mark.parametrize("catalog_settings", [{"OFF_CIRCUIT_FAILURES": 2}])
async def test_open_circuit_answers_503_without_calling_upstream(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub
) -> None:
    off_stub.responses[GTIN_A] = httpx.Response(500)
    for _ in range(2):
        assert (await capi.get(url(GTIN_A), headers=alice_c)).status_code == 503
    assert off_stub.calls == 2
    resp = await capi.get(url(GTIN_B), headers=alice_c)
    assert resp.status_code == 503
    assert off_stub.calls == 2


async def test_oversized_upstream_body_is_503(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, catalog_app: FastAPI
) -> None:
    off_stub.set_product(GTIN_A, off_product(product_name="я" * (2 * 1024 * 1024)))
    assert (await capi.get(url(GTIN_A), headers=alice_c)).status_code == 503
    assert await count_rows(catalog_app, "foods") == 0


async def test_concurrent_scans_share_one_upstream_request(
    capi: httpx.AsyncClient, alice_c: dict[str, str], bob_c: dict[str, str], off_stub: OffStub
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    off_stub.delay_s = 0.2
    responses = await asyncio.gather(
        *(capi.get(url(GTIN_A), headers=alice_c if i % 2 else bob_c) for i in range(5))
    )
    assert [r.status_code for r in responses] == [200] * 5
    assert {r.json()["food"]["id"] for r in responses}.__len__() == 1
    assert off_stub.calls == 1


async def test_concurrent_failures_share_one_upstream_request(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub
) -> None:
    off_stub.responses[GTIN_A] = httpx.Response(500)
    off_stub.delay_s = 0.1
    responses = await asyncio.gather(*(capi.get(url(GTIN_A), headers=alice_c) for _ in range(5)))
    assert [r.status_code for r in responses] == [503] * 5
    assert off_stub.calls == 1


async def test_no_database_connection_is_held_during_the_upstream_call(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, catalog_app: FastAPI
) -> None:
    held: list[int] = []
    off_stub.on_request = lambda: held.append(catalog_app.state.engine.pool.checkedout())
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    assert held == [0]


async def test_source_priority_and_catalog_poisoning(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    bob_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    bob = await user_id_of(catalog_app, "bob@example.com")
    # Bob plants a pending food on a GTIN he does not own: only Bob may ever see it.
    await insert_food(
        catalog_app, name="Бобов яд", owner=bob, status=FoodStatus.PENDING, gtin=GTIN_A, kcal=1
    )
    off_stub.set_product(GTIN_A, off_product())
    alice_view = await lookup(capi, alice_c)
    assert alice_view["food"]["name"] == "Йогурт"  # fell through to OFF, not Bob's pending food
    assert off_stub.calls == 1

    # Bob's own food wins for Bob, whatever else exists.
    bob_view = await lookup(capi, bob_c)
    assert bob_view["food"]["name"] == "Бобов яд"
    assert bob_view["food"]["owned"] is True
    assert bob_view["food"]["status"] == "pending"

    # An approved admin food beats OFF; Alice's own beats both.
    await insert_food(catalog_app, name="Админский", gtin=GTIN_A, source=FoodSource.ADMIN)
    assert (await lookup(capi, alice_c))["food"]["name"] == "Админский"
    await insert_food(
        catalog_app, name="Алисин", owner=alice, status=FoodStatus.REJECTED, gtin=GTIN_A
    )
    assert (await lookup(capi, alice_c))["food"]["name"] == "Алисин"
    assert (await lookup(capi, bob_c))["food"]["name"] == "Бобов яд"


async def test_approved_user_food_of_another_author_is_found(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    bob_c: dict[str, str],
    off_stub: OffStub,
    catalog_app: FastAPI,
) -> None:
    bob = await user_id_of(catalog_app, "bob@example.com")
    await insert_food(catalog_app, name="Общий", owner=bob, gtin=GTIN_B)
    body = await lookup(capi, alice_c, GTIN_B)
    assert body["food"]["name"] == "Общий"
    assert body["food"]["owned"] is False
    assert (await lookup(capi, bob_c, GTIN_B))["food"]["owned"] is True
    assert off_stub.calls == 0


async def test_authz_other_users_pending_food_is_not_found(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    bob_c: dict[str, str],
    catalog_app: FastAPI,
    off_stub: OffStub,
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING, gtin=GTIN_B)
    assert (await capi.get(url(GTIN_B), headers=alice_c)).status_code == 200
    resp = await capi.get(url(GTIN_B), headers=bob_c)
    assert resp.status_code == 404  # Bob falls through to OFF, which does not know it


async def test_quarantined_off_row_is_never_returned_as_a_food(
    capi: httpx.AsyncClient, alice_c: dict[str, str], catalog_app: FastAPI, off_stub: OffStub
) -> None:
    await insert_food(
        catalog_app,
        name="Карантин",
        source=FoodSource.OFF,
        status=FoodStatus.PENDING,
        gtin=GTIN_A,
    )
    resp = await capi.get(url(GTIN_A), headers=alice_c)
    assert resp.status_code == 404
    assert off_stub.calls == 1


@pytest.mark.parametrize("catalog_settings", [{"CATALOG_BARCODE_RATE_LIMIT": 2}])
async def test_rate_limited_per_user(
    capi: httpx.AsyncClient, alice_c: dict[str, str], bob_c: dict[str, str]
) -> None:
    for _ in range(2):
        assert (await capi.get(url(GTIN_A), headers=alice_c)).status_code == 404
    limited = await capi.get(url(GTIN_A), headers=alice_c)
    assert limited.status_code == 429
    assert limited.json()["code"] == "rate_limited"
    assert int(limited.headers["retry-after"]) > 0
    assert (await capi.get(url(GTIN_A), headers=bob_c)).status_code == 404  # other bucket


@pytest.mark.parametrize("catalog_settings", [{"OFF_ENABLED": False}])
async def test_off_disabled_never_calls_upstream(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, catalog_app: FastAPI
) -> None:
    assert (await capi.get(url(GTIN_A), headers=alice_c)).status_code == 404
    assert off_stub.calls == 0
    assert await count_rows(catalog_app, "barcode_lookups") == 0


async def test_logs_never_pair_user_and_gtin(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    capsys: pytest.CaptureFixture[str],
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    out = capsys.readouterr().out
    assert "off_lookup" in out
    assert "alice" not in out
    assert "user_id" not in out


# ---- refresh ----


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
    assert off_stub.calls == 1  # background refresh ran after the response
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
    assert off_stub.calls == 0


async def test_failed_refresh_keeps_the_food_and_backs_off(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    clock: MutableClock,
) -> None:
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    assert off_stub.calls == 1

    clock.advance(days=31)
    off_stub.responses[GTIN_A] = httpx.Response(500)
    for _ in range(3):
        assert (await lookup(capi, alice_c))["food"]["name"] == "Йогурт"
    assert off_stub.calls == 2  # one failed refresh, then deferred

    clock.advance(hours=25)
    off_stub.set_product(GTIN_A, off_product(product_name="Новое имя"))
    assert (await lookup(capi, alice_c))["food"]["name"] == "Йогурт"
    assert off_stub.calls == 3
    assert (await lookup(capi, alice_c))["food"]["name"] == "Новое имя"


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
    after = await lookup(capi, alice_c)
    assert after["food"]["name"] == "Йогурт"
    assert after["food"]["per100"]["protein"] == 5.0
