"""Shared helpers for the e-mail auth test modules."""

from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

import httpx
from fastapi import FastAPI

from app.main import create_app
from tests.conftest import MutableClock, alembic_upgrade, make_settings
from tests.mail_support import FakeMailSender

NEW_PASSWORD = "another long password"
WRONG = "000000"


def wrong_for(code: str) -> str:
    return "111111" if code != "111111" else "222222"


async def start(api: httpx.AsyncClient, invite: str, email: str) -> httpx.Response:
    return await api.post("/v1/auth/register/start", json={"invite_code": invite, "email": email})


async def forgot(api: httpx.AsyncClient, email: str) -> httpx.Response:
    return await api.post("/v1/auth/password/forgot", json={"email": email})


async def reset_token(api: httpx.AsyncClient, email: str) -> str:
    assert (await forgot(api, email)).status_code == 202
    code = FakeMailSender.mailbox().last_code(email)
    resp = await api.post("/v1/auth/password/verify", json={"email": email, "code": code})
    assert resp.status_code == 200, resp.text
    return str(resp.json()["reset_token"])


@asynccontextmanager
async def custom_app(
    database_url: str, clock: MutableClock | None = None, **overrides: object
) -> AsyncIterator[tuple[FastAPI, httpx.AsyncClient]]:
    """A migrated app with its own settings (limits, caps) and a fresh in-memory mailbox."""
    await alembic_upgrade()
    kwargs = {"clock": clock} if clock is not None else {}
    app = create_app(
        make_settings(database_url, **overrides), mail_sender=FakeMailSender(), **kwargs
    )  # type: ignore[arg-type]
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
            yield app, client
