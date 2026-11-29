"""Server-wide sync epoch: bumped after a database restore so old pull cursors reset.

A restored backup may be behind what clients already pulled; a cursor whose seq happens to
still be valid would then silently skip rows. Cursors carry the epoch and a mismatch makes the
client re-pull from zero (docs/api/sync.md).
"""

import structlog
from sqlalchemy import BigInteger, cast, func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import ServerState

log = structlog.get_logger()

MICROS_PER_S = 1_000_000


class ServerStateMissing(RuntimeError):
    """server_state has no row: pulling would hand out cursors without an epoch (fail closed)."""


async def current_epoch(session: AsyncSession) -> int:
    epoch = await session.scalar(select(ServerState.sync_epoch).where(ServerState.id == 1))
    if epoch is None:
        log.error("server_state_missing")
        raise ServerStateMissing
    return int(epoch)


async def bump_sync_epoch(session: AsyncSession) -> int:
    """Move the epoch forward and return the new value. The caller commits.

    Strictly monotonic across restores: restoring an older dump also restores its (older)
    `sync_epoch`, and a plain `+ 1` would then re-issue an epoch that clients already hold
    cursors for. The wall clock (microseconds) is a high-water mark that survives any restore.
    """
    clock_epoch = cast(func.extract("epoch", func.clock_timestamp()) * MICROS_PER_S, BigInteger)
    new_epoch = await session.scalar(
        update(ServerState)
        .where(ServerState.id == 1)
        .values(sync_epoch=func.greatest(ServerState.sync_epoch + 1, clock_epoch))
        .returning(ServerState.sync_epoch)
    )
    if new_epoch is None:
        raise ServerStateMissing
    return int(new_epoch)
