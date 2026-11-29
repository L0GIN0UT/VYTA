"""Request/response envelopes of /v1/sync/push and /v1/sync/pull."""

import uuid
from typing import Annotated, Any, Literal

from pydantic import BaseModel, ConfigDict, Field

from app.schemas.sync_payloads import Uid

MAX_ENTITY_LENGTH = 32
MAX_ENTITY_ID_LENGTH = 64

OpType = Literal["upsert", "delete"]
ResultStatus = Literal["applied", "stale", "rejected"]


class PushOp(BaseModel):
    """One outbox operation. The payload stays an opaque object here: it is validated per
    entity, per op, so a single bad op is rejected without failing the whole batch."""

    model_config = ConfigDict(extra="ignore")

    op_id: Uid
    entity: Annotated[str, Field(min_length=1, max_length=MAX_ENTITY_LENGTH)]
    entity_id: Annotated[str, Field(min_length=1, max_length=MAX_ENTITY_ID_LENGTH)]
    op_type: OpType
    payload: dict[str, Any]


class PushRequest(BaseModel):
    model_config = ConfigDict(extra="ignore")

    # The upper bound (SYNC_MAX_PUSH_OPS) is a setting, enforced in the service.
    ops: Annotated[list[PushOp], Field(min_length=1)]


class PullChange(BaseModel):
    entity: str
    entity_id: str
    op_id: uuid.UUID
    data: dict[str, Any]


class PushResult(BaseModel):
    op_id: uuid.UUID
    status: ResultStatus
    updated_at: int | None = None
    code: str | None = None
    detail: str | None = None
    # Only for `stale`: the row that won, so the client can apply it without waiting for a pull.
    current: PullChange | None = None


class PushResponse(BaseModel):
    results: list[PushResult]
    server_time: int


class PullResponse(BaseModel):
    changes: list[PullChange]
    next_cursor: str
    has_more: bool
