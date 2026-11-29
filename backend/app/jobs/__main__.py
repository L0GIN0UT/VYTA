"""`python -m app.jobs run` - the maintenance service loop (one process, one tick per minute)."""

import argparse
import asyncio
import contextlib
import signal
from collections.abc import Sequence

import structlog

from app.core.clock import utc_now
from app.core.config import get_job_settings
from app.core.logging import configure_logging
from app.db.session import create_engine, create_sessionmaker
from app.jobs.definitions import JOBS
from app.jobs.runner import JobRunner
from app.services.file_deletions import FileStore, LocalFileStore

log = structlog.get_logger()

TICK_S = 60.0


async def serve(tick_s: float = TICK_S) -> None:
    settings = get_job_settings()
    configure_logging(settings.LOG_LEVEL)
    engine = create_engine(settings.DATABASE_URL, pool_size=3, max_overflow=2)
    stop = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGTERM, signal.SIGINT):
        # Not supported on Windows event loops; there Ctrl+C raises KeyboardInterrupt instead.
        with contextlib.suppress(NotImplementedError):
            loop.add_signal_handler(sig, stop.set)
    store: FileStore | None = (
        LocalFileStore(settings.FILE_STORAGE_DIR) if settings.FILE_STORAGE_DIR else None
    )
    runner = JobRunner(
        engine,
        create_sessionmaker(engine),
        settings,
        JOBS,
        clock=utc_now,
        file_store=store,
        stop=stop,
    )
    log.info("maintenance_started", jobs=[job.name for job in JOBS])
    try:
        while not stop.is_set():
            try:
                await runner.run_due()
            except Exception as exc:
                log.error("maintenance_tick_failed", error=type(exc).__name__)
            with contextlib.suppress(TimeoutError):
                await asyncio.wait_for(stop.wait(), timeout=tick_s)
    finally:
        await engine.dispose()
        log.info("maintenance_stopped")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m app.jobs")
    parser.add_subparsers(dest="command", required=True).add_parser("run")
    parser.parse_args(argv)
    asyncio.run(serve())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
