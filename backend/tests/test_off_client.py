"""Open Food Facts client: privacy of the outbound request, failure mapping, circuit breaker.

Never talks to the real service: every test injects an httpx.MockTransport.
"""

import asyncio
import json
from collections.abc import AsyncIterator, Callable
from typing import Any

import httpx
import pytest

from app.core.gtin import parse_gtin
from app.core.ratelimit import InMemoryRateLimiter
from app.services.catalog.off_client import (
    OffClient,
    OffFound,
    OffNotFound,
    OffUnavailable,
)
from tests.conftest import make_settings

GTIN = parse_gtin("4006381333931")
USER_AGENT = "VYTA/0.1 (test contact)"
OK_BODY: dict[str, Any] = {"code": "4006381333931", "status": 1, "product": {"product_name": "X"}}

Handler = Callable[[httpx.Request], httpx.Response]


class Clock:
    def __init__(self) -> None:
        self.now = 1000.0

    def __call__(self) -> float:
        return self.now


@pytest.fixture
async def make_client() -> AsyncIterator[Callable[..., OffClient]]:
    created: list[OffClient] = []

    def build(handler: Handler | None = None, clock: Clock | None = None, **cfg: Any) -> OffClient:
        settings = make_settings("postgresql+asyncpg://unused", OFF_USER_AGENT=USER_AGENT, **cfg)
        clock = clock or Clock()
        client = OffClient(
            settings,
            InMemoryRateLimiter(clock),
            transport=httpx.MockTransport(handler or (lambda _: httpx.Response(200, json=OK_BODY))),
            clock=clock,
        )
        created.append(client)
        return client

    yield build
    for client in created:
        await client.aclose()


async def test_request_carries_only_the_code_and_the_configured_user_agent(
    make_client: Callable[..., OffClient],
) -> None:
    seen: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json=OK_BODY, headers={"Set-Cookie": "session=abc; Path=/"})

    client = make_client(handler)
    assert isinstance(await client.fetch(GTIN), OffFound)
    assert isinstance(await client.fetch(GTIN), OffFound)

    first, second = seen
    assert first.method == "GET"
    assert first.url.host == "world.openfoodfacts.org"
    assert first.url.path == "/api/v2/product/4006381333931"
    assert list(first.url.params) == ["fields"]
    assert "nutriments" in first.url.params["fields"]
    assert first.headers["user-agent"] == USER_AGENT
    forbidden = {"authorization", "cookie", "x-forwarded-for", "x-request-id", "referer"}
    for request in seen:
        assert not forbidden & {h.lower() for h in request.headers}
    assert "cookie" not in {h.lower() for h in second.headers}  # server cookies are never kept


async def test_found_returns_product_dict(make_client: Callable[..., OffClient]) -> None:
    result = await make_client().fetch(GTIN)
    assert result == OffFound({"product_name": "X"})


@pytest.mark.parametrize(
    "response",
    [
        httpx.Response(404, json={"status": 0, "status_verbose": "product not found"}),
        httpx.Response(200, json={"status": 0, "status_verbose": "product not found"}),
        httpx.Response(200, json={"status": 1}),  # status ok but no product
    ],
)
async def test_not_found_variants(
    make_client: Callable[..., OffClient], response: httpx.Response
) -> None:
    assert await make_client(lambda _: response).fetch(GTIN) == OffNotFound()


@pytest.mark.parametrize(
    "response",
    [
        httpx.Response(500),
        httpx.Response(503),
        httpx.Response(429, headers={"Retry-After": "30"}),
        httpx.Response(403),
        httpx.Response(302, headers={"Location": "https://evil.example/x"}),
        httpx.Response(200, content=b"<html>not json</html>"),
        httpx.Response(200, json=[1, 2, 3]),
        httpx.Response(200, json={"status": 1, "product": "oops"}),
    ],
)
async def test_failures_are_unavailable(
    make_client: Callable[..., OffClient], response: httpx.Response
) -> None:
    result = await make_client(lambda _: response).fetch(GTIN)
    assert isinstance(result, OffUnavailable)
    assert result.retry_after_s > 0


async def test_redirects_are_not_followed(make_client: Callable[..., OffClient]) -> None:
    hits: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        hits.append(str(request.url))
        return httpx.Response(302, headers={"Location": "https://evil.example/steal"})

    assert isinstance(await make_client(handler).fetch(GTIN), OffUnavailable)
    assert len(hits) == 1


async def test_transport_errors_are_unavailable(make_client: Callable[..., OffClient]) -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        raise httpx.ConnectTimeout("boom", request=request)

    assert isinstance(await make_client(handler).fetch(GTIN), OffUnavailable)


async def test_total_timeout_is_enforced(make_client: Callable[..., OffClient]) -> None:
    async def handler(_: httpx.Request) -> httpx.Response:
        await asyncio.sleep(5)
        return httpx.Response(200, json=OK_BODY)

    client = make_client(handler, OFF_TOTAL_TIMEOUT_S=0.05)
    assert isinstance(await client.fetch(GTIN), OffUnavailable)


async def test_oversized_body_is_rejected(make_client: Callable[..., OffClient]) -> None:
    big = json.dumps({"status": 1, "product": {"product_name": "x" * 5000}}).encode()
    client = make_client(lambda _: httpx.Response(200, content=big), OFF_MAX_RESPONSE_BYTES=1000)
    assert isinstance(await client.fetch(GTIN), OffUnavailable)


async def test_oversized_body_without_content_length_is_cut_off(
    make_client: Callable[..., OffClient],
) -> None:
    async def chunks() -> AsyncIterator[bytes]:
        for _ in range(100):
            yield b"x" * 100

    client = make_client(
        lambda _: httpx.Response(200, content=chunks()), OFF_MAX_RESPONSE_BYTES=1000
    )
    assert isinstance(await client.fetch(GTIN), OffUnavailable)


async def test_circuit_opens_after_consecutive_failures_and_recovers(
    make_client: Callable[..., OffClient],
) -> None:
    calls = 0
    healthy = False
    clock = Clock()

    def handler(_: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        return httpx.Response(200, json=OK_BODY) if healthy else httpx.Response(500)

    client = make_client(handler, clock, OFF_CIRCUIT_FAILURES=3, OFF_CIRCUIT_OPEN_S=60)
    for _ in range(3):
        assert isinstance(await client.fetch(GTIN), OffUnavailable)
    assert calls == 3
    blocked = await client.fetch(GTIN)
    assert isinstance(blocked, OffUnavailable)
    assert 0 < blocked.retry_after_s <= 60
    assert calls == 3  # open circuit: upstream not called

    clock.now += 61
    healthy = True
    assert isinstance(await client.fetch(GTIN), OffFound)
    assert calls == 4
    assert isinstance(await client.fetch(GTIN), OffFound)  # closed again


def test_prod_requires_an_identifying_user_agent() -> None:
    url = "postgresql+asyncpg://unused"
    with pytest.raises(ValueError, match="OFF_USER_AGENT"):
        make_settings(url, ENV="prod", OFF_USER_AGENT=" ")
    make_settings(url, ENV="prod", OFF_USER_AGENT=USER_AGENT)
    make_settings(url, ENV="prod", OFF_ENABLED=False)
    make_settings(url, ENV="dev")  # dev and test fall back to a dev User-Agent


def test_prod_requires_https_for_off() -> None:
    url = "postgresql+asyncpg://unused"
    with pytest.raises(ValueError, match="OFF_BASE_URL"):
        make_settings(url, ENV="prod", OFF_USER_AGENT=USER_AGENT, OFF_BASE_URL="http://off.local")
    make_settings(
        url, ENV="prod", OFF_USER_AGENT=USER_AGENT, OFF_BASE_URL="https://world.openfoodfacts.org"
    )
    make_settings(url, ENV="dev", OFF_BASE_URL="http://localhost:9999")


async def test_not_found_does_not_count_as_failure(make_client: Callable[..., OffClient]) -> None:
    client = make_client(lambda _: httpx.Response(404, json={"status": 0}), OFF_CIRCUIT_FAILURES=2)
    for _ in range(5):
        assert await client.fetch(GTIN) == OffNotFound()


async def test_global_rate_limit_protects_upstream(make_client: Callable[..., OffClient]) -> None:
    calls = 0

    def handler(_: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        return httpx.Response(200, json=OK_BODY)

    client = make_client(handler, OFF_GLOBAL_RATE_LIMIT=2, OFF_GLOBAL_RATE_WINDOW_S=60)
    assert isinstance(await client.fetch(GTIN), OffFound)
    assert isinstance(await client.fetch(GTIN), OffFound)
    limited = await client.fetch(GTIN)
    assert isinstance(limited, OffUnavailable)
    assert calls == 2


async def test_requests_ask_for_uncompressed_bodies(make_client: Callable[..., OffClient]) -> None:
    seen: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json=OK_BODY)

    await make_client(handler).fetch(GTIN)
    assert seen[0].headers["accept-encoding"] == "identity"  # no decompression bombs


@pytest.mark.parametrize(
    ("header", "expected"), [("120", 120), ("99999", 300), ("0", 30), ("soon", 30), (None, 30)]
)
async def test_429_retry_after_is_honoured_and_bounded(
    make_client: Callable[..., OffClient], header: str | None, expected: int
) -> None:
    calls = 0

    def handler(_: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        return httpx.Response(429, headers={"Retry-After": header} if header else {})

    client = make_client(handler)
    result = await client.fetch(GTIN)
    assert isinstance(result, OffUnavailable)
    assert result.retry_after_s == expected
    if header in {"120", "99999"}:  # the breaker backs off for as long as OFF asked
        blocked = await client.fetch(GTIN)
        assert isinstance(blocked, OffUnavailable)
        assert blocked.reason == "circuit_open"
        assert 0 < blocked.retry_after_s <= expected
        assert calls == 1


async def test_half_open_circuit_lets_a_single_trial_through(
    make_client: Callable[..., OffClient],
) -> None:
    clock = Clock()
    calls = 0
    healthy = False

    async def handler(_: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        await asyncio.sleep(0.05)
        return httpx.Response(200, json=OK_BODY) if healthy else httpx.Response(500)

    client = make_client(handler, clock, OFF_CIRCUIT_FAILURES=2, OFF_CIRCUIT_OPEN_S=60)
    for _ in range(2):
        await client.fetch(GTIN)
    clock.now += 61
    healthy = True
    results = await asyncio.gather(client.fetch(GTIN), client.fetch(GTIN), client.fetch(GTIN))
    assert sum(isinstance(r, OffFound) for r in results) == 1
    assert calls == 3  # two failures + exactly one trial
    assert isinstance(await client.fetch(GTIN), OffFound)  # trial succeeded: closed again
