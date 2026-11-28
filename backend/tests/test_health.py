import httpx
from fastapi import FastAPI
from sqlalchemy import text

from app.core.config import Settings
from app.main import create_app
from tests.conftest import alembic_downgrade, alembic_upgrade


async def test_health_ok_without_db() -> None:
    # Points at an unreachable DB: /health must not touch it (lifespan not started).
    app = create_app(Settings(DATABASE_URL="postgresql+asyncpg://x:x@127.0.0.1:1/x", ENV="test"))
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        resp = await c.get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok"}


async def test_request_id_generated_and_echoed(client: httpx.AsyncClient) -> None:
    generated = await client.get("/health")
    assert len(generated.headers["X-Request-ID"]) >= 16

    echoed = await client.get("/health", headers={"X-Request-ID": "abc-123"})
    assert echoed.headers["X-Request-ID"] == "abc-123"

    invalid = await client.get("/health", headers={"X-Request-ID": "bad id\twith spaces"})
    assert invalid.headers["X-Request-ID"] != "bad id\twith spaces"


async def test_ready_503_when_migrations_not_applied(client: httpx.AsyncClient) -> None:
    resp = await client.get("/ready")
    assert resp.status_code == 503
    assert resp.json()["reason"] == "migrations not applied"


async def test_ready_200_after_upgrade_head(client: httpx.AsyncClient) -> None:
    await alembic_upgrade()
    resp = await client.get("/ready")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ready"}


async def test_ready_503_when_db_unreachable() -> None:
    app = create_app(Settings(DATABASE_URL="postgresql+asyncpg://x:x@127.0.0.1:1/x", ENV="test"))
    transport = httpx.ASGITransport(app=app)
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(transport=transport, base_url="http://test") as c,
    ):
        resp = await c.get("/ready")
    assert resp.status_code == 503
    assert resp.json()["reason"] == "database unreachable"


async def test_ready_503_when_not_at_head(client: httpx.AsyncClient, app: FastAPI) -> None:
    await alembic_upgrade()
    async with app.state.engine.begin() as conn:
        await conn.execute(text("UPDATE alembic_version SET version_num = 'stale'"))
    resp = await client.get("/ready")
    assert resp.status_code == 503
    assert "not at head" in resp.json()["reason"]


async def test_migrations_upgrade_downgrade_upgrade(clean_db: str, app: FastAPI) -> None:
    async def extensions() -> set[str]:
        async with app.state.engine.connect() as conn:
            rows = await conn.execute(text("SELECT extname FROM pg_extension"))
            return {r[0] for r in rows}

    await alembic_upgrade()
    assert {"pg_trgm", "unaccent"} <= await extensions()
    await alembic_downgrade("base")
    assert not {"pg_trgm", "unaccent"} & await extensions()
    await alembic_upgrade()
    assert {"pg_trgm", "unaccent"} <= await extensions()
