"""Wire models of the admin user-management API (docs/api/admin.md)."""

import uuid
from datetime import datetime
from typing import Literal

from pydantic import BaseModel


class AdminUserItem(BaseModel):
    id: uuid.UUID
    email: str
    role: Literal["user", "admin"]
    status: Literal["active", "disabled"]
    created_at: datetime


class AdminUserDetail(AdminUserItem):
    # Latest session start (login or refresh); no diary statistics by design.
    last_active_at: datetime | None
    active_sessions: int


class AdminUserPage(BaseModel):
    items: list[AdminUserItem]
    next_cursor: str | None
