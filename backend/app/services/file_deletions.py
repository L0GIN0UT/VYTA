"""Queue of stored files to delete after the row that owned them is gone.

Keys are queued in the transaction that dropped the owner row (never lost on a crash) and removed
afterwards: best-effort right after the commit, and by the `file_deletions_drain` job with
exponential backoff for whatever failed.
"""

import asyncio
from collections.abc import Callable, Collection
from datetime import datetime, timedelta
from pathlib import Path
from typing import Protocol

import structlog
from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.models import PendingFileDeletion

log = structlog.get_logger()

BASE_BACKOFF = timedelta(minutes=1)
MAX_BACKOFF = timedelta(hours=6)
# 1 min * 2**9 > 6 h: beyond this the cap applies anyway (and the product cannot overflow).
MAX_BACKOFF_EXPONENT = 9
DEFAULT_BATCH_SIZE = 50
MAX_ERROR_LENGTH = 500
# After this many failures a file is dead: no more retries, shown to the operator.
MAX_ATTEMPTS = 10


class FileStore(Protocol):
    async def delete(self, storage_key: str) -> None:
        """Remove the file; a file that is already gone is success. Raises OSError otherwise."""
        ...


class LocalFileStore:
    """Files below one root directory; keys can never address anything outside of it."""

    def __init__(self, root: Path) -> None:
        self._root = root.resolve()

    def _path(self, storage_key: str) -> Path:
        path = (self._root / storage_key).resolve()
        # An empty key would address the root itself.
        if not storage_key or path == self._root or not path.is_relative_to(self._root):
            raise OSError("storage key is empty or escapes the storage root")
        return path

    async def delete(self, storage_key: str) -> None:
        path = self._path(storage_key)
        await asyncio.to_thread(path.unlink, missing_ok=True)


async def enqueue_file_deletion(session: AsyncSession, storage_key: str, reason: str) -> None:
    """Queue `storage_key` in the caller's transaction.

    ON CONFLICT DO NOTHING: enqueueing the same key twice (retried deletion, overlapping flows)
    is harmless and must not fail the surrounding transaction.
    """
    await session.execute(
        insert(PendingFileDeletion)
        .values(storage_key=storage_key, reason=reason)
        .on_conflict_do_nothing(index_elements=[PendingFileDeletion.storage_key])
    )


def backoff_after(attempts: int) -> timedelta:
    """Delay before the next try after `attempts` failures (1 min, 2, 4, ... capped)."""
    delay: timedelta = BASE_BACKOFF * (2 ** min(max(attempts - 1, 0), MAX_BACKOFF_EXPONENT))
    return min(delay, MAX_BACKOFF)


async def _process(
    session: AsyncSession, store: FileStore, rows: list[PendingFileDeletion], now: datetime
) -> int:
    removed = 0
    for row in rows:
        try:
            await store.delete(row.storage_key)
        except OSError as exc:
            row.attempts += 1
            row.next_attempt_at = now + backoff_after(row.attempts)
            row.last_error = type(exc).__name__[:MAX_ERROR_LENGTH]  # class name only, no path
            if row.attempts >= MAX_ATTEMPTS:
                log.error("file_deletion_dead", attempts=row.attempts)
            else:
                log.warning("file_delete_failed", attempts=row.attempts)
            continue
        await session.delete(row)
        removed += 1
    return removed


async def drain_file_deletions(
    sessionmaker: async_sessionmaker[AsyncSession],
    store: FileStore,
    now: datetime,
    *,
    batch_size: int = DEFAULT_BATCH_SIZE,
    stopping: Callable[[], bool] = lambda: False,
) -> int:
    """Process due rows in batches; returns how many files were removed."""
    removed = 0
    while not stopping():
        async with sessionmaker() as session:
            rows = list(
                await session.scalars(
                    select(PendingFileDeletion)
                    .where(
                        PendingFileDeletion.next_attempt_at <= now,
                        PendingFileDeletion.attempts < MAX_ATTEMPTS,
                    )
                    .order_by(PendingFileDeletion.next_attempt_at, PendingFileDeletion.id)
                    .limit(batch_size)
                    .with_for_update(skip_locked=True)
                )
            )
            if not rows:
                return removed
            done = await _process(session, store, rows, now)
            await session.commit()
            removed += done
            if done == 0:
                # Everything in this batch failed and moved into the future; stop (no spin).
                return removed
    return removed


async def delete_files_now(
    sessionmaker: async_sessionmaker[AsyncSession],
    store: FileStore,
    keys: Collection[str],
    now: datetime,
) -> int:
    """Best-effort removal of just-queued keys; failures stay queued with a backoff."""
    if not keys:
        return 0
    async with sessionmaker() as session:
        rows = list(
            await session.scalars(
                select(PendingFileDeletion)
                .where(PendingFileDeletion.storage_key.in_(list(keys)))
                .with_for_update(skip_locked=True)
            )
        )
        done = await _process(session, store, rows, now)
        await session.commit()
        return done
