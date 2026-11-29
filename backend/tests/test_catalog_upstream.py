"""Behaviour of the lookup when Open Food Facts misbehaves, and its load rules."""

import asyncio
from typing import Any

import httpx
import pytest
from fastapi import FastAPI

from app.services.catalog.singleflight import SingleFlight
from tests.catalog_support import (
    GTIN_A,
    GTIN_B,
    off_product,
    with_check,
)
from tests.conftest import OffStub
from tests.helpers import count_rows
from tests.test_catalog_lookup import lookup, url


async def test_losing_the_insert_race_never_downgrades_an_approved_row(
    catalog_app: FastAPI,
) -> None:
    """Two writers for one GTIN (approved data and quarantined data) in any interleaving."""
    from datetime import UTC, datetime, timedelta

    from app.services.catalog.off_cleaning import clean_product
    from app.services.catalog.store import store_off_product
    from tests.catalog_support import mismatching_off_product
    from tests.helpers import fetch_all

    good, doubtful = clean_product(off_product()), clean_product(mismatching_off_product())
    assert good.approved and not doubtful.approved and doubtful.storable
    now, ttl = datetime.now(UTC), timedelta(days=1)
    sessions = catalog_app.state.sessionmaker
    for i in range(8):
        code = f"0{with_check(f'46010000020{i}')}"
        await asyncio.gather(
            store_off_product(sessions, code, doubtful, now, ttl, ttl),
            store_off_product(sessions, code, good, now, ttl, ttl),
            store_off_product(sessions, code, doubtful, now, ttl, ttl),
        )
        rows = await fetch_all(
            catalog_app,
            f"SELECT status::text, name FROM foods WHERE gtin14 = '{code}'",  # noqa: S608
        )
        assert [tuple(r) for r in rows] == [("approved", "Йогурт")], rows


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
    assert len({r.json()["food"]["id"] for r in responses}) == 1
    assert off_stub.calls == 1


async def test_concurrent_failures_share_one_upstream_request(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    off_stub: OffStub,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    off_stub.responses[GTIN_A] = httpx.Response(500)
    off_stub.gate = asyncio.Event()
    joined = 0
    all_joined = asyncio.Event()
    real_run = SingleFlight.run

    async def counting_run(self: SingleFlight[Any], key: str, factory: Any) -> Any:
        nonlocal joined
        joined += 1  # registration with the shared task happens before the first await
        if joined == 5:
            all_joined.set()
        return await real_run(self, key, factory)

    monkeypatch.setattr(SingleFlight, "run", counting_run)
    requests = [asyncio.create_task(capi.get(url(GTIN_A), headers=alice_c)) for _ in range(5)]
    # Open the upstream only once all five callers share the in-flight request: no timing.
    await asyncio.wait_for(all_joined.wait(), 10)
    off_stub.gate.set()
    responses = await asyncio.gather(*requests)
    assert [r.status_code for r in responses] == [503] * 5
    assert off_stub.calls == 1


@pytest.mark.parametrize("catalog_settings", [{"OFF_USER_RATE_LIMIT": 2}])
async def test_per_user_budget_counts_only_requests_that_reach_off(
    capi: httpx.AsyncClient,
    alice_c: dict[str, str],
    bob_c: dict[str, str],
    off_stub: OffStub,
) -> None:
    codes = [with_check(f"46010000010{i}") for i in range(4)]
    for code in codes[:2]:
        assert (await capi.get(url(code), headers=alice_c)).status_code == 404
    assert off_stub.calls == 2
    # Answered from the negative cache: free, does not touch the budget or OFF.
    assert (await capi.get(url(codes[0]), headers=alice_c)).status_code == 404
    assert off_stub.calls == 2
    # A third distinct code would need OFF: over budget, and OFF is not called.
    limited = await capi.get(url(codes[2]), headers=alice_c)
    assert limited.status_code == 429
    assert limited.json()["code"] == "rate_limited"
    assert int(limited.headers["retry-after"]) > 0
    assert off_stub.calls == 2
    # Budgets are per user.
    assert (await capi.get(url(codes[2]), headers=bob_c)).status_code == 404
    assert off_stub.calls == 3


@pytest.mark.parametrize("catalog_settings", [{"OFF_USER_DAILY_LIMIT": 1}])
async def test_per_user_daily_budget(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub
) -> None:
    assert (await capi.get(url(with_check("460100000100")), headers=alice_c)).status_code == 404
    assert (await capi.get(url(with_check("460100000101")), headers=alice_c)).status_code == 429
    assert off_stub.calls == 1


async def test_no_database_connection_is_held_during_the_upstream_call(
    capi: httpx.AsyncClient, alice_c: dict[str, str], off_stub: OffStub, catalog_app: FastAPI
) -> None:
    held: list[int] = []
    off_stub.on_request = lambda: held.append(catalog_app.state.engine.pool.checkedout())
    off_stub.set_product(GTIN_A, off_product())
    await lookup(capi, alice_c)
    assert held == [0]
