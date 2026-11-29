"""GET /v1/sync/pull: changes after an opaque cursor, ordered by the per-user `server_seq`.

Read in one REPEATABLE READ, READ ONLY snapshot so the per-table queries agree with each other.
Combined with the writer lock in seq.py, rows become visible in sequence order: a cursor never
skips a change that commits later.

Cursors carry the server's sync epoch (`server_state.sync_epoch`, bumped after a database
restore). A cursor from another epoch is answered with 409 cursor_reset (reason epoch_changed)
even when its seq happens to be valid, because the restored history may differ.
"""

import base64
import binascii
import json
import uuid
from dataclasses import dataclass
from typing import Any

from pydantic import BaseModel, ConfigDict, StrictInt, ValidationError
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import CursorReset, InvalidCursor
from app.schemas.sync import PullResponse
from app.services.sync.epoch import current_epoch
from app.services.sync.registry import SPECS, EntitySpec, to_change
from app.services.sync.seq import current_seq

CURSOR_VERSION = 2
# Cursors issued before epochs existed (v1) belong to the first epoch.
LEGACY_CURSOR_EPOCH = 1


class _Cursor(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)

    v: StrictInt
    seq: StrictInt


class _CursorV2(_Cursor):
    e: StrictInt


@dataclass(frozen=True)
class CursorPosition:
    seq: int
    epoch: int | None  # None: no cursor given, any epoch is fine


def encode_cursor(seq: int, epoch: int) -> str:
    raw = json.dumps({"v": CURSOR_VERSION, "seq": seq, "e": epoch}, separators=(",", ":")).encode()
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


def decode_cursor(cursor: str | None) -> CursorPosition:
    """Position a cursor points at (seq 0 = from the start). Raises InvalidCursor."""
    if cursor is None:
        return CursorPosition(seq=0, epoch=None)
    try:
        padded = cursor + "=" * (-len(cursor) % 4)
        raw = base64.b64decode(padded, altchars=b"-_", validate=True)
        head = json.loads(raw)
        v = head.get("v") if isinstance(head, dict) else None
        if v == 1:
            parsed: _Cursor = _Cursor.model_validate_json(raw)
            position = CursorPosition(parsed.seq, LEGACY_CURSOR_EPOCH)
        elif v == CURSOR_VERSION:
            parsed_v2 = _CursorV2.model_validate_json(raw)
            position = CursorPosition(parsed_v2.seq, parsed_v2.e)
        else:
            raise InvalidCursor
    except (binascii.Error, ValueError, ValidationError, RecursionError) as exc:
        raise InvalidCursor from exc
    if position.seq < 0 or (position.epoch is not None and position.epoch < 1):
        raise InvalidCursor
    return position


async def _rows_after(
    session: AsyncSession, spec: EntitySpec, user_id: uuid.UUID, seq: int, limit: int
) -> list[tuple[int, EntitySpec, Any]]:
    model = spec.model
    stmt = (
        select(model)
        .where(getattr(model, spec.owner_column) == user_id, model.server_seq > seq)
        .order_by(model.server_seq)
        .limit(limit)
    )
    return [(row.server_seq, spec, row) for row in (await session.scalars(stmt)).all()]


async def pull_changes(
    session: AsyncSession, user_id: uuid.UUID, cursor: str | None, limit: int
) -> PullResponse:
    """`session` is the request's session; its auth transaction is ended and reused, so a pull
    holds exactly one pool connection."""
    position = decode_cursor(cursor)
    after = position.seq
    await session.rollback()  # callers must not use ORM objects loaded before this point
    await session.connection(
        execution_options={"isolation_level": "REPEATABLE READ", "postgresql_readonly": True}
    )
    epoch = await current_epoch(session)
    if position.epoch is not None and position.epoch != epoch:
        raise CursorReset("epoch_changed")
    if after > await current_seq(session, user_id):
        raise CursorReset("ahead")
    found: list[tuple[int, EntitySpec, Any]] = []
    for spec in SPECS:
        found.extend(await _rows_after(session, spec, user_id, after, limit + 1))
    # server_seq is unique per user across all tables, so ordering by it is total.
    found.sort(key=lambda item: item[0])
    page = found[:limit]
    changes = [to_change(spec, row) for _, spec, row in page]
    next_seq = page[-1][0] if page else after
    return PullResponse(
        changes=changes, next_cursor=encode_cursor(next_seq, epoch), has_more=len(found) > limit
    )
