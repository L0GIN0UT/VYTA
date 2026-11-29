"""Retention of the op journal (`sync_ops`); scheduled by the maintenance job `purge_sync_ops`."""

from datetime import datetime

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

DEFAULT_BATCH_SIZE = 1000


async def purge_sync_ops_batch(
    session: AsyncSession, older_than: datetime, limit: int = DEFAULT_BATCH_SIZE
) -> int:
    """Delete at most `limit` journal rows received before `older_than`; the caller commits.

    A client replaying an op older than the retention window is treated as a new op, which is
    harmless: LWW and sticky tombstones make re-application a no-op or `stale`.
    """
    result = await session.execute(
        text(
            "DELETE FROM sync_ops WHERE ctid IN ("
            "SELECT ctid FROM sync_ops WHERE received_at < :cutoff LIMIT :n)"
        ),
        {"cutoff": older_than, "n": limit},
    )
    return int(result.rowcount)  # type: ignore[attr-defined]


async def purge_sync_ops(
    session: AsyncSession, older_than: datetime, *, batch_size: int = DEFAULT_BATCH_SIZE
) -> int:
    """Delete all rows older than the cutoff in short transactions; returns how many."""
    total = 0
    while True:
        removed = await purge_sync_ops_batch(session, older_than, batch_size)
        await session.commit()
        total += removed
        if removed < batch_size:
            return total
