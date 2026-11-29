from collections.abc import AsyncIterator

import httpx

from app.main import create_app
from tests.conftest import make_settings

UNREACHABLE_DB = "postgresql+asyncpg://x:x@127.0.0.1:1/x"


def _client(max_bytes: int) -> httpx.AsyncClient:
    app = create_app(make_settings(UNREACHABLE_DB, MAX_REQUEST_BODY_BYTES=max_bytes))
    # raise_app_exceptions=False: the DB is unreachable on purpose, so a route that gets
    # past the limit fails with a 500 response instead of raising into the test.
    transport = httpx.ASGITransport(app=app, raise_app_exceptions=False)
    return httpx.AsyncClient(transport=transport, base_url="http://test")


async def test_body_over_limit_with_content_length_is_rejected() -> None:
    async with _client(1024) as c:
        resp = await c.post("/v1/auth/login", content=b"x" * 2048)
    assert resp.status_code == 413
    assert resp.headers["content-type"].startswith("application/problem+json")
    assert resp.json()["code"] == "payload_too_large"


async def test_chunked_body_over_limit_is_rejected() -> None:
    async def chunks() -> AsyncIterator[bytes]:
        for _ in range(8):
            yield b"y" * 512

    async with _client(1024) as c:
        resp = await c.post("/v1/auth/login", content=chunks())
    assert resp.status_code == 413
    assert resp.json()["code"] == "payload_too_large"


async def test_body_within_limit_reaches_the_route() -> None:
    async with _client(1024) as c:
        resp = await c.post("/v1/auth/logout", json={"refresh_token": "short"})
    # The route runs (it may fail on the unreachable DB), but never with 413.
    assert resp.status_code != 413
