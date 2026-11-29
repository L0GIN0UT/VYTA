from datetime import timedelta
from typing import Any

import httpx
from fastapi import FastAPI
from sqlalchemy import text

from app.core import security
from app.models import Invite, User, UserRole
from app.services.auth import create_user
from tests.conftest import MutableClock
from tests.mail_support import FakeMailSender

PASSWORD = "correct horse battery"

JSON = dict[str, Any]


async def make_user(
    app: FastAPI, email: str, *, password: str = PASSWORD, role: UserRole = UserRole.USER
) -> User:
    async with app.state.sessionmaker() as session:
        return await create_user(session, email=email, password=password, role=role)


async def make_invite(
    app: FastAPI,
    clock: MutableClock,
    created_by: User,
    *,
    expires_in: timedelta = timedelta(days=7),
    revoked: bool = False,
) -> str:
    """Insert an invite directly; returns the display code."""
    code = security.generate_invite_code()
    expires_at = clock.now + expires_in
    async with app.state.sessionmaker() as session:
        session.add(
            Invite(
                code_hash=security.hash_invite_code(code),
                created_by=created_by.id,
                # Already-expired invites must still satisfy CHECK (expires_at > created_at).
                created_at=min(clock.now, expires_at - timedelta(seconds=1)),
                expires_at=expires_at,
                revoked_at=clock.now if revoked else None,
            )
        )
        await session.commit()
    return security.format_invite_code(code)


async def fetch_all(app: FastAPI, sql: str) -> list[Any]:
    async with app.state.engine.connect() as conn:
        return list((await conn.execute(text(sql))).all())


async def fetch_scalar(app: FastAPI, sql: str) -> Any:
    async with app.state.engine.connect() as conn:
        return (await conn.execute(text(sql))).scalar_one()


async def count_rows(app: FastAPI, table: str) -> int:
    return int(await fetch_scalar(app, f"SELECT count(*) FROM {table}"))  # noqa: S608


async def register(
    api: httpx.AsyncClient, code: str, email: str, password: str = PASSWORD
) -> httpx.Response:
    """Whole e-mail-code registration; returns the response of the first step that failed, else
    the final 201 session response."""
    mailbox = FakeMailSender.mailbox()
    started = await api.post("/v1/auth/register/start", json={"invite_code": code, "email": email})
    if started.status_code != 202:
        return started
    verified = await api.post(
        "/v1/auth/register/verify",
        json={"email": email, "code": mailbox.last_code(email.strip().lower())},
    )
    if verified.status_code != 200:
        return verified
    return await api.post(
        "/v1/auth/register/complete",
        json={"registration_token": verified.json()["registration_token"], "password": password},
    )


async def refresh(api: httpx.AsyncClient, token: str) -> httpx.Response:
    return await api.post("/v1/auth/refresh", json={"refresh_token": token})


async def registered(
    api: httpx.AsyncClient,
    app: FastAPI,
    clock: MutableClock,
    admin: User,
    email: str = "u@example.com",
) -> JSON:
    code = await make_invite(app, clock, admin)
    resp = await register(api, code, email)
    assert resp.status_code == 201, resp.text
    body: JSON = resp.json()
    return body


def bearer(session: JSON) -> dict[str, str]:
    return {"Authorization": f"Bearer {session['access_token']}"}
