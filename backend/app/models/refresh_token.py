import uuid
from datetime import datetime

from sqlalchemy import CheckConstraint, DateTime, ForeignKey, Index, String, func, text
from sqlalchemy.dialects.postgresql import UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.core.ids import uuid7
from app.models.base import Base


class RefreshToken(Base):
    __tablename__ = "refresh_tokens"
    __table_args__ = (
        CheckConstraint(
            "replaced_by IS NULL OR revoked_at IS NOT NULL", name="replaced_requires_revoked"
        ),
        CheckConstraint("expires_at > created_at", name="expires_after_created"),
        CheckConstraint("char_length(token_hash) = 64", name="token_hash_len"),
        # A token can be the successor of at most one token (no forked rotation chains). Partial,
        # so it also serves as the FK index for replaced_by.
        Index(
            "uq_refresh_tokens_replaced_by",
            "replaced_by",
            unique=True,
            postgresql_where=text("replaced_by IS NOT NULL"),
        ),
    )

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid7)
    # CASCADE: deleting an account deletes its tokens (see the lock-order note in
    # docs/architecture.md section 8 for the future DELETE /v1/me).
    user_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    # SHA-256 hex of the opaque token; the token itself is never stored.
    token_hash: Mapped[str] = mapped_column(String(64), unique=True)
    family_id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    replaced_by: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("refresh_tokens.id", ondelete="SET NULL")
    )
