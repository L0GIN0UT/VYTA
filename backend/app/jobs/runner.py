"""Runs the maintenance jobs (docs/adr/0011-background-jobs-and-backups.md).

Per job a session-level `pg_try_advisory_lock` on a dedicated connection makes sure only one
process runs it at a time (two maintenance containers, a manual run). The outcome of the last run
is stored in `job_runs`: timestamps, a row count and, on failure, the exception class name only
(never a message: it could carry user data).
"""

import asyncio
from collections.abc import Sequence
from dataclasses import dataclass
from datetime import datetime

import structlog
from sqlalchemy import text
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncEngine, AsyncSession, async_sessionmaker

from app.core.clock import Clock
from app.core.config import JobSettings
from app.jobs.definitions import ERROR_RETRY, Job, JobContext
from app.models import JobRun
from app.services.file_deletions import FileStore

log = structlog.get_logger()

MAX_ERROR_LENGTH = 500
TRY_LOCK = text("SELECT pg_try_advisory_lock(hashtext('job:' || :name))")
UNLOCK = text("SELECT pg_advisory_unlock(hashtext('job:' || :name))")


@dataclass(frozen=True)
class JobOutcome:
    name: str
    ok: bool
    rows: int


class JobRunner:
    def __init__(
        self,
        engine: AsyncEngine,
        sessionmaker: async_sessionmaker[AsyncSession],
        settings: JobSettings,
        jobs: Sequence[Job],
        *,
        clock: Clock,
        file_store: FileStore | None,
        stop: asyncio.Event | None = None,
    ) -> None:
        self._engine = engine
        self._sessionmaker = sessionmaker
        self._settings = settings
        self._jobs = jobs
        self._clock = clock
        self._file_store = file_store
        self._stop = stop or asyncio.Event()

    async def run_due(self) -> list[JobOutcome]:
        """One pass over all jobs; returns what actually ran."""
        outcomes: list[JobOutcome] = []
        for job in self._jobs:
            if self._stop.is_set():
                break
            outcome = await self.run_job(job)
            if outcome is not None:
                outcomes.append(outcome)
        return outcomes

    async def run_job(self, job: Job, *, force: bool = False) -> JobOutcome | None:
        """None if the job is not due or another process holds its lock."""
        async with self._engine.connect() as lock_conn:
            # AUTOCOMMIT: no transaction stays open on this connection while the job runs
            # (the session-level advisory lock does not need one).
            await lock_conn.execution_options(isolation_level="AUTOCOMMIT")
            if not (await lock_conn.execute(TRY_LOCK, {"name": job.name})).scalar_one():
                return None
            try:
                if not force and not await self._is_due(job):
                    return None
                return await self._execute(job)
            finally:
                await lock_conn.execute(UNLOCK, {"name": job.name})

    async def _is_due(self, job: Job) -> bool:
        async with self._sessionmaker() as session:
            row = await session.get(JobRun, job.name)
        if row is None or row.last_started_at is None:
            return True
        interval = ERROR_RETRY if row.last_status == "error" else job.interval
        return bool(self._clock() >= row.last_started_at + min(interval, job.interval))

    async def _execute(self, job: Job) -> JobOutcome:
        started = self._clock()
        await self._record(job.name, started_at=started, status="running")
        ctx = JobContext(
            self._sessionmaker, self._settings, started, self._stop.is_set, self._file_store
        )
        try:
            rows = await job.run(ctx)
        except Exception as exc:
            log.error("job_failed", job=job.name, error=type(exc).__name__)
            await self._record(
                job.name,
                finished_at=self._clock(),
                status="error",
                error=type(exc).__name__[:MAX_ERROR_LENGTH],
            )
            return JobOutcome(job.name, ok=False, rows=0)
        await self._record(job.name, finished_at=self._clock(), status="ok", rows=rows)
        log.info("job_done", job=job.name, rows=rows)
        return JobOutcome(job.name, ok=True, rows=rows)

    async def _record(
        self,
        name: str,
        *,
        status: str,
        started_at: datetime | None = None,
        finished_at: datetime | None = None,
        rows: int | None = None,
        error: str | None = None,
    ) -> None:
        values: dict[str, object] = {"last_status": status}
        if started_at is not None:
            values["last_started_at"] = started_at
        if finished_at is not None:
            values["last_finished_at"] = finished_at
            if status == "ok":
                values["last_success_at"] = finished_at
                values["last_rows"] = rows
                values["last_error"] = None
            else:
                values["last_error"] = error
        async with self._sessionmaker() as session, session.begin():
            await session.execute(
                insert(JobRun)
                .values(name=name, **values)
                .on_conflict_do_update(index_elements=[JobRun.name], set_=values)
            )
