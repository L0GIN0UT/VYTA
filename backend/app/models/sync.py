import uuid
from datetime import datetime
from typing import Any

from sqlalchemy import (
    BigInteger,
    CheckConstraint,
    DateTime,
    ForeignKey,
    Index,
    LargeBinary,
    String,
    UniqueConstraint,
    func,
)
from sqlalchemy.dialects.postgresql import JSONB, UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base


class SyncedColumns:
    """Columns every synced row carries.

    `updated_at` is the client's (clamped) epoch-ms LWW clock; `server_seq` is the per-user change
    counter that pull pages by (see app/services/sync/seq.py); `last_op_id` is the winning op.
    """

    server_seq: Mapped[int] = mapped_column(BigInteger)
    last_op_id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True))
    updated_at: Mapped[int] = mapped_column(BigInteger)
    server_updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), server_default=func.now()
    )


def user_fk() -> Mapped[uuid.UUID]:
    """Owner column; first part of every per-user composite primary key."""
    return mapped_column(
        UUID(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), primary_key=True
    )


def synced_table_args(*extra: Any) -> tuple[Any, ...]:
    """Constraints shared by all per-user synced tables, plus the table's own."""
    return (
        CheckConstraint("updated_at >= 0", name="updated_at_nonneg"),
        CheckConstraint("server_seq > 0", name="server_seq_positive"),
        UniqueConstraint("user_id", "server_seq"),
        *extra,
    )


class UserSyncState(Base):
    __tablename__ = "user_sync_state"
    __table_args__ = (CheckConstraint("last_seq >= 0", name="last_seq_nonneg"),)

    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), primary_key=True
    )
    last_seq: Mapped[int] = mapped_column(BigInteger, default=0, server_default="0")


class SyncOp(Base):
    """Journal of processed ops: replaying an op_id returns the stored result."""

    __tablename__ = "sync_ops"
    __table_args__ = (
        CheckConstraint("octet_length(request_hash) = 32", name="request_hash_len"),
        Index("ix_sync_ops_received_at", "received_at"),
    )

    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), primary_key=True
    )
    op_id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True)
    entity: Mapped[str] = mapped_column(String(32))
    entity_id: Mapped[str] = mapped_column(String(64))
    request_hash: Mapped[bytes] = mapped_column(LargeBinary)
    result: Mapped[dict[str, Any]] = mapped_column(JSONB)
    received_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), server_default=func.now()
    )
