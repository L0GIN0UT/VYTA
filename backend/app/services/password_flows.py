"""Forgot / reset / change password with e-mailed codes, and the admin-issued fallback code.

Every transaction that sets a password follows the same shape (docs/architecture.md section 8):
Argon2 outside any lock -> `lock_user_for_credential_change` (refresh tokens, then the user row)
-> consume the code/token atomically -> set the hash -> `revoke_all_sessions` (bumps
`session_version`) -> revoke the user's other codes and tokens -> commit.
"""

import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta

import structlog
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core import security
from app.core.config import Settings
from app.core.errors import (
    EmailCodeCooldown,
    EmailCodeInvalid,
    Forbidden,
    NotFound,
    PasswordMismatch,
    RateLimited,
    ResetTokenInvalid,
    TemporarilyUnavailable,
    UserDisabled,
)
from app.models import User, UserRole, UserStatus
from app.services.auth import AuthService, IssuedSession, validate_password
from app.services.email_codes import Capped, Cooldown, EmailCodeService, Issued, canonical_email
from app.services.email_flow_common import AddressGate, code_mail
from app.services.email_tokens import KIND_PASSWORD_RESET, EmailTokenService, TokenGrant
from app.services.mail import MailMessage
from app.services.mail_templates import render_code_mail
from app.services.sessions import lock_user_for_credential_change, revoke_all_sessions

log = structlog.get_logger()

PURPOSE_RESET = "password_reset"
PURPOSE_CHANGE = "password_change"
ADMIN_RETRY_AFTER_S = 1


@dataclass(frozen=True)
class AdminResetCode:
    code: str
    expires_at: datetime


class PasswordService:
    def __init__(
        self, session: AsyncSession, settings: Settings, clock: Callable[[], datetime]
    ) -> None:
        self._session = session
        self._settings = settings
        self._clock = clock
        self._codes = EmailCodeService(session, settings, clock)
        self._tokens = EmailTokenService(session, settings, clock)
        self._auth = AuthService(session, settings, clock)

    # ---- forgot (public) -------------------------------------------------------------------

    async def forgot(
        self, *, email: str, address_gate: AddressGate | None = None
    ) -> MailMessage | None:
        """Mail a reset code if the account exists and is active; otherwise do nothing visible.

        Unknown, disabled and throttled addresses run the same read queries and a commit, so the
        work done does not depend on whether the account exists (see docs/api/auth.md for the
        residual timing difference).
        """
        address = canonical_email(email)
        allowed = True if address_gate is None else await address_gate()
        user_id: uuid.UUID | None = None
        if allowed:
            user_id = (
                await self._session.execute(select(User.id).where(User.email == address))
            ).scalar_one_or_none()
        user = (
            await lock_user_for_credential_change(self._session, user_id)
            if user_id is not None
            else None
        )
        if user is None or user.status is not UserStatus.ACTIVE:
            await self._codes.dummy_issue(purpose=PURPOSE_RESET, email=address)
            await self._session.commit()
            return None
        result = await self._codes.issue(purpose=PURPOSE_RESET, email=user.email, user_id=user.id)
        await self._session.commit()
        return code_mail(result, purpose=PURPOSE_RESET, to=user.email, settings=self._settings)

    async def verify_reset(self, *, email: str, code: str) -> TokenGrant:
        verified = await self._codes.check(purpose=PURPOSE_RESET, email=email, code=code)
        if verified.user_id is None:
            raise EmailCodeInvalid
        user = await lock_user_for_credential_change(self._session, verified.user_id)
        if user is None or user.status is not UserStatus.ACTIVE:
            await self._session.rollback()
            raise EmailCodeInvalid
        if not await self._codes.consume(verified.id):
            await self._session.rollback()
            raise EmailCodeInvalid
        raw = await self._tokens.mint(kind=KIND_PASSWORD_RESET, email=user.email, user_id=user.id)
        await self._session.commit()
        return TokenGrant(token=raw, expires_in_s=self._tokens.ttl_s)

    async def reset(self, *, reset_token: str, new_password: str) -> None:
        validate_password(new_password)
        bound = await self._tokens.peek(reset_token, KIND_PASSWORD_RESET)
        if bound is None or bound.user_id is None:
            raise ResetTokenInvalid
        user_id = bound.user_id
        # End the read transaction before the Argon2 work.
        await self._session.rollback()
        password_hash = await security.hash_password(new_password)

        user = await lock_user_for_credential_change(self._session, user_id)
        if user is None or user.status is not UserStatus.ACTIVE:
            await self._session.rollback()
            raise ResetTokenInvalid
        if not await self._tokens.consume(reset_token, KIND_PASSWORD_RESET):
            await self._session.rollback()
            raise ResetTokenInvalid
        await self._set_password(user, password_hash)
        await self._session.commit()
        log.info("password_reset", user_id=str(user_id))

    # ---- signed-in change / forgot-start ----------------------------------------------------

    async def change_start(self, *, user: User, current_password: str) -> MailMessage:
        """Re-confirm the current password (Argon2, outside locks), then mail a change code."""
        user_id, current_hash = user.id, user.password_hash
        await self._session.rollback()  # no open read transaction during Argon2
        if not await security.verify_password(current_hash, current_password):
            log.info("password_change_wrong_current", user_id=str(user_id))
            raise PasswordMismatch
        return await self._start_for_user(user_id, PURPOSE_CHANGE)

    async def forgot_start(self, *, user: User) -> MailMessage:
        """ "I don't remember my current password": a reset code to the account address."""
        return await self._start_for_user(user.id, PURPOSE_RESET)

    async def complete(
        self, *, user: User, code: str, new_password: str, purpose: str
    ) -> IssuedSession:
        """Verify the code, set the password, revoke every session, issue one for this device."""
        validate_password(new_password)
        user_id, email = user.id, user.email
        verified = await self._codes.check(purpose=purpose, email=email, code=code, user_id=user_id)
        password_hash = await security.hash_password(new_password)

        locked = await lock_user_for_credential_change(self._session, user_id)
        if locked is None or locked.status is not UserStatus.ACTIVE:
            await self._session.rollback()
            raise EmailCodeInvalid
        if not await self._codes.consume(verified.id):
            await self._session.rollback()
            raise EmailCodeInvalid
        await self._set_password(locked, password_hash)
        issued = await self._auth.issue_session(locked)
        await self._session.commit()
        log.info("password_changed", user_id=str(user_id), purpose=purpose)
        return issued

    # ---- admin fallback ---------------------------------------------------------------------

    async def issue_admin_code(self, *, admin_id: uuid.UUID, user_id: uuid.UUID) -> AdminResetCode:
        """Issue a password_reset code for the user; returned once, only its HMAC is stored."""
        user = await lock_user_for_credential_change(self._session, user_id)
        if user is None:
            await self._session.rollback()
            raise NotFound
        # Another administrator's password is not reset through this fallback (a code works
        # without any mailbox access), only the caller's own and ordinary users'.
        if user.role is UserRole.ADMIN and user.id != admin_id:
            await self._session.rollback()
            raise Forbidden
        if user.status is not UserStatus.ACTIVE:
            await self._session.rollback()
            raise UserDisabled
        result = await self._codes.issue(
            purpose=PURPOSE_RESET,
            email=user.email,
            user_id=user.id,
            created_by=admin_id,
            ttl=timedelta(hours=self._settings.PASSWORD_RESET_TTL_H),
            admin=True,
        )
        if not isinstance(result, Issued):
            await self._session.rollback()
            raise TemporarilyUnavailable(ADMIN_RETRY_AFTER_S)
        await self._session.commit()
        log.info("admin_password_reset_code_issued", admin_id=str(admin_id), user_id=str(user_id))
        return AdminResetCode(code=result.code, expires_at=result.expires_at)

    # ---- helpers ---------------------------------------------------------------------------

    async def _start_for_user(self, user_id: uuid.UUID, purpose: str) -> MailMessage:
        user = await lock_user_for_credential_change(self._session, user_id)
        if user is None or user.status is not UserStatus.ACTIVE:
            await self._session.rollback()
            raise NotFound
        result = await self._codes.issue(purpose=purpose, email=user.email, user_id=user.id)
        await self._session.commit()
        if isinstance(result, Cooldown):
            raise EmailCodeCooldown(result.retry_after_s)
        if isinstance(result, Capped):
            raise RateLimited(result.retry_after_s)
        return render_code_mail(
            purpose=purpose,
            to=user.email,
            code=result.code,
            ttl_minutes=self._settings.EMAIL_CODE_TTL_MIN,
        )

    async def _set_password(self, user: User, password_hash: str) -> None:
        """Caller holds the credential-change locks and commits."""
        user.password_hash = password_hash
        await self._session.flush()
        await revoke_all_sessions(self._session, user.id, self._clock())
        await self._session.refresh(user)  # picks up the bumped session_version
        await self._codes.revoke_active_for_user(user.id)
        await self._tokens.invalidate_for_user(user.id)
