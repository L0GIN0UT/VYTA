"""POST /v1/sync/push: apply a batch of client ops idempotently.

One transaction per batch, serialized per user by the sequence counter lock. Every op runs in its
own savepoint, so a bad op is rejected on its own and never fails (or 500s) the batch. The result
of every op is journaled in `sync_ops`, so replaying an op_id returns the stored result unchanged.
"""

import hashlib
import json
import uuid
from datetime import datetime
from typing import Any

import structlog
from pydantic import ValidationError
from sqlalchemy import func, select
from sqlalchemy.exc import DBAPIError, OperationalError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import BatchInvalid, SyncUnavailable
from app.core.text import is_clean_text
from app.models import SyncOp
from app.schemas.sync import PullChange, PushOp, PushResponse, PushResult
from app.services.sync.errors import OpRejected
from app.services.sync.handlers import OpContext, apply_op
from app.services.sync.registry import REGISTRY, parse_entity_key, to_change
from app.services.sync.seq import lock_sync_state

log = structlog.get_logger()

VALIDATION_ERROR = "validation_error"
UNKNOWN_ENTITY = "unknown_entity"
# deadlock, serialization failure, lock timeout, statement timeout: safe for the client to retry
TRANSIENT_SQLSTATES = frozenset({"40001", "40P01", "55P03", "57014"})
UNIQUE_VIOLATION = "23505"
COLLISION_CONSTRAINTS = ("pk_foods", "pk_food_units")
CUSTOM_ERROR_TYPE = "sync_invalid"  # raised by our own validators; its message is a field name


def _canonical(value: Any) -> bytes:
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode()


def request_hash(op: PushOp) -> bytes:
    return hashlib.sha256(
        _canonical(
            {
                "entity": op.entity,
                "entity_id": op.entity_id,
                "op_type": op.op_type,
                "payload": op.payload,
            }
        )
    ).digest()


def _validation_detail(exc: ValidationError) -> str:
    """Field name of the first error. Never the input value or Pydantic's message text."""
    first = exc.errors(include_input=False, include_url=False)[0]
    if first["loc"]:
        return ".".join(str(part) for part in first["loc"])
    return str(first["msg"]) if first["type"] == CUSTOM_ERROR_TYPE else "payload"


def _db_attr(exc: DBAPIError, name: str) -> str | None:
    """Attribute of the driver error (asyncpg keeps the details on the wrapped cause)."""
    for candidate in (exc.orig, getattr(exc.orig, "__cause__", None)):
        value = getattr(candidate, name, None)
        if value:
            return str(value)
    return None


def _constraint_name(exc: DBAPIError) -> str:
    return _db_attr(exc, "constraint_name") or "constraint"


def _is_transient(exc: DBAPIError) -> bool:
    return _db_attr(exc, "sqlstate") in TRANSIENT_SQLSTATES


def _is_cross_user_id_collision(exc: DBAPIError) -> bool:
    """Two users inserted the same global food/unit id concurrently; the loser sees not_found."""
    return _db_attr(exc, "sqlstate") == UNIQUE_VIOLATION and (
        _constraint_name(exc) in COLLISION_CONSTRAINTS
        or any(name in str(exc.orig) for name in COLLISION_CONSTRAINTS)
    )


def _text_problem(op: PushOp) -> str | None:
    """Envelope strings must be storable: no control characters, no lone surrogates."""
    for name, value in (("entity", op.entity), ("entity_id", op.entity_id)):
        if not is_clean_text(value):
            return name
    return None


def _rejected(op_id: uuid.UUID, code: str, detail: str | None = None) -> PushResult:
    return PushResult(op_id=op_id, status="rejected", code=code, detail=detail)


class PushService:
    def __init__(
        self, session: AsyncSession, settings: Settings, user_id: uuid.UUID, now: datetime
    ) -> None:
        self._session = session
        self._settings = settings
        self._user_id = user_id
        self._now = now

    async def push(self, ops: list[PushOp]) -> PushResponse:
        if len(ops) > self._settings.SYNC_MAX_PUSH_OPS:
            raise BatchInvalid(f"at most {self._settings.SYNC_MAX_PUSH_OPS} ops per push")
        try:
            await self._set_timeouts()
            await lock_sync_state(self._session, self._user_id)
            results = [await self._process(op) for op in ops]
            await self._session.commit()
        except DBAPIError as exc:
            if _is_transient(exc):
                raise SyncUnavailable(self._settings.SYNC_RETRY_AFTER_S) from exc
            raise
        return PushResponse(results=results, server_time=int(self._now.timestamp() * 1000))

    async def _set_timeouts(self) -> None:
        """Transaction-local limits so a stuck writer cannot pin a pool connection."""
        s = self._settings
        await self._session.execute(
            select(
                func.set_config("lock_timeout", f"{s.SYNC_LOCK_TIMEOUT_MS}ms", True),
                func.set_config("statement_timeout", f"{s.SYNC_STATEMENT_TIMEOUT_MS}ms", True),
            )
        )

    async def _process(self, op: PushOp) -> PushResult:
        problem = _text_problem(op)
        if problem is not None:
            return _rejected(op.op_id, VALIDATION_ERROR, problem)
        try:
            payload_bytes = _canonical(op.payload)
        except UnicodeEncodeError:  # lone surrogate somewhere in the payload
            return _rejected(op.op_id, VALIDATION_ERROR, "payload")
        digest = request_hash(op)
        stored = await self._session.get(SyncOp, (self._user_id, op.op_id))
        if stored is not None:
            if stored.request_hash != digest:
                return _rejected(op.op_id, "op_id_reused")
            replayed = PushResult(op_id=op.op_id, **stored.result)
            if replayed.status in {"stale", "rejected"}:
                # Never a stored snapshot: the row may have moved on since.
                replayed.current = await self._current(op)
            return replayed

        result = await self._apply(op, payload_bytes)
        if result.status == "rejected" and result.current is None:
            # Let the client restore the server's version of the row it tried to change.
            result.current = await self._current(op)
        if result.code == UNKNOWN_ENTITY:
            # Not journaled: after a server upgrade that adds the entity, a replay must apply.
            return result
        await self._journal(op, digest, result)
        # Rows touched by this op are not needed again; drop them so a rolled-back savepoint can
        # never leave stale expired state behind for the next op.
        self._session.expunge_all()
        return result

    async def _journal(self, op: PushOp, digest: bytes, result: PushResult) -> None:
        """Record the result. Isolated in a savepoint: a failing insert must not abort the batch."""
        entry = SyncOp(
            user_id=self._user_id,
            op_id=op.op_id,
            entity=op.entity,
            entity_id=op.entity_id,
            request_hash=digest,
            result=result.model_dump(exclude={"op_id", "current"}, exclude_none=True),
        )
        try:
            async with self._session.begin_nested():
                self._session.add(entry)
                await self._session.flush()
        except DBAPIError as exc:
            if _is_transient(exc) or exc.connection_invalidated:
                raise
            # Not journaled: a replay is simply evaluated again.
            log.warning("sync_journal_failed", user_id=str(self._user_id), op_id=str(op.op_id))

    async def _apply(self, op: PushOp, payload_bytes: bytes) -> PushResult:
        spec = REGISTRY.get(op.entity)
        if spec is None:
            return _rejected(op.op_id, UNKNOWN_ENTITY)
        if op.op_type == "delete" and not spec.tombstones:
            return _rejected(op.op_id, VALIDATION_ERROR, "op_type")
        if len(payload_bytes) > self._settings.SYNC_MAX_OP_PAYLOAD_BYTES:
            return _rejected(op.op_id, VALIDATION_ERROR, "payload")
        try:
            payload = spec.payload.model_validate_json(payload_bytes)
        except ValidationError as exc:
            return _rejected(op.op_id, VALIDATION_ERROR, _validation_detail(exc))
        has_deleted_at = getattr(payload, "deleted_at", None) is not None
        if has_deleted_at != (op.op_type == "delete"):
            return _rejected(op.op_id, VALIDATION_ERROR, "deleted_at")
        entity_id = spec.payload_entity_id(payload)
        if op.entity_id != entity_id:
            return _rejected(op.op_id, "entity_id_mismatch")

        ctx = OpContext(
            user_id=self._user_id,
            op_id=op.op_id,
            now=self._now,
            skew_tolerance_ms=self._settings.SYNC_CLOCK_SKEW_TOLERANCE_MS,
        )
        try:
            async with self._session.begin_nested():
                outcome = await apply_op(self._session, spec, ctx, op.op_type, payload)
        except OpRejected as exc:
            return _rejected(op.op_id, exc.code, exc.detail)
        except DBAPIError as exc:
            if exc.connection_invalidated or _is_transient(exc):
                raise
            if _is_cross_user_id_collision(exc):
                return _rejected(op.op_id, "not_found")
            if isinstance(exc, OperationalError):
                raise
            log.warning("sync_op_db_rejected", user_id=str(self._user_id), op_id=str(op.op_id))
            return _rejected(op.op_id, VALIDATION_ERROR, _constraint_name(exc))
        current = to_change(spec, outcome.row) if outcome.row is not None else None
        return PushResult(
            op_id=op.op_id, status=outcome.status, updated_at=outcome.updated_at, current=current
        )

    async def _current(self, op: PushOp) -> PullChange | None:
        """The caller's own stored row for `op`'s target, or None.

        Looked up by the envelope `entity_id` (the payload may be invalid) and always scoped to
        the authenticated user: foods and units owned by anybody else never come back.
        """
        spec = REGISTRY.get(op.entity)
        key = parse_entity_key(spec, op.entity_id) if spec is not None else None
        if spec is None or key is None:
            return None
        identity = (self._user_id, key) if spec.per_user else key
        row = await self._session.get(spec.model, identity)
        if row is None or getattr(row, spec.owner_column) != self._user_id:
            return None
        return to_change(spec, row)
