import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta

import structlog
from sqlalchemy import select, text, update
from sqlalchemy.exc import DBAPIError, IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core import security
from app.core.config import Settings
from app.core.errors import (
    AccountDisabled,
    EmailTaken,
    InvalidCredentials,
    InviteInvalid,
    RefreshReused,
    TokenInvalid,
    WeakPassword,
)
from app.core.ids import uuid7
from app.models import Invite, RefreshToken, User, UserRole, UserStatus

log = structlog.get_logger()

MIN_PASSWORD_LENGTH = 10
MAX_PASSWORD_LENGTH = 128
MAX_INVITE_INPUT_LENGTH = 64


@dataclass(frozen=True)
class IssuedSession:
    access_token: str
    refresh_token: str
    expires_in: int
    user: User


def validate_password(password: str) -> None:
    if not MIN_PASSWORD_LENGTH <= len(password) <= MAX_PASSWORD_LENGTH:
        raise WeakPassword


class AuthService:
    """Auth use cases. Commits its own transactions; callers pass a fresh session per request."""

    def __init__(
        self, session: AsyncSession, settings: Settings, clock: Callable[[], datetime]
    ) -> None:
        self._session = session
        self._settings = settings
        self._clock = clock

    # ---- register -------------------------------------------------------------------------

    async def register(self, *, invite_code: str, email: str, password: str) -> IssuedSession:
        validate_password(password)
        # Cheap rejection first: no Argon2 work for malformed codes.
        canonical = (
            security.normalize_invite_code(invite_code)
            if len(invite_code) <= MAX_INVITE_INPUT_LENGTH
            else None
        )
        if canonical is None:
            raise InviteInvalid
        code_hash = security.hash_invite_code(canonical)
        # Hash before taking the invite row lock so the lock is held only briefly.
        password_hash = await security.hash_password(password)
        now = self._clock()

        # Row lock: a concurrent registration with the same code waits here, then sees used_by.
        invite = (
            await self._session.execute(
                select(Invite).where(Invite.code_hash == code_hash).with_for_update()
            )
        ).scalar_one_or_none()
        if (
            invite is None
            or invite.used_by is not None
            or invite.revoked_at is not None
            or invite.expires_at <= now
        ):
            raise InviteInvalid

        # Checked only after the invite is valid, so e-mail existence is not probeable without
        # a live invite code.
        if await self._email_taken(email):
            raise EmailTaken

        user = User(email=email, password_hash=password_hash)
        self._session.add(user)
        try:
            await self._session.flush()
        except IntegrityError as exc:
            raise EmailTaken from exc
        invite.used_by = user.id
        invite.used_at = now
        issued = await self._issue(user, family_id=uuid7(), now=now)
        await self._session.commit()
        log.info("user_registered", user_id=str(user.id))
        return issued

    # ---- login ----------------------------------------------------------------------------

    async def login(self, *, email: str, password: str) -> IssuedSession:
        user = (
            await self._session.execute(select(User).where(User.email == email))
        ).scalar_one_or_none()
        if user is None:
            # Equalize timing with the real-account path.
            await security.verify_against_dummy(password)
            raise InvalidCredentials
        seen_version = user.session_version
        old_hash = user.password_hash
        if not await security.verify_password(old_hash, password):
            log.info("login_failed", user_id=str(user.id))
            raise InvalidCredentials
        if user.status is not UserStatus.ACTIVE:
            log.info("login_disabled_account", user_id=str(user.id))
            raise AccountDisabled
        # All Argon2 work happens before any lock is taken.
        new_hash = (
            await security.hash_password(password)
            if security.password_needs_rehash(old_hash)
            else None
        )
        # Re-read the row FOR SHARE (blocks a concurrent reset/disable until we commit, so its
        # revoke sees our new token) and refuse if the session version moved meanwhile. Every
        # password change goes through revoke_all_sessions, which bumps the version. Relies on
        # READ COMMITTED (the default).
        fresh = (
            await self._session.execute(
                select(User)
                .where(User.id == user.id)
                .with_for_update(read=True)
                .execution_options(populate_existing=True)
            )
        ).scalar_one_or_none()
        if fresh is None or fresh.session_version != seen_version:
            log.info("login_raced_with_credential_change", user_id=str(user.id))
            raise InvalidCredentials
        if fresh.status is not UserStatus.ACTIVE:
            raise AccountDisabled
        user = fresh
        issued = await self._issue(user, family_id=uuid7(), now=self._clock())
        await self._session.commit()
        if new_hash is not None:
            try:
                await self._rehash(user.id, old_hash, new_hash, seen_version)
            except DBAPIError:
                # The session is already committed and valid; the upgrade is retried next login.
                await self._session.rollback()
                await self._session.refresh(issued.user)
                log.warning("login_rehash_failed", user_id=str(issued.user.id))
        return issued

    async def _rehash(
        self, user_id: uuid.UUID, old_hash: str, new_hash: str, session_version: int
    ) -> None:
        """Upgrade the stored hash in its own short transaction (no Argon2, no other locks).

        Conditional: if the password was changed (version bump) or another login already
        rehashed, nothing is written.
        """
        await self._session.execute(
            update(User)
            .where(
                User.id == user_id,
                User.password_hash == old_hash,
                User.session_version == session_version,
            )
            .values(password_hash=new_hash)
            .execution_options(synchronize_session=False)
        )
        await self._session.commit()

    # ---- refresh / logout -----------------------------------------------------------------

    async def refresh(self, *, refresh_token: str) -> IssuedSession:
        now = self._clock()
        token = await self._lock_token(refresh_token)
        if token is None:
            raise TokenInvalid

        if token.revoked_at is not None:
            if token.replaced_by is None:
                raise TokenInvalid  # revoked by logout / earlier reuse detection
            grace = timedelta(seconds=self._settings.REFRESH_REUSE_GRACE_S)
            if now - token.revoked_at < grace:
                # Most likely a client double-fire racing the rotation: refuse, keep the family.
                raise TokenInvalid
            # An already-rotated token came back late: assume theft, kill the whole family.
            await self._revoke_family(token.family_id, now)
            await self._session.commit()
            log.warning(
                "refresh_reuse_detected",
                user_id=str(token.user_id),
                family_id=str(token.family_id),
            )
            raise RefreshReused
        if token.expires_at <= now:
            raise TokenInvalid

        user = await self._session.get(User, token.user_id)
        if user is None or user.status is not UserStatus.ACTIVE:
            await self._revoke_family(token.family_id, now)
            await self._session.commit()
            raise TokenInvalid

        issued = await self._issue(user, family_id=token.family_id, now=now, previous=token)
        await self._session.commit()
        return issued

    async def logout(self, *, refresh_token: str) -> None:
        token = await self._lock_token(refresh_token)
        if token is None:
            return
        await self._revoke_family(token.family_id, self._clock())
        await self._session.commit()

    # ---- helpers --------------------------------------------------------------------------

    async def _email_taken(self, email: str) -> bool:
        found = (
            await self._session.execute(select(User.id).where(User.email == email))
        ).scalar_one_or_none()
        return found is not None

    async def _lock_token(self, raw: str) -> RefreshToken | None:
        """Resolve the token, serialize on its family, then re-read it under the lock.

        Refresh/logout/reuse-revocation of one family run one at a time, so a revocation can
        never miss a token that a concurrent rotation just issued.
        """
        token_hash = security.hash_refresh_token(raw)
        family_id = (
            await self._session.execute(
                select(RefreshToken.family_id).where(RefreshToken.token_hash == token_hash)
            )
        ).scalar_one_or_none()
        if family_id is None:
            return None
        await self._session.execute(
            text("SELECT pg_advisory_xact_lock(hashtextextended(:family, 0))"),
            {"family": str(family_id)},
        )
        # Lock the WHOLE family in id order (the order every bulk revoker uses) before touching
        # the presented token: locking the presented row first would invert the order against
        # a concurrent revoke_all_sessions when that row is not the family's smallest id.
        await self._lock_family(family_id)
        return (
            await self._session.execute(
                select(RefreshToken)
                .where(RefreshToken.token_hash == token_hash)
                .execution_options(populate_existing=True)
            )
        ).scalar_one_or_none()

    async def _lock_family(self, family_id: uuid.UUID) -> None:
        await self._session.execute(
            select(RefreshToken.id)
            .where(RefreshToken.family_id == family_id)
            .order_by(RefreshToken.id)
            .with_for_update()
        )

    async def _revoke_family(self, family_id: uuid.UUID, now: datetime) -> None:
        # Idempotent when the caller already holds the family locks (see _lock_token).
        await self._lock_family(family_id)
        await self._session.execute(
            update(RefreshToken)
            .where(RefreshToken.family_id == family_id, RefreshToken.revoked_at.is_(None))
            .values(revoked_at=now)
        )

    async def _issue(
        self,
        user: User,
        *,
        family_id: uuid.UUID,
        now: datetime,
        previous: RefreshToken | None = None,
    ) -> IssuedSession:
        raw = security.generate_refresh_token()
        row = RefreshToken(
            user_id=user.id,
            token_hash=security.hash_refresh_token(raw),
            family_id=family_id,
            created_at=now,
            expires_at=now + timedelta(days=self._settings.REFRESH_TTL_DAYS),
        )
        self._session.add(row)
        await self._session.flush()
        if previous is not None:
            previous.revoked_at = now
            previous.replaced_by = row.id
        access = security.create_access_token(
            user_id=user.id,
            role=user.role.value,
            session_version=user.session_version,
            secret=self._settings.JWT_SECRET.get_secret_value(),
            now=now,
            ttl_s=self._settings.JWT_ACCESS_TTL_S,
        )
        return IssuedSession(
            access_token=access,
            refresh_token=raw,
            expires_in=self._settings.JWT_ACCESS_TTL_S,
            user=user,
        )


async def create_user(
    session: AsyncSession, *, email: str, password: str, role: UserRole = UserRole.USER
) -> User:
    """Create a user directly (CLI/bootstrap). Raises EmailTaken / WeakPassword."""
    validate_password(password)
    password_hash = await security.hash_password(password)
    user = User(email=email, password_hash=password_hash, role=role)
    session.add(user)
    try:
        await session.commit()
    except IntegrityError as exc:
        await session.rollback()
        raise EmailTaken from exc
    return user
