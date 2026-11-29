import asyncio
import os
import tempfile
from collections.abc import AsyncIterator, Callable, Iterator
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

import httpx
import pytest
from alembic import command
from alembic.config import Config
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.ext.asyncio import create_async_engine
from sqlalchemy.pool import NullPool

from app.core.config import Settings, get_database_settings, get_settings
from app.main import create_app
from app.models import User, UserRole
from app.services.auth import create_user
from tests.mail_support import FakeMailSender

TEST_JWT_SECRET = "test-only-secret-" + "k" * 32
TEST_EMAIL_CODE_PEPPER = "test-only-pepper-" + "p" * 32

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
    get_database_settings.cache_clear()
    yield database_url
    get_settings.cache_clear()
    get_database_settings.cache_clear()


def _alembic_config() -> Config:
    return Config(str(BACKEND_ROOT / "alembic.ini"))


async def alembic_upgrade(revision: str = "head") -> None:
    # env.py calls asyncio.run(), so it must run outside the test's event loop.
    await asyncio.to_thread(command.upgrade, _alembic_config(), revision)


async def alembic_downgrade(revision: str) -> None:
    await asyncio.to_thread(command.downgrade, _alembic_config(), revision)


@pytest.fixture
async def app(clean_db: str) -> AsyncIterator[FastAPI]:
    application = create_app(make_settings(clean_db), mail_sender=FakeMailSender())
    async with application.router.lifespan_context(application):
        yield application


@pytest.fixture
async def client(app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        yield c


class MutableClock:
    """Injectable app clock; tests move time with `advance`."""

    def __init__(self) -> None:
        self.now = datetime.now(UTC)

    def __call__(self) -> datetime:
        return self.now

    def advance(self, **kwargs: float) -> None:
        self.now += timedelta(**kwargs)


@pytest.fixture
def clock() -> MutableClock:
    return MutableClock()


def make_settings(database_url: str, **overrides: object) -> Settings:
    values: dict[str, object] = {
        "DATABASE_URL": database_url,
        "ENV": "test",
        "JWT_SECRET": TEST_JWT_SECRET,
        "EMAIL_CODE_PEPPER": TEST_EMAIL_CODE_PEPPER,
        "MAIL_ENABLED": True,
        "SMTP_HOST": "smtp.test.invalid",
        "ACCOUNT_DELETION_LEDGER_DIR": Path(tempfile.gettempdir()) / "vyta-test-ledger",
        # High limits so ordinary tests are not throttled; rate-limit tests override these.
        "LOGIN_RATE_LIMIT": 1000,
        "REGISTER_RATE_LIMIT": 1000,
        "CODE_START_IP_RATE_LIMIT": 1000,
        "CODE_START_EMAIL_RATE_LIMIT": 1000,
        "CODE_VERIFY_IP_RATE_LIMIT": 1000,
        "CODE_VERIFY_EMAIL_RATE_LIMIT": 1000,
        "ME_PASSWORD_RATE_LIMIT": 1000,
        "PASSWORD_RESET_RATE_LIMIT": 1000,
        "SYNC_PUSH_RATE_LIMIT": 100_000,
        "SYNC_PULL_RATE_LIMIT": 100_000,
    }
    values.update(overrides)
    return Settings(**values)  # type: ignore[arg-type]


@pytest.fixture
async def api_app(clean_db: str, clock: MutableClock) -> AsyncIterator[FastAPI]:
    """App against a fully migrated database."""
    await alembic_upgrade()
    application = create_app(make_settings(clean_db), clock=clock, mail_sender=FakeMailSender())
    async with application.router.lifespan_context(application):
        yield application


@pytest.fixture
async def api(api_app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=api_app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        yield c


ADMIN_EMAIL = "admin@example.com"
ADMIN_PASSWORD = "correct horse battery"


@pytest.fixture
async def admin(api_app: FastAPI) -> User:
    async with api_app.state.sessionmaker() as session:
        return await create_user(
            session, email=ADMIN_EMAIL, password=ADMIN_PASSWORD, role=UserRole.ADMIN
        )


@pytest.fixture
async def admin_h(api: httpx.AsyncClient, admin: User) -> dict[str, str]:
    resp = await api.post("/v1/auth/login", json={"email": ADMIN_EMAIL, "password": ADMIN_PASSWORD})
    assert resp.status_code == 200
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


async def _login_headers(api: httpx.AsyncClient, app: FastAPI, email: str) -> dict[str, str]:
    from tests.helpers import PASSWORD, make_user

    await make_user(app, email)
    resp = await api.post("/v1/auth/login", json={"email": email, "password": PASSWORD})
    assert resp.status_code == 200, resp.text
    return {"Authorization": f"Bearer {resp.json()['access_token']}"}


@pytest.fixture
async def alice_h(api: httpx.AsyncClient, api_app: FastAPI) -> dict[str, str]:
    return await _login_headers(api, api_app, "alice@example.com")


@pytest.fixture
async def bob_h(api: httpx.AsyncClient, api_app: FastAPI) -> dict[str, str]:
    return await _login_headers(api, api_app, "bob@example.com")


class OffStub:
    """Programmable stand-in for Open Food Facts behind httpx.MockTransport.

    `responses` maps a product code (13 digits) to an httpx.Response (or a callable producing
    one); unknown codes answer 404 like OFF. Every request is recorded in `requests`.
    """

    def __init__(self) -> None:
        self.requests: list[httpx.Request] = []
        self.responses: dict[str, httpx.Response | Callable[[httpx.Request], httpx.Response]] = {}
        self.delay_s = 0.0
        # When set, every request waits for it before answering (deterministic overlap).
        self.gate: asyncio.Event | None = None
        self.on_request: Callable[[], None] | None = None

    @property
    def calls(self) -> int:
        return len(self.requests)

    def set_product(self, code: str, product: dict[str, Any]) -> None:
        self.responses[code] = httpx.Response(
            200, json={"code": code, "status": 1, "product": product}
        )

    async def __call__(self, request: httpx.Request) -> httpx.Response:
        self.requests.append(request)
        if self.on_request is not None:
            self.on_request()
        if self.gate is not None:
            await self.gate.wait()
        if self.delay_s:
            await asyncio.sleep(self.delay_s)
        code = request.url.path.rsplit("/", 1)[-1]
        answer = self.responses.get(code)
        if answer is None:
            return httpx.Response(404, json={"code": code, "status": 0})
        return answer(request) if callable(answer) else answer


@pytest.fixture
def off_stub() -> OffStub:
    return OffStub()


@pytest.fixture
def catalog_settings() -> dict[str, object]:
    """Per-test settings overrides for the catalog app fixtures."""
    return {}


@pytest.fixture
async def catalog_app(
    clean_db: str, clock: MutableClock, off_stub: OffStub, catalog_settings: dict[str, object]
) -> AsyncIterator[FastAPI]:
    """Migrated app whose Open Food Facts client talks to `off_stub`."""
    await alembic_upgrade()
    settings = make_settings(
        clean_db,
        OFF_USER_AGENT="VYTA/0.1 (tests)",
        JWT_ACCESS_TTL_S=10**7,  # tests move the clock by days
        **catalog_settings,
    )
    application = create_app(settings, clock=clock, off_transport=httpx.MockTransport(off_stub))
    async with application.router.lifespan_context(application):
        yield application


@pytest.fixture
async def capi(catalog_app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=catalog_app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        yield c


@pytest.fixture
async def alice_c(capi: httpx.AsyncClient, catalog_app: FastAPI) -> dict[str, str]:
    return await _login_headers(capi, catalog_app, "alice@example.com")


@pytest.fixture
async def bob_c(capi: httpx.AsyncClient, catalog_app: FastAPI) -> dict[str, str]:
    return await _login_headers(capi, catalog_app, "bob@example.com")


@pytest.fixture
def fixed_codes(monkeypatch: pytest.MonkeyPatch) -> Iterator[list[str]]:
    """Make issued e-mail codes predictable: extend the returned list with the codes you want."""
    queue: list[str] = []

    def fake() -> str:
        return queue.pop(0) if queue else "999999"

    monkeypatch.setattr("app.services.email_codes.generate_code", fake)
    yield queue
