import time
from collections.abc import AsyncIterator, Callable
from contextlib import asynccontextmanager
from datetime import datetime

import httpx
import structlog
from fastapi import FastAPI

from app.api import health
from app.api.v1 import router as v1_router
from app.core.body_limit import BodySizeLimitMiddleware
from app.core.clock import utc_now
from app.core.config import Settings, get_settings
from app.core.errors import register_error_handlers
from app.core.logging import RequestIdMiddleware, configure_logging
from app.core.ratelimit import InMemoryRateLimiter, RateLimiter
from app.core.security import configure_argon2_concurrency
from app.db.session import create_engine, create_sessionmaker
from app.services.catalog.lookup import CatalogLookup
from app.services.catalog.off_client import OffClient
from app.services.mail import LogMailSender, MailSender
from app.services.mail_smtp import SmtpMailSender


def create_app(
    settings: Settings | None = None,
    *,
    clock: Callable[[], datetime] = utc_now,
    rate_limiter: RateLimiter | None = None,
    off_transport: httpx.AsyncBaseTransport | None = None,
    mail_sender: MailSender | None = None,
) -> FastAPI:
    """`clock`, `rate_limiter`, `off_transport` and `mail_sender` are injectable for tests (time
    travel, fake limiter, a mocked Open Food Facts, an in-memory mailbox)."""
    settings = settings or get_settings()
    configure_logging(settings.LOG_LEVEL)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        engine = create_engine(
            settings.DATABASE_URL,
            pool_size=settings.DB_POOL_SIZE,
            max_overflow=settings.DB_MAX_OVERFLOW,
            pool_timeout=settings.DB_POOL_TIMEOUT_S,
        )
        app.state.engine = engine
        app.state.sessionmaker = create_sessionmaker(engine)
        off = OffClient(settings, app.state.rate_limiter, transport=off_transport)
        app.state.catalog = CatalogLookup(
            app.state.sessionmaker, settings, off, clock, app.state.rate_limiter
        )
        try:
            yield
        finally:
            await app.state.catalog.aclose()  # cancel background refreshes first
            await off.aclose()
            await engine.dispose()

    app = FastAPI(title="VYTA API", lifespan=lifespan)
    app.state.settings = settings
    app.state.clock = clock
    # The in-flight push guard and the rate limiter are process-local: they assume a single
    # uvicorn worker (the DB lock timeout is the cross-process backstop).
    app.state.sync_push_inflight = set()  # user ids with a push running (see api/v1/sync.py)
    app.state.rate_limiter = rate_limiter or InMemoryRateLimiter(time.monotonic)
    if not settings.EMAIL_CODE_PEPPER.get_secret_value():
        # Dev only (prod and MAIL_ENABLED require it): codes use a per-process key.
        structlog.get_logger().warning("email_code_pepper_missing")
    app.state.mail_sender = mail_sender or (
        SmtpMailSender(settings) if settings.MAIL_ENABLED else LogMailSender()
    )
    configure_argon2_concurrency(settings.ARGON2_MAX_CONCURRENCY)
    register_error_handlers(app)
    app.add_middleware(RequestIdMiddleware)
    # Added last = outermost: oversized bodies are rejected before anything reads them.
    app.add_middleware(
        BodySizeLimitMiddleware,
        max_bytes=settings.MAX_REQUEST_BODY_BYTES,
        path_overrides={"/v1/sync/push": settings.SYNC_PUSH_MAX_BODY_BYTES},
    )
    app.include_router(health.router)
    app.include_router(v1_router)
    return app
