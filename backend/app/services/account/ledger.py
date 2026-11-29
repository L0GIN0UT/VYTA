"""Append-only list of requested account deletions, kept outside the database.

A restored backup resurrects accounts that were deleted after it was taken; replaying this
ledger (`python -m app.cli reapply-deletions`) deletes them again. Lines hold a user id and a
timestamp only, never an e-mail or any content. The file is fsynced on every append.
"""

import asyncio
import json
import os
import sys
import uuid
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Literal

import structlog

if sys.platform != "win32":
    import fcntl

log = structlog.get_logger()

LEDGER_FILE = "ledger.jsonl"
# Readable by the backup service (another uid, read-only mount): the file holds user ids and
# timestamps only. Copies inside the backup volume are owner-only.
DIR_MODE = 0o755
FILE_MODE = 0o644

Event = Literal["requested", "cancelled"]
EVENTS: tuple[Event, ...] = ("requested", "cancelled")


@dataclass(frozen=True)
class LedgerEntry:
    event: Event
    user_id: uuid.UUID
    at: datetime


def ledger_path(directory: Path) -> Path:
    return directory / LEDGER_FILE


def _lock(fd: int) -> None:
    """Exclusive advisory lock so a prune (maintenance container) never races an append."""
    if sys.platform != "win32":  # the Windows dev setup has a single process
        fcntl.flock(fd, fcntl.LOCK_EX)


def _append_sync(path: Path, line: bytes) -> None:
    path.parent.mkdir(mode=DIR_MODE, parents=True, exist_ok=True)
    fd = os.open(path, os.O_WRONLY | os.O_APPEND | os.O_CREAT, FILE_MODE)
    try:
        _lock(fd)
        os.write(fd, line)
        os.fsync(fd)
    finally:
        os.close(fd)  # closing releases the lock


def _prune_sync(path: Path, cutoff: datetime) -> int:
    if not path.exists():
        return 0
    fd = os.open(path, os.O_RDWR)
    try:
        _lock(fd)
        with os.fdopen(os.dup(fd), "r+b") as handle:
            lines = handle.read().decode("utf-8").splitlines()
            kept = [line for line in lines if _keep(line, cutoff)]
            if len(kept) == len(lines):
                return 0
            handle.seek(0)
            handle.write(("".join(f"{line}" + chr(10) for line in kept)).encode())
            handle.truncate()
            handle.flush()
            os.fsync(handle.fileno())
        return len(lines) - len(kept)
    finally:
        os.close(fd)


def _keep(line: str, cutoff: datetime) -> bool:
    if not line.strip():
        return False
    try:
        return _parse(line).at >= cutoff
    except (ValueError, KeyError, TypeError):
        return True  # never drop what we cannot read


async def prune_ledger(path: Path, cutoff: datetime) -> int:
    """Drop entries older than `cutoff` (older than any backup that could be restored)."""
    return await asyncio.to_thread(_prune_sync, path, cutoff)


class DeletionLedger:
    def __init__(self, directory: Path) -> None:
        self._path = ledger_path(directory)

    async def append(self, event: Event, user_id: uuid.UUID, at: datetime) -> None:
        record = {"event": event, "user_id": str(user_id), "at": at.astimezone(UTC).isoformat()}
        line = (json.dumps(record, separators=(",", ":")) + "\n").encode()
        await asyncio.to_thread(_append_sync, self._path, line)


def _parse(line: str) -> LedgerEntry:
    raw = json.loads(line)
    event = raw["event"]
    if event not in EVENTS:
        raise ValueError("unknown ledger event")
    return LedgerEntry(
        event=event, user_id=uuid.UUID(raw["user_id"]), at=datetime.fromisoformat(raw["at"])
    )


def read_ledger(path: Path) -> list[LedgerEntry]:
    """All well-formed entries in file order; a torn or foreign line is skipped and logged."""
    if not path.exists():
        return []
    entries: list[LedgerEntry] = []
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
        if not line.strip():
            continue
        try:
            entries.append(_parse(line))
        except (ValueError, KeyError, TypeError):
            log.warning("ledger_line_skipped", line_number=number)
    return entries


def pending_deletions(entries: list[LedgerEntry]) -> list[uuid.UUID]:
    """Users whose last event is `requested`, in order of first request."""
    state: dict[uuid.UUID, Event] = {}
    for entry in entries:
        state[entry.user_id] = entry.event
    return [user_id for user_id, event in state.items() if event == "requested"]
