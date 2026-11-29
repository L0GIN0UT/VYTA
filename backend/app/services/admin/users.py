"""User management for the admin API: listing, details, disable/enable (docs/api/admin.md).

Disable/enable follow the lock order of docs/architecture.md section 8: the user's refresh tokens,
then the user row (`lock_user_for_credential_change`), then, only for the last-admin check, the
other active admin rows in id order. Two admins disabling each other can still deadlock in the
database (40P01): the transaction is retried and finally reported as a temporary failure.
"""

import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime

import structlog
from sqlalchemy import func, select
from sqlalchemy.exc import DBAPIError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core import security
from app.core.errors import (
    CannotModifySelf,
    InvalidCursor,
    LastAdmin,
    NotFound,
    TemporarilyUnavailable,
)
from app.models import RefreshToken, User, UserRole, UserStatus
from app.services.sessions import lock_user_for_credential_change, revoke_all_sessions

log = structlog.get_logger()

CURSOR_VERSION = "v1"
DEADLOCK_SQLSTATE = "40P01"
MAX_DEADLOCK_RETRIES = 2
RETRY_AFTER_S = 1
MAX_QUERY_LENGTH = 64


@dataclass(frozen=True)
class AdminUserDetails:
    user: User
    last_active_at: datetime | None
    active_sessions: int


@dataclass(frozen=True)
class AdminUserPageResult:
    items: list[User]
    next_cursor: str | None


def encode_cursor(user_id: uuid.UUID) -> str:
    return security.b64url_encode(f"{CURSOR_VERSION}:{user_id}")


def decode_cursor(cursor: str) -> uuid.UUID:
    try:
        version, _, value = security.b64url_decode(cursor).partition(":")
        if version != CURSOR_VERSION:
            raise ValueError("unknown cursor version")
        return uuid.UUID(value)
    except ValueError as exc:  # includes UnicodeDecodeError / binascii.Error
        raise InvalidCursor from exc


def parse_user_id(raw: str) -> uuid.UUID:
    """A malformed id is "no such user" (404), not a validation error."""
    try:
        return uuid.UUID(raw)
    except ValueError as exc:
        raise NotFound from exc


def _is_deadlock(exc: DBAPIError) -> bool:
    for candidate in (exc.orig, getattr(exc.orig, "__cause__", None)):
        if getattr(candidate, "sqlstate", None) == DEADLOCK_SQLSTATE:
            return True
    return False


class AdminUserService:
    def __init__(
        self,
        sessionmaker: async_sessionmaker[AsyncSession],
        clock: Callable[[], datetime],
    ) -> None:
        self._sessionmaker = sessionmaker
        self._clock = clock

    async def list_page(
        self, *, status: UserStatus | None, q: str | None, limit: int, cursor: str | None
    ) -> AdminUserPageResult:
        """Newest first (UUIDv7 ids are creation-ordered), keyset-paginated."""
        stmt = select(User).order_by(User.id.desc()).limit(limit + 1)
        if status is not None:
            stmt = stmt.where(User.status == status)
        needle = (q or "").strip()[:MAX_QUERY_LENGTH]
        if needle:
            # autoescape: `%`, `_` and the escape character are matched literally.
            stmt = stmt.where(User.email.icontains(needle, autoescape=True))
        if cursor is not None:
            stmt = stmt.where(User.id < decode_cursor(cursor))
        async with self._sessionmaker() as session:
            rows = list((await session.scalars(stmt)).all())
        page = rows[:limit]
        next_cursor = encode_cursor(page[-1].id) if len(rows) > limit else None
        return AdminUserPageResult(items=page, next_cursor=next_cursor)

    async def get(self, user_id: uuid.UUID) -> AdminUserDetails:
        now = self._clock()
        async with self._sessionmaker() as session:
            user = await session.get(User, user_id)
            if user is None:
                raise NotFound
            last_active_at, active = (
                await session.execute(
                    select(
                        func.max(RefreshToken.created_at),
                        func.count().filter(
                            RefreshToken.revoked_at.is_(None), RefreshToken.expires_at > now
                        ),
                    ).where(RefreshToken.user_id == user_id)
                )
            ).one()
        return AdminUserDetails(user=user, last_active_at=last_active_at, active_sessions=active)

    async def disable(self, admin_id: uuid.UUID, user_id: uuid.UUID) -> AdminUserDetails:
        await self._change_status(admin_id, user_id, UserStatus.DISABLED)
        return await self.get(user_id)

    async def enable(self, admin_id: uuid.UUID, user_id: uuid.UUID) -> AdminUserDetails:
        await self._change_status(admin_id, user_id, UserStatus.ACTIVE)
        return await self.get(user_id)

    async def _change_status(
        self, admin_id: uuid.UUID, user_id: uuid.UUID, target: UserStatus
    ) -> None:
        if admin_id == user_id:
            raise CannotModifySelf
        for attempt in range(MAX_DEADLOCK_RETRIES + 1):
            try:
                changed = await self._change_status_once(user_id, target)
            except DBAPIError as exc:
                if not _is_deadlock(exc):
                    raise
                log.warning("admin_user_status_deadlock", attempt=attempt)
                continue
            # Ids only: no email or other user data.
            log.info(
                "admin_action",
                admin_id=str(admin_id),
                action="disable" if target is UserStatus.DISABLED else "enable",
                user_id=str(user_id),
                changed=changed,
            )
            return
        raise TemporarilyUnavailable(RETRY_AFTER_S)

    async def _change_status_once(self, user_id: uuid.UUID, target: UserStatus) -> bool:
        async with self._sessionmaker() as session, session.begin():
            user = await lock_user_for_credential_change(session, user_id)
            if user is None:
                raise NotFound
            if user.status is target:
                return False  # idempotent: nothing to change, nothing to revoke
            if target is UserStatus.DISABLED:
                if user.role is UserRole.ADMIN:
                    await _require_another_active_admin(session, user_id)
                user.status = target
                await session.flush()
                await revoke_all_sessions(session, user_id, self._clock())
            else:
                user.status = target
            return True


async def _require_another_active_admin(session: AsyncSession, user_id: uuid.UUID) -> None:
    """Lock the active admins in id order and refuse to remove the last one."""
    admin_ids = await session.scalars(
        select(User.id)
        .where(User.role == UserRole.ADMIN, User.status == UserStatus.ACTIVE)
        .order_by(User.id)
        .with_for_update(key_share=True)
    )
    if not any(other != user_id for other in admin_ids):
        raise LastAdmin
