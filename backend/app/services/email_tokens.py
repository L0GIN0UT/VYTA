"""Single-use registration / password-reset tokens issued after a correct e-mail code."""

import secrets
import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core import security
from app.core.config import Settings
from app.core.ids import uuid7
from app.models import EmailToken

KIND_REGISTRATION = "registration"
KIND_PASSWORD_RESET = "password_reset"  # noqa: S105  (token kind label, not a secret)
MAX_TOKEN_INPUT_LENGTH = security.TOKEN_MAX_LENGTH


@dataclass(frozen=True)
class TokenGrant:
    token: str
    expires_in_s: int


class EmailTokenService:
    """Callers own the transaction. `consume` is atomic, so a token works exactly once."""

    def __init__(
        self, session: AsyncSession, settings: Settings, clock: Callable[[], datetime]
    ) -> None:
        self._session = session
        self._settings = settings
        self._clock = clock

    @property
    def ttl_s(self) -> int:
        return self._settings.EMAIL_TOKEN_TTL_MIN * 60

    async def mint(
        self,
        *,
        kind: str,
        email: str,
        user_id: uuid.UUID | None = None,
        invite_id: uuid.UUID | None = None,
    ) -> str:
        raw = secrets.token_urlsafe(32)
        now = self._clock()
        self._session.add(
            EmailToken(
                id=uuid7(),
                kind=kind,
                token_hash=security.sha256_hex(raw),
                email=email,
                user_id=user_id,
                invite_id=invite_id,
                created_at=now,
                expires_at=now + timedelta(seconds=self.ttl_s),
            )
        )
        await self._session.flush()
        return raw

    async def peek(self, raw: str, kind: str) -> EmailToken | None:
        """Cheap pre-check (no lock, nothing changes); `consume` is the authority."""
        if not raw or len(raw) > MAX_TOKEN_INPUT_LENGTH:
            return None
        return (
            await self._session.execute(
                select(EmailToken).where(
                    EmailToken.token_hash == security.sha256_hex(raw),
                    EmailToken.kind == kind,
                    EmailToken.consumed_at.is_(None),
                    EmailToken.expires_at > self._clock(),
                )
            )
        ).scalar_one_or_none()

    async def consume(self, raw: str, kind: str) -> bool:
        """Mark the token used; False if it was already used, expired or unknown."""
        if not raw or len(raw) > MAX_TOKEN_INPUT_LENGTH:
            return False
        now = self._clock()
        used = (
            await self._session.execute(
                update(EmailToken)
                .where(
                    EmailToken.token_hash == security.sha256_hex(raw),
                    EmailToken.kind == kind,
                    EmailToken.consumed_at.is_(None),
                    EmailToken.expires_at > now,
                )
                .values(consumed_at=now)
                .returning(EmailToken.id)
                .execution_options(synchronize_session=False)
            )
        ).scalar_one_or_none()
        return used is not None

    async def invalidate_for_user(self, user_id: uuid.UUID) -> None:
        """Spend every outstanding reset token of the user (after a password change)."""
        await self._session.execute(
            update(EmailToken)
            .where(EmailToken.user_id == user_id, EmailToken.consumed_at.is_(None))
            .values(consumed_at=self._clock())
            .execution_options(synchronize_session=False)
        )
