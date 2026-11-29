import asyncio
import os
from collections.abc import AsyncIterator, Iterator
from pathlib import Path

import httpx
import pytest
from alembic import command
from alembic.config import Config
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.ext.asyncio import create_async_engine
from sqlalchemy.pool import NullPool

from app.core.config import Settings, get_settings
from app.main import create_app

BACKEND_ROOT = Path(__file__).resolve().parents[1]
POSTGRES_IMAGE = "postgres:17"


def _to_asyncpg(url: str) -> str:
    for prefix in ("postgresql+psycopg2://", "postgresql://", "postgres://"):
        if url.startswith(prefix):
            return "postgresql+asyncpg://" + url[len(prefix) :]
    return url


@pytest.fixture(scope="session")
def database_url() -> Iterator[str]:
    """TEST_DATABASE_URL if set (CI service), else a throwaway testcontainers Postgres."""
    env_url = os.environ.get("TEST_DATABASE_URL")
    if env_url:
        yield _to_asyncpg(env_url)
        return
    try:
        from testcontainers.community.postgres import PostgresContainer

        container = PostgresContainer(POSTGRES_IMAGE)
        container.start()
    except Exception as exc:
        pytest.skip(f"No TEST_DATABASE_URL and testcontainers Postgres unavailable: {exc}")
    try:
        yield _to_asyncpg(container.get_connection_url())
    finally:
        container.stop()


@pytest.fixture
async def clean_db(database_url: str, monkeypatch: pytest.MonkeyPatch) -> AsyncIterator[str]:
    """Empty database; DATABASE_URL env points at it so Alembic's env.py uses it."""
    engine = create_async_engine(database_url, poolclass=NullPool, isolation_level="AUTOCOMMIT")
    async with engine.connect() as conn:
        await conn.execute(text("DROP SCHEMA IF EXISTS public CASCADE"))
        await conn.execute(text("CREATE SCHEMA public"))
    await engine.dispose()
    monkeypatch.setenv("DATABASE_URL", database_url)
    get_settings.cache_clear()
    yield database_url
    get_settings.cache_clear()


def _alembic_config() -> Config:
    return Config(str(BACKEND_ROOT / "alembic.ini"))


async def alembic_upgrade(revision: str = "head") -> None:
    # env.py calls asyncio.run(), so it must run outside the test's event loop.
    await asyncio.to_thread(command.upgrade, _alembic_config(), revision)


async def alembic_downgrade(revision: str) -> None:
    await asyncio.to_thread(command.downgrade, _alembic_config(), revision)


@pytest.fixture
async def app(clean_db: str) -> AsyncIterator[FastAPI]:
    application = create_app(Settings(DATABASE_URL=clean_db, ENV="test"))
    async with application.router.lifespan_context(application):
        yield application


@pytest.fixture
async def client(app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        yield c
