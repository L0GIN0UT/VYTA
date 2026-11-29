"""User management for the admin API: listing, details, disable/enable (docs/api/admin.md).

Disable/enable follow the lock order of docs/architecture.md section 8: the target's refresh
tokens first, then the target row. For an admin target one id-ordered statement locks the
target, the actor and every active admin, so two admins acting on each other queue instead of
deadlocking (a plain-user target locks its own row, then the actor's). A residual deadlock
(40P01) is retried; a lock timeout or exhausted retries become a temporary failure (503).
"""

import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime

import structlog
from sqlalchemy import func, select, text
from sqlalchemy.exc import DBAPIError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core import security
from app.core.errors import (
    CannotModifySelf,
    Forbidden,
    InvalidCursor,
    LastAdmin,
    NotFound,
    TemporarilyUnavailable,
)
from app.db.errors import DEADLOCK, LOCK_NOT_AVAILABLE, sqlstate_of
from app.models import RefreshToken, User, UserRole, UserStatus
from app.services.sessions import (
    lock_user_for_credential_change,
    lock_user_tokens,
    revoke_all_sessions,
)

log = structlog.get_logger()

CURSOR_VERSION = "v1"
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


class AdminUserService:
    def __init__(
        self,
        sessionmaker: async_sessionmaker[AsyncSession],
        clock: Callable[[], datetime],
        lock_timeout_ms: int,
    ) -> None:
        self._sessionmaker = sessionmaker
        self._clock = clock
        self._lock_timeout_ms = lock_timeout_ms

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
                changed = await self._change_status_once(admin_id, user_id, target)
            except DBAPIError as exc:
                state = sqlstate_of(exc)
                if state == LOCK_NOT_AVAILABLE:
                    raise TemporarilyUnavailable(RETRY_AFTER_S) from exc
                if state != DEADLOCK:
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

    async def _change_status_once(
        self, admin_id: uuid.UUID, user_id: uuid.UUID, target: UserStatus
    ) -> bool:
        async with self._sessionmaker() as session, session.begin():
            await session.execute(text(f"SET LOCAL lock_timeout = {int(self._lock_timeout_ms)}"))
            role = await session.scalar(select(User.role).where(User.id == user_id))
            if role is None:
                raise NotFound
            user, active_admins = await _lock_for_status_change(session, admin_id, user_id, role)
            if user is None:
                raise NotFound
            if user.role is not role:
                raise TemporarilyUnavailable(RETRY_AFTER_S)  # changed hands while locking
            if admin_id not in active_admins:
                raise Forbidden  # the actor lost admin rights since `require_admin` ran
            if user.status is target:
                return False  # idempotent: nothing to change, nothing to revoke
            if target is UserStatus.DISABLED:
                if role is UserRole.ADMIN and not any(a != user_id for a in active_admins):
                    raise LastAdmin
                user.status = target
                await session.flush()
                await revoke_all_sessions(session, user_id, self._clock())
            else:
                user.status = target
            return True


async def _lock_for_status_change(
    session: AsyncSession, admin_id: uuid.UUID, user_id: uuid.UUID, role: UserRole
) -> tuple[User | None, set[uuid.UUID]]:
    """Lock tokens, then the target, the actor and the active admins; return the fresh target
    and the ids of the active admins.

    Admin target: one statement locks target + actor + active admins in id order, so two admins
    acting on each other queue behind one another instead of deadlocking (a target-first order
    would invert it). Plain-user target: the usual credential-change entry point, then the
    actor row; no other transaction waits on a plain user's row while holding an admin row.
    """
    if role is UserRole.ADMIN:
        await lock_user_tokens(session, user_id)
        rows = (
            await session.scalars(
                select(User)
                .where(
                    (User.role == UserRole.ADMIN) & (User.status == UserStatus.ACTIVE)
                    | User.id.in_([user_id, admin_id])
                )
                .order_by(User.id)
                .with_for_update(key_share=True)
                .execution_options(populate_existing=True)
            )
        ).all()
        target = next((u for u in rows if u.id == user_id), None)
        active = {u.id for u in rows if u.role is UserRole.ADMIN and u.status is UserStatus.ACTIVE}
        return target, active
    target = await lock_user_for_credential_change(session, user_id)
    actor_active = await session.scalar(
        select(User.id)
        .where(User.id == admin_id, User.role == UserRole.ADMIN, User.status == UserStatus.ACTIVE)
        .with_for_update(read=True)
    )
    return target, set() if actor_active is None else {actor_active}
