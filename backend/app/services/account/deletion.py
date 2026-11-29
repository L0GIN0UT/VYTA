"""Account deletion: one transaction removes the user and everything that hangs off it.

Order of locks (docs/architecture.md section 8): refresh_tokens -> user_sync_state -> users, via
`lock_user_for_deletion`. A sync push of the same user holds the counter lock, so the deletion
either waits for it (bounded by `lock_timeout`, then 503) or runs after it; it never orphans rows
because every per-user table references users with ON DELETE CASCADE.

Catalog foods the user created are handled before the cascade: not-yet-approved ones are deleted
(nobody else can see them); APPROVED ones were moderated into the shared catalog and other users
reference them, so they are anonymised (`created_by` and the units' `owner_id` set to NULL).
"""

import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime

import structlog
from sqlalchemy import and_, delete, func, or_, select, update
from sqlalchemy.exc import DBAPIError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.errors import LastAdmin, TemporarilyUnavailable, UserGone
from app.db.errors import DEADLOCK_DETECTED, TRANSIENT_SQLSTATES, sqlstate_of
from app.models import EmailCode, EmailToken, Food, FoodStatus, FoodUnit, User, UserRole, UserStatus
from app.services.account.ledger import DeletionLedger
from app.services.account.participants import PARTICIPANTS
from app.services.file_deletions import enqueue_file_deletion
from app.services.sessions import lock_user_for_deletion

log = structlog.get_logger()

# A deadlock aborts one transaction; one or two retries are enough in practice.
MAX_DEADLOCK_RETRIES = 2
FILE_DELETION_REASON = "account_deleted"


@dataclass(frozen=True)
class DeletionResult:
    deleted: bool
    storage_keys: tuple[str, ...] = ()


class AccountDeleter:
    def __init__(
        self,
        sessionmaker: async_sessionmaker[AsyncSession],
        *,
        lock_timeout_ms: int,
        retry_after_s: int,
        ledger: DeletionLedger | None,
        now: Callable[[], datetime],
    ) -> None:
        self._sessionmaker = sessionmaker
        self._lock_timeout_ms = lock_timeout_ms
        self._retry_after_s = retry_after_s
        self._ledger = ledger
        self._now = now

    async def delete(
        self, user_id: uuid.UUID, *, enforce_last_admin: bool = True
    ) -> DeletionResult:
        """Delete the account. `enforce_last_admin=False` is for replaying the ledger only."""
        for attempt in range(MAX_DEADLOCK_RETRIES + 1):
            try:
                return await self._attempt(user_id, enforce_last_admin)
            except UserGone:
                # Deleted by a concurrent request (double tap): the goal is already reached.
                return DeletionResult(deleted=False)
            except DBAPIError as exc:
                state = sqlstate_of(exc)
                if state == DEADLOCK_DETECTED and attempt < MAX_DEADLOCK_RETRIES:
                    log.warning("account_delete_deadlock_retry", attempt=attempt + 1)
                    continue
                if state in TRANSIENT_SQLSTATES:
                    raise TemporarilyUnavailable(self._retry_after_s) from exc
                raise
        raise AssertionError("unreachable")  # the loop returns or raises

    async def _attempt(self, user_id: uuid.UUID, enforce_last_admin: bool) -> DeletionResult:
        async with self._sessionmaker() as session:
            await session.execute(
                select(func.set_config("lock_timeout", f"{self._lock_timeout_ms}ms", True))
            )
            # lock_user_for_deletion creates the sync counter row, which needs the user to exist.
            if await session.scalar(select(User.id).where(User.id == user_id)) is None:
                await session.rollback()
                return DeletionResult(deleted=False)
            user = await lock_user_for_deletion(session, user_id)
            if user is None:
                await session.rollback()
                return DeletionResult(deleted=False)
            if enforce_last_admin:
                await self._guard_last_admin(session, user)
            keys = await self._remove_data(session, user_id, user.email)
            await session.flush()
            return await self._commit(session, user_id, keys)

    async def _guard_last_admin(self, session: AsyncSession, user: User) -> None:
        if user.role is not UserRole.ADMIN or user.status is not UserStatus.ACTIVE:
            return
        # One id-ordered lock over this admin and all active admins (the same order as
        # disable/enable), taken after the canonical token/sync-state/user locks, so two
        # concurrent "delete C" / "disable B" cannot both pass and leave no admin. A deadlock
        # is retried by `delete`.
        locked = (
            await session.scalars(
                select(User.id)
                .where(
                    or_(
                        User.id == user.id,
                        and_(User.role == UserRole.ADMIN, User.status == UserStatus.ACTIVE),
                    )
                )
                .order_by(User.id)
                .with_for_update(key_share=True)
            )
        ).all()
        others = [uid for uid in locked if uid != user.id]
        if not others:
            await session.rollback()
            raise LastAdmin

    async def _remove_data(
        self, session: AsyncSession, user_id: uuid.UUID, email: str
    ) -> tuple[str, ...]:
        # Units of the deleted foods go with them (ON DELETE CASCADE on food_units.food_id).
        await session.execute(
            delete(Food).where(Food.created_by == user_id, Food.status != FoodStatus.APPROVED)
        )
        await session.execute(
            update(FoodUnit).where(FoodUnit.owner_id == user_id).values(owner_id=None)
        )
        await session.execute(
            update(Food).where(Food.created_by == user_id).values(created_by=None)
        )
        keys: list[str] = []
        for participant in PARTICIPANTS:
            keys.extend(await participant.storage_keys(session, user_id))
        for key in dict.fromkeys(keys):
            await enqueue_file_deletion(session, key, FILE_DELETION_REASON)
        # Registration codes are addressed by e-mail only (no user_id), so the cascade misses them.
        await session.execute(delete(EmailCode).where(EmailCode.email == email))
        # Registration tokens carry the e-mail only (user_id is NULL until the account exists).
        await session.execute(delete(EmailToken).where(EmailToken.email == email))
        await session.execute(delete(User).where(User.id == user_id))
        return tuple(dict.fromkeys(keys))

    async def _commit(
        self, session: AsyncSession, user_id: uuid.UUID, keys: tuple[str, ...]
    ) -> DeletionResult:
        # The ledger line is written (and fsynced) right before COMMIT: written earlier, a
        # failed attempt (last admin, lock timeout) would leave a "requested" line for an
        # account that still exists, and a later replay would delete a live user.
        if self._ledger is not None:
            await self._ledger.append("requested", user_id, self._now())
        try:
            await session.commit()
        except BaseException:
            # The outcome of a failed COMMIT can be unknown (connection lost after the server
            # committed): only cancel the ledger line when the account provably still exists.
            await self._cancel_if_still_present(user_id)
            raise
        log.info("account_deleted", user_id=str(user_id))
        return DeletionResult(deleted=True, storage_keys=keys)

    async def _cancel_if_still_present(self, user_id: uuid.UUID) -> None:
        if self._ledger is None:
            return
        # A cancelled task (shutdown) skips this check and leaves "requested" on purpose: the
        # outcome is unknown, and a replay of the ledger is the safe default (see ADR-0011 D4).
        try:
            async with self._sessionmaker() as check:
                present = await check.scalar(select(User.id).where(User.id == user_id)) is not None
        except Exception as exc:
            log.warning("ledger_cancel_check_failed", error=type(exc).__name__)
            return
        if present:
            await self._ledger.append("cancelled", user_id, self._now())
