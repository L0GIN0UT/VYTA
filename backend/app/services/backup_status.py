"""Mirror the backup service's status.json into `job_runs` ('backup', 'restore_verify').

The backup role is read-only on purpose, so it cannot write job_runs itself; the maintenance job
reads the file (mounted read-only) instead. The file holds timestamps, a status and a short error
stage name, never data.
"""

import asyncio
import json
from datetime import datetime
from pathlib import Path
from typing import Any

import structlog
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.models import JobRun

log = structlog.get_logger()

TRACKED = ("backup", "restore_verify")
STATUSES = {"ok", "error", "running"}
MAX_ERROR_LENGTH = 500


def _time(value: Any) -> datetime | None:
    return datetime.fromisoformat(value) if isinstance(value, str) else None


def _values(entry: dict[str, Any]) -> dict[str, Any] | None:
    status = entry.get("status")
    if status not in STATUSES:
        return None
    finished = _time(entry.get("finished_at"))
    error = entry.get("error")
    return {
        "last_status": status,
        "last_started_at": _time(entry.get("started_at")),
        "last_finished_at": finished,
        "last_success_at": _time(entry.get("last_success_at")),
        "last_error": str(error)[:MAX_ERROR_LENGTH] if error else None,
    }


async def read_oldest_set_at(path: Path) -> datetime | None:
    """Creation time of the oldest complete backup on disk, or None when unknown."""
    try:
        document = json.loads(await asyncio.to_thread(path.read_text, encoding="utf-8"))
    except (OSError, ValueError):
        return None
    value = document.get("oldest_set_at") if isinstance(document, dict) else None
    try:
        return _time(value)
    except ValueError:
        return None


async def sync_backup_status(sessionmaker: async_sessionmaker[AsyncSession], path: Path) -> int:
    """Returns how many job_runs rows were updated; a missing or torn file is not an error."""
    try:
        document = json.loads(await asyncio.to_thread(path.read_text, encoding="utf-8"))
    except FileNotFoundError:
        return 0
    except (ValueError, OSError):
        log.warning("backup_status_unreadable")
        return 0
    updated = 0
    async with sessionmaker() as session, session.begin():
        for name in TRACKED:
            entry = document.get(name) if isinstance(document, dict) else None
            values = _values(entry) if isinstance(entry, dict) else None
            if values is None:
                continue
            await session.execute(
                insert(JobRun)
                .values(name=name, **values)
                .on_conflict_do_update(index_elements=[JobRun.name], set_=values)
            )
            updated += 1
    return updated
