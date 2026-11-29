"""Operational tables: server-wide state, background job bookkeeping, deferred file deletions."""

import uuid
from datetime import datetime

from sqlalchemy import (
    BigInteger,
    CheckConstraint,
    DateTime,
    Index,
    Integer,
    SmallInteger,
    String,
    Text,
    func,
    text,
)
from sqlalchemy.dialects.postgresql import UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.core.ids import uuid7
from app.models.base import Base


class ServerState(Base):
    """Single-row table; `sync_epoch` is bumped after a restore so old pull cursors reset."""

    __tablename__ = "server_state"
    __table_args__ = (
        CheckConstraint("id = 1", name="single_row"),
        CheckConstraint("sync_epoch >= 1", name="epoch_positive"),
    )

    id: Mapped[int] = mapped_column(SmallInteger, primary_key=True, autoincrement=False)
    sync_epoch: Mapped[int] = mapped_column(BigInteger)


class JobRun(Base):
    """Last run of a named background job. Holds no user data; errors are class names only."""

    __tablename__ = "job_runs"
    __table_args__ = (
        CheckConstraint("last_status IN ('ok', 'error', 'running')", name="status_known"),
    )

    name: Mapped[str] = mapped_column(Text, primary_key=True)
    last_started_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    last_finished_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    last_success_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    last_status: Mapped[str | None] = mapped_column(String(16))
    last_error: Mapped[str | None] = mapped_column(String(500))
    last_rows: Mapped[int | None] = mapped_column(BigInteger)


class PendingFileDeletion(Base):
    """Stored file queued for removal in the same transaction that dropped its owner row."""

    __tablename__ = "pending_file_deletions"
    __table_args__ = (
        Index("ix_pending_file_deletions_next_attempt_at", "next_attempt_at"),
        CheckConstraint("attempts >= 0", name="attempts_non_negative"),
        CheckConstraint("char_length(reason) > 0", name="reason_not_empty"),
    )

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid7)
    storage_key: Mapped[str] = mapped_column(Text, unique=True)
    reason: Mapped[str] = mapped_column(String(50))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    attempts: Mapped[int] = mapped_column(Integer, server_default=text("0"))
    next_attempt_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), server_default=func.now()
    )
    last_error: Mapped[str | None] = mapped_column(String(500))
