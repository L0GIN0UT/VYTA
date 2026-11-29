"""The maintenance jobs. Each returns how many rows/files it handled; batches are short so a
stop request (SIGTERM) is honoured between them and no transaction stays open for long."""

from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Any

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.config import JobSettings
from app.services.account.ledger import ledger_path, prune_ledger
from app.services.backup_status import read_oldest_set_at, sync_backup_status
from app.services.file_deletions import FileStore, drain_file_deletions
from app.services.sync.purge import purge_sync_ops_batch

BATCH_SIZE = 1000
DAILY = timedelta(days=1)
DRAIN_INTERVAL = timedelta(minutes=10)
BACKUP_STATUS_INTERVAL = timedelta(minutes=10)
# After a failure a job is tried again sooner than its normal interval.
ERROR_RETRY = timedelta(minutes=15)
EMAIL_CODE_RETENTION = timedelta(days=7)
EMAIL_TOKEN_RETENTION = timedelta(days=1)
# Ledger lines are needed for as long as a backup older than the line can be restored.
LEDGER_SLACK_DAYS = 2


@dataclass(frozen=True)
class JobContext:
    sessionmaker: async_sessionmaker[AsyncSession]
    settings: JobSettings
    now: datetime
    stopping: Callable[[], bool]
    file_store: FileStore | None


@dataclass(frozen=True)
class Job:
    name: str
    interval: timedelta
    run: Callable[[JobContext], Awaitable[int]]


async def delete_in_batches(
    ctx: JobContext, table: str, condition: str, params: dict[str, Any]
) -> int:
    """Delete rows matching a constant SQL condition, BATCH_SIZE at a time (own transaction each).

    `table` and `condition` are code constants, never user input; values go through `params`.
    """
    sql = text(
        f"DELETE FROM {table} WHERE ctid IN "  # noqa: S608
        f"(SELECT ctid FROM {table} WHERE {condition} LIMIT :batch_size)"
    )
    total = 0
    while not ctx.stopping():
        async with ctx.sessionmaker() as session, session.begin():
            result = await session.execute(sql, {**params, "batch_size": BATCH_SIZE})
            removed = int(result.rowcount)  # type: ignore[attr-defined]
        total += removed
        if removed < BATCH_SIZE:
            break
    return total


async def purge_sync_ops(ctx: JobContext) -> int:
    cutoff = ctx.now - timedelta(days=ctx.settings.SYNC_OPS_RETENTION_DAYS)
    total = 0
    while not ctx.stopping():
        async with ctx.sessionmaker() as session, session.begin():
            removed = await purge_sync_ops_batch(session, cutoff, BATCH_SIZE)
        total += removed
        if removed < BATCH_SIZE:
            break
    return total


async def barcode_lookups_cleanup(ctx: JobContext) -> int:
    # `found` rows keep their link to the cached food; only negative/draft outcomes age out.
    cutoff = ctx.now - timedelta(days=ctx.settings.BARCODE_LOOKUP_RETENTION_DAYS)
    return await delete_in_batches(
        ctx, "barcode_lookups", "outcome <> 'found' AND fetched_at < :cutoff", {"cutoff": cutoff}
    )


async def refresh_tokens_cleanup(ctx: JobContext) -> int:
    # Only expired tokens (plus a grace): revoked-but-unexpired ones stay, they are what makes
    # reuse of a stolen token detectable.
    cutoff = ctx.now - timedelta(days=ctx.settings.REFRESH_TOKEN_PURGE_GRACE_DAYS)
    return await delete_in_batches(
        ctx, "refresh_tokens", "expires_at < :cutoff", {"cutoff": cutoff}
    )


async def email_codes_cleanup(ctx: JobContext) -> int:
    # By created_at, never expires_at: the daily issue cap and the failure lockout count rows
    # of the last 24 h, expired or not.
    cutoff = ctx.now - EMAIL_CODE_RETENTION
    return await delete_in_batches(ctx, "email_codes", "created_at < :cutoff", {"cutoff": cutoff})


async def email_tokens_cleanup(ctx: JobContext) -> int:
    cutoff = ctx.now - EMAIL_TOKEN_RETENTION
    return await delete_in_batches(ctx, "email_tokens", "expires_at < :cutoff", {"cutoff": cutoff})


async def file_deletions_drain(ctx: JobContext) -> int:
    if ctx.file_store is None:
        return 0
    return await drain_file_deletions(
        ctx.sessionmaker, ctx.file_store, ctx.now, stopping=ctx.stopping
    )


async def deletion_ledger_prune(ctx: JobContext) -> int:
    s = ctx.settings
    # A line is needed for as long as a backup older than it can be restored, so never prune
    # lines newer than the oldest backup actually on disk. Unknown -> prune nothing.
    if s.BACKUP_STATUS_FILE is None:
        return 0
    oldest_set_at = await read_oldest_set_at(s.BACKUP_STATUS_FILE)
    if oldest_set_at is None:
        return 0
    slack = timedelta(days=s.BACKUP_RETENTION_DAYS + LEDGER_SLACK_DAYS)
    cutoff = min(oldest_set_at, ctx.now - slack)
    return await prune_ledger(ledger_path(s.ACCOUNT_DELETION_LEDGER_DIR), cutoff)


async def backup_status_sync(ctx: JobContext) -> int:
    path = ctx.settings.BACKUP_STATUS_FILE
    if path is None:
        return 0
    return await sync_backup_status(ctx.sessionmaker, path)


JOBS: tuple[Job, ...] = (
    Job("purge_sync_ops", DAILY, purge_sync_ops),
    Job("barcode_lookups_cleanup", DAILY, barcode_lookups_cleanup),
    Job("refresh_tokens_cleanup", DAILY, refresh_tokens_cleanup),
    Job("email_codes_cleanup", DAILY, email_codes_cleanup),
    Job("email_tokens_cleanup", DAILY, email_tokens_cleanup),
    Job("file_deletions_drain", DRAIN_INTERVAL, file_deletions_drain),
    Job("deletion_ledger_prune", DAILY, deletion_ledger_prune),
    Job("backup_status_sync", BACKUP_STATUS_INTERVAL, backup_status_sync),
)
