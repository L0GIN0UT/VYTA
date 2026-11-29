"""Replay the deletion ledger after a database restore (idempotent, no password involved)."""

import uuid
from dataclasses import dataclass
from pathlib import Path

import structlog
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.clock import Clock
from app.models import User, UserRole, UserStatus
from app.services.account.deletion import AccountDeleter
from app.services.account.ledger import pending_deletions, read_ledger

log = structlog.get_logger()

REAPPLY_LOCK_TIMEOUT_MS = 30_000
REAPPLY_RETRY_AFTER_S = 5


@dataclass(frozen=True)
class ReapplyResult:
    requested: int
    deleted: int


async def _is_last_active_admin(
    sessionmaker: async_sessionmaker[AsyncSession], user_id: uuid.UUID
) -> bool:
    async with sessionmaker() as session:
        admins = (
            await session.scalars(
                select(User.id).where(User.role == UserRole.ADMIN, User.status == UserStatus.ACTIVE)
            )
        ).all()
    return list(admins) == [user_id]


async def reapply_deletions(
    sessionmaker: async_sessionmaker[AsyncSession], ledger_file: Path, now: Clock
) -> ReapplyResult:
    user_ids = pending_deletions(read_ledger(ledger_file))
    # No ledger writes (the line already exists) and no last-admin guard: the deletion was
    # accepted when it was requested.
    deleter = AccountDeleter(
        sessionmaker,
        lock_timeout_ms=REAPPLY_LOCK_TIMEOUT_MS,
        retry_after_s=REAPPLY_RETRY_AFTER_S,
        ledger=None,
        now=now,
    )
    deleted = 0
    for user_id in user_ids:
        if await _is_last_active_admin(sessionmaker, user_id):
            log.warning("reapply_removes_last_admin", user_id=str(user_id))
        outcome = await deleter.delete(user_id, enforce_last_admin=False)
        deleted += int(outcome.deleted)
    log.info("deletions_reapplied", requested=len(user_ids), deleted=deleted)
    return ReapplyResult(requested=len(user_ids), deleted=deleted)
