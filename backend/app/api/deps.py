from collections.abc import AsyncIterator
from typing import Annotated

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core import security
from app.core.clock import Clock
from app.core.config import Settings
from app.core.errors import Forbidden, RateLimited, TokenInvalid
from app.core.ratelimit import RateLimiter
from app.models import User, UserRole, UserStatus
from app.services.auth import AuthService


def get_settings_dep(request: Request) -> Settings:
    settings: Settings = request.app.state.settings
    return settings


def get_clock(request: Request) -> Clock:
    clock: Clock = request.app.state.clock
    return clock


def get_rate_limiter(request: Request) -> RateLimiter:
    limiter: RateLimiter = request.app.state.rate_limiter
    return limiter


async def get_session(request: Request) -> AsyncIterator[AsyncSession]:
    async with request.app.state.sessionmaker() as session:
        yield session


def get_sessionmaker(request: Request) -> async_sessionmaker[AsyncSession]:
    sessionmaker: async_sessionmaker[AsyncSession] = request.app.state.sessionmaker
    return sessionmaker


SettingsDep = Annotated[Settings, Depends(get_settings_dep)]
ClockDep = Annotated[Clock, Depends(get_clock)]
SessionDep = Annotated[AsyncSession, Depends(get_session)]
SessionmakerDep = Annotated[async_sessionmaker[AsyncSession], Depends(get_sessionmaker)]
RateLimiterDep = Annotated[RateLimiter, Depends(get_rate_limiter)]

_bearer = HTTPBearer(auto_error=False)


def get_auth_service(session: SessionDep, settings: SettingsDep, clock: ClockDep) -> AuthService:
    return AuthService(session, settings, clock)


AuthServiceDep = Annotated[AuthService, Depends(get_auth_service)]


def client_ip(request: Request, settings: Settings) -> str:
    if settings.TRUST_PROXY_HEADERS:
        forwarded = request.headers.get("cf-connecting-ip")
        if forwarded:
            return forwarded.strip()[:64]
    return request.client.host if request.client else "unknown"


class AuthRateLimits:
    """Rate-limit policy for the auth endpoints (limits come from settings)."""

    def __init__(self, request: Request, settings: SettingsDep, limiter: RateLimiterDep) -> None:
        self._ip = client_ip(request, settings)
        self._settings = settings
        self._limiter = limiter

    async def _hit(self, key: str, limit: int, window_s: int) -> None:
        result = await self._limiter.hit(key, limit=limit, window_s=window_s)
        if not result.allowed:
            raise RateLimited(result.retry_after_s)

    async def check_register(self) -> None:
        s = self._settings
        await self._hit(f"register:{self._ip}", s.REGISTER_RATE_LIMIT, s.REGISTER_RATE_WINDOW_S)

    async def check_login(self, email: str) -> None:
        """Coarse per-IP bucket first, then the per-IP+email one (hashed: no raw PII kept)."""
        s = self._settings
        await self._hit(f"login-ip:{self._ip}", s.LOGIN_IP_RATE_LIMIT, s.LOGIN_IP_RATE_WINDOW_S)
        key = f"login:{self._ip}:{security.sha256_hex(email)[:32]}"
        await self._hit(key, s.LOGIN_RATE_LIMIT, s.LOGIN_RATE_WINDOW_S)


AuthRateLimitsDep = Annotated[AuthRateLimits, Depends()]


async def register_rate_limit(limits: AuthRateLimitsDep) -> None:
    await limits.check_register()


async def current_user(
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    session: SessionDep,
    settings: SettingsDep,
    clock: ClockDep,
) -> User:
    if credentials is None:
        raise TokenInvalid
    try:
        claims = security.decode_access_token(
            credentials.credentials,
            secret=settings.JWT_SECRET.get_secret_value(),
            now=clock(),
        )
    except security.AccessTokenError as exc:
        raise TokenInvalid from exc
    user = await session.get(User, claims.user_id)
    # Disabled users are cut off immediately, not only when the access token expires.
    if user is None or user.status is not UserStatus.ACTIVE:
        raise TokenInvalid
    # A password reset/change or a disable bumps session_version: older access tokens die at once.
    if user.session_version != claims.session_version:
        raise TokenInvalid
    return user


CurrentUser = Annotated[User, Depends(current_user)]


async def require_admin(user: CurrentUser) -> User:
    # Role comes from the DB row, not from the (possibly stale) JWT claim.
    if user.role is not UserRole.ADMIN:
        raise Forbidden
    return user


AdminUser = Annotated[User, Depends(require_admin)]
