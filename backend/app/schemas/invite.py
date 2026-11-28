import uuid
from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class InviteCreate(BaseModel):
    model_config = ConfigDict(extra="forbid")

    expires_in_days: int = Field(default=7, ge=1, le=30)
    note: str | None = Field(default=None, max_length=100)


class InviteCreated(BaseModel):
    id: uuid.UUID
    code: str
    expires_at: datetime
    note: str | None


class InviteItem(BaseModel):
    id: uuid.UUID
    note: str | None
    created_at: datetime
    expires_at: datetime
    status: Literal["active", "used", "expired", "revoked"]
    used_by_email: str | None = None


class InvitePage(BaseModel):
    items: list[InviteItem]
    next_cursor: str | None
