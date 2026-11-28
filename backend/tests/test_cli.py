import asyncio

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text

from app.cli import main
from tests.helpers import count_rows


async def test_create_admin_from_env_password(
    api: httpx.AsyncClient, api_app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("VYTA_ADMIN_PASSWORD", "a-long-admin-password")
    # asyncio.run inside the CLI needs its own thread/loop.
    code = await asyncio.to_thread(main, ["create-admin", "--email", " Boss@Example.com "])
    assert code == 0
    async with api_app.state.engine.connect() as conn:
        row = (await conn.execute(text("SELECT email, role, password_hash FROM users"))).one()
    assert row.email == "boss@example.com"
    assert row.role == "admin"
    assert row.password_hash.startswith("$argon2id$")

    login = await api.post(
        "/v1/auth/login", json={"email": "boss@example.com", "password": "a-long-admin-password"}
    )
    assert login.status_code == 200
    assert login.json()["user"]["role"] == "admin"


async def test_cli_does_not_need_jwt_secret(
    api_app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.delenv("JWT_SECRET", raising=False)
    monkeypatch.setenv("VYTA_ADMIN_PASSWORD", "a-long-admin-password")
    assert await asyncio.to_thread(main, ["create-admin", "--email", "nojwt@example.com"]) == 0


async def test_create_admin_duplicate_and_weak_password_fail(
    api_app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("VYTA_ADMIN_PASSWORD", "short")
    assert await asyncio.to_thread(main, ["create-admin", "--email", "a@example.com"]) == 1
    monkeypatch.setenv("VYTA_ADMIN_PASSWORD", "a-long-admin-password")
    assert await asyncio.to_thread(main, ["create-admin", "--email", "a@example.com"]) == 0
    assert await asyncio.to_thread(main, ["create-admin", "--email", "A@example.com"]) == 1
    assert await count_rows(api_app, "users") == 1


def test_create_admin_invalid_email(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("VYTA_ADMIN_PASSWORD", "a-long-admin-password")
    assert main(["create-admin", "--email", "not-an-email"]) == 2
