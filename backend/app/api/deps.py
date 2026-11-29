import uuid
from collections.abc import AsyncIterator
from typing import Annotated, Literal

from fastapi import BackgroundTasks, Depends, Request, Response
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core import security
from app.core.clock import Clock
from app.core.config import Settings
from app.core.errors import Forbidden, RateLimited, TokenInvalid
from app.core.ratelimit import RateLimiter
from app.models import User, UserRole, UserStatus
from app.services.auth import AuthService
from app.services.email_flow_common import AddressGate
from app.services.mail import MailMessage, MailSender, dispatch
from app.services.password_flows import PasswordService
from app.services.registration import RegistrationService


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


def get_registration_service(
    session: SessionDep, settings: SettingsDep, clock: ClockDep
) -> RegistrationService:
    return RegistrationService(session, settings, clock)


def get_password_service(
    session: SessionDep, settings: SettingsDep, clock: ClockDep
) -> PasswordService:
    return PasswordService(session, settings, clock)


RegistrationServiceDep = Annotated[RegistrationService, Depends(get_registration_service)]
PasswordServiceDep = Annotated[PasswordService, Depends(get_password_service)]


async def no_store(response: Response) -> None:
    """Responses carrying tokens, codes or sessions must never be cached."""
    response.headers["Cache-Control"] = "no-store"


def get_mail_sender(request: Request) -> MailSender:
    sender: MailSender = request.app.state.mail_sender
    return sender


MailSenderDep = Annotated[MailSender, Depends(get_mail_sender)]


def send_after_response(
    background: BackgroundTasks, sender: MailSender, message: MailMessage | None
) -> None:
    """Mail goes out after the response, so the response time never depends on the address."""
    if message is not None:
        background.add_task(dispatch, sender, message)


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

    # ---- e-mail code flows -----------------------------------------------------------------

    async def check_code_start_ip(self, *, register: bool) -> None:
        """Per-IP limit; a 429 says nothing about any address."""
        s = self._settings
        if register:
            await self.check_register()
        else:
            await self._hit(
                f"forgot-ip:{self._ip}", s.CODE_START_IP_RATE_LIMIT, s.CODE_START_RATE_WINDOW_S
            )

    def address_gate(self, email: str) -> AddressGate:
        """Silent per-address bucket: False means "answer 202 as usual but send nothing".

        Handed to the service, which calls it only once the request is worth answering (a
        valid invite for registration), so invalid requests never spend an address bucket.
        """
        s = self._settings

        async def gate() -> bool:
            result = await self._limiter.hit(
                f"code-start:{security.sha256_hex(email)[:32]}",
                limit=s.CODE_START_EMAIL_RATE_LIMIT,
                window_s=s.CODE_START_RATE_WINDOW_S,
            )
            return result.allowed

        return gate

    async def check_code_verify(self, email: str) -> None:
        s = self._settings
        await self._hit(
            f"code-verify-ip:{self._ip}", s.CODE_VERIFY_IP_RATE_LIMIT, s.CODE_VERIFY_RATE_WINDOW_S
        )
        key = f"code-verify:{self._ip}:{security.sha256_hex(email)[:32]}"
        await self._hit(key, s.CODE_VERIFY_EMAIL_RATE_LIMIT, s.CODE_VERIFY_RATE_WINDOW_S)

    async def check_token_redeem(self) -> None:
        s = self._settings
        await self._hit(
            f"token-ip:{self._ip}", s.CODE_VERIFY_IP_RATE_LIMIT, s.CODE_VERIFY_RATE_WINDOW_S
        )

    async def check_me_password(
        self, user_id: uuid.UUID, *, phase: Literal["start", "complete"]
    ) -> None:
        """Per user and per IP, before any Argon2 work. Starting (Argon2 + mail) and completing
        (code guesses) have separate buckets so one cannot starve the other."""
        s = self._settings
        await self._hit(
            f"me-password-ip:{self._ip}", s.CODE_VERIFY_IP_RATE_LIMIT, s.CODE_VERIFY_RATE_WINDOW_S
        )
        await self._hit(
            f"me-password-{phase}:{user_id}",
            s.ME_PASSWORD_RATE_LIMIT,
            s.ME_PASSWORD_RATE_WINDOW_S,
        )

    async def check_admin_reset(self, admin_id: uuid.UUID) -> None:
        s = self._settings
        await self._hit(
            f"admin-reset:{admin_id}", s.PASSWORD_RESET_RATE_LIMIT, s.PASSWORD_RESET_RATE_WINDOW_S
        )


AuthRateLimitsDep = Annotated[AuthRateLimits, Depends()]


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
