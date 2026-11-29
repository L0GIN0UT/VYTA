from pathlib import Path

import structlog
from alembic.config import Config
from alembic.script import ScriptDirectory
from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.ext.asyncio import AsyncEngine

router = APIRouter(tags=["health"])
log = structlog.get_logger()

_BACKEND_ROOT = Path(__file__).resolve().parents[2]


def get_script_head() -> str | None:
    cfg = Config(str(_BACKEND_ROOT / "alembic.ini"))
    cfg.set_main_option("script_location", str(_BACKEND_ROOT / "alembic"))
    return ScriptDirectory.from_config(cfg).get_current_head()


@router.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok"}


def _not_ready(reason: str) -> JSONResponse:
    return JSONResponse(status_code=503, content={"status": "unavailable", "reason": reason})


@router.get("/ready", response_model=None)
async def ready(request: Request) -> dict[str, str] | JSONResponse:
    engine: AsyncEngine = request.app.state.engine
    try:
        async with engine.connect() as conn:
            await conn.execute(text("SELECT 1"))
            has_table = (
                await conn.execute(text("SELECT to_regclass('public.alembic_version')"))
            ).scalar_one()
            if has_table is None:
                return _not_ready("migrations not applied")
            current = (
                await conn.execute(text("SELECT version_num FROM alembic_version"))
            ).scalar_one_or_none()
    except (SQLAlchemyError, OSError) as exc:
        log.warning("ready_db_unreachable", error=type(exc).__name__)
        return _not_ready("database unreachable")

    head = get_script_head()
    if current != head:
        return _not_ready(f"migrations not at head (current={current}, head={head})")
    return {"status": "ready"}
