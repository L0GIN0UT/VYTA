import uuid
from datetime import datetime

from sqlalchemy import CheckConstraint, DateTime, ForeignKey, Index, String, func
from sqlalchemy.dialects.postgresql import CITEXT, UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.core.ids import uuid7
from app.models.base import Base

EMAIL_TOKEN_KINDS = ("registration", "password_reset")


class EmailToken(Base):
    """Short-lived single-use token handed out after a correct e-mail code.

    It carries the proof of mailbox ownership from "verify" to "complete"/"reset". Only the
    SHA-256 of the token is stored (it has 256 bits of entropy, so a bare hash is enough).
    A registration token is bound to the e-mail and the invite; a reset token to the user.
    Single use is enforced by an atomic `UPDATE ... WHERE consumed_at IS NULL`.
    """

    __tablename__ = "email_tokens"
    __table_args__ = (
        CheckConstraint("kind IN ('registration', 'password_reset')", name="kind_known"),
        CheckConstraint(
            "(kind = 'registration') = (invite_id IS NOT NULL)", name="invite_iff_registration"
        ),
        CheckConstraint("(kind = 'password_reset') = (user_id IS NOT NULL)", name="user_iff_reset"),
        CheckConstraint("char_length(token_hash) = 64", name="token_hash_len"),
        CheckConstraint("expires_at > created_at", name="expires_after_created"),
        Index("ix_email_tokens_expires_at", "expires_at"),
    )

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid7)
    kind: Mapped[str] = mapped_column(String(20))
    token_hash: Mapped[str] = mapped_column(String(64), unique=True)
    email: Mapped[str] = mapped_column(CITEXT)
    user_id: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    invite_id: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("invites.id", ondelete="CASCADE"), index=True
    )
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    consumed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
