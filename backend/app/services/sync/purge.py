"""Retention of the op journal (`sync_ops`). Scheduling comes with the background-jobs slice."""

from datetime import datetime

from sqlalchemy import delete
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import SyncOp


async def purge_sync_ops(session: AsyncSession, older_than: datetime) -> int:
    """Delete journal rows received before `older_than`; returns how many were removed.

    A client replaying an op older than the retention window is treated as a new op, which is
    harmless: LWW and sticky tombstones make re-application a no-op or `stale`.
    """
    result = await session.execute(delete(SyncOp).where(SyncOp.received_at < older_than))
    await session.commit()
    return int(result.rowcount)  # type: ignore[attr-defined]
