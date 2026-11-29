"""Apply one validated op to its table: LWW, delete-wins tombstones, clock clamping (D2).

Rules (docs/architecture.md section 6, ADR-0004):
- Missing row: insert (a `delete` inserts a tombstone).
- Stored tombstone (not a favorite): every op is `stale`; tombstones are sticky.
- `delete` on a live row always wins and keeps the stored content; the tombstone time is
  max(incoming, stored.updated_at) with updated_at == deleted_at.
- `upsert` applies iff (updated_at, op_id) is greater than the stored (updated_at, last_op_id),
  so the winner is the same whatever order the ops arrive in.
- Favorites are plain LWW in both directions and revivable.
"""

import uuid
from dataclasses import dataclass
from datetime import datetime
from typing import Any, Literal

import structlog
from sqlalchemy.ext.asyncio import AsyncSession

from app.services.sync.registry import EntitySpec
from app.services.sync.seq import allocate_seq

log = structlog.get_logger()

Status = Literal["applied", "stale"]


@dataclass(frozen=True)
class OpContext:
    user_id: uuid.UUID
    op_id: uuid.UUID
    now: datetime
    skew_tolerance_ms: int

    @property
    def now_ms(self) -> int:
        return int(self.now.timestamp() * 1000)


@dataclass(frozen=True)
class Outcome:
    status: Status
    updated_at: int
    row: Any | None = None  # the winning row, set for `stale`


def effective_time(payload: Any, op_type: str, ctx: OpContext) -> int:
    """The op's LWW time: tombstones use max(updated_at, deleted_at); future values are clamped."""
    at: int = payload.updated_at
    deleted_at: int | None = getattr(payload, "deleted_at", None)
    if op_type == "delete" and deleted_at is not None:
        at = max(at, deleted_at)
    if at > ctx.now_ms + ctx.skew_tolerance_ms:
        # Ids and numbers only: never log payload content.
        log.warning(
            "sync_clock_clamped",
            user_id=str(ctx.user_id),
            op_id=str(ctx.op_id),
            skew_ms=at - ctx.now_ms,
        )
        return ctx.now_ms
    return at


async def load_row(
    session: AsyncSession, spec: EntitySpec, user_id: uuid.UUID, payload: Any
) -> Any | None:
    key = spec.key(payload)
    identity = (user_id, *key) if spec.per_user else key[0]
    return await session.get(spec.model, identity)


def _is_newer(at: int, ctx: OpContext, row: Any) -> bool:
    return (at, ctx.op_id) > (row.updated_at, row.last_op_id)


async def _write(
    session: AsyncSession,
    spec: EntitySpec,
    ctx: OpContext,
    row: Any | None,
    values: dict[str, Any],
    *,
    at: int,
    deleted: bool,
    created_at: int | None,
) -> Outcome:
    attrs: dict[str, Any] = {
        **values,
        "updated_at": at,
        "server_seq": await allocate_seq(session, ctx.user_id),
        "last_op_id": ctx.op_id,
        "server_updated_at": ctx.now,
    }
    if spec.tombstones:
        attrs["deleted_at"] = at if deleted else None
    if row is None:
        if spec.per_user:
            attrs["user_id"] = ctx.user_id
        if created_at is not None:
            attrs["created_at"] = created_at
        session.add(spec.model(**attrs))
    else:
        for column, value in attrs.items():
            setattr(row, column, value)
    await session.flush()
    return Outcome("applied", at)


async def apply_op(
    session: AsyncSession, spec: EntitySpec, ctx: OpContext, op_type: str, payload: Any
) -> Outcome:
    """Apply `payload` for `ctx.user_id`. May raise OpRejected; the caller holds a savepoint."""
    at = effective_time(payload, op_type, ctx)
    row = await load_row(session, spec, ctx.user_id, payload)
    if spec.authorize is not None:
        await spec.authorize(session, ctx.user_id, row, payload)
    values = spec.values(payload)
    if spec.extras is not None:
        values = {**values, **spec.extras(ctx.user_id, row, values)}
    deleting = op_type == "delete"
    created_at = min(payload.created_at, at) if spec.has_created_at else None

    if row is None:
        return await _write(
            session, spec, ctx, None, values, at=at, deleted=deleting, created_at=created_at
        )
    if spec.revivable:
        if not _is_newer(at, ctx, row):
            return Outcome("stale", row.updated_at, row)
    elif spec.tombstones and row.deleted_at is not None:
        return Outcome("stale", row.updated_at, row)
    elif deleting:
        # Delete-wins: keep the stored content, never move the tombstone before the live row.
        at = max(at, row.updated_at)
        values = {}
    elif not _is_newer(at, ctx, row):
        return Outcome("stale", row.updated_at, row)
    return await _write(session, spec, ctx, row, values, at=at, deleted=deleting, created_at=None)
