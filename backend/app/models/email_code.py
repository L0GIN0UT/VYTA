import uuid
from datetime import datetime

from sqlalchemy import (
    CheckConstraint,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    SmallInteger,
    String,
    func,
    text,
)
from sqlalchemy.dialects.postgresql import CITEXT, UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.core.ids import uuid7
from app.models.base import Base

EMAIL_CODE_PURPOSES = ("register", "password_reset", "password_change")


class EmailCode(Base):
    """One-time code sent by e-mail (or issued by an admin) for registration, password reset
    or password change.

    `code_hash` is HMAC-SHA256(server pepper, purpose|email|code): a short numeric code is
    brute-forceable against a bare hash, so the pepper (env, never in the DB) is required.
    Guessing is bounded by `attempts` / `max_attempts`.

    Issuance rules (for the services that write this table):
    - lock the existing active (purpose, email) row FOR UPDATE and revoke it in the same
      transaction before inserting the new one; map the partial-unique violation of a racing
      issuer to the uniform response, never a 500;
    - for 'password_reset' / 'password_change' the e-mail is taken from `users.email` under
      `lock_user_for_credential_change` (tokens first, then the user row), never from the
      request;
    - set `created_at` from the injected clock.
    """

    __tablename__ = "email_codes"
    __table_args__ = (
        CheckConstraint(
            "purpose IN ('register', 'password_reset', 'password_change')", name="purpose_known"
        ),
        # Registration happens before the user exists; every other purpose targets a user.
        CheckConstraint("(purpose = 'register') = (user_id IS NULL)", name="user_iff_not_register"),
        CheckConstraint("invite_id IS NULL OR purpose = 'register'", name="invite_only_register"),
        CheckConstraint("char_length(code_hash) = 64", name="code_hash_len"),
        CheckConstraint("attempts >= 0", name="attempts_non_negative"),
        CheckConstraint("max_attempts > 0", name="max_attempts_positive"),
        CheckConstraint("attempts <= max_attempts", name="attempts_within_max"),
        CheckConstraint(
            "failed_attempts >= 0 AND failed_attempts <= attempts", name="failed_within_attempts"
        ),
        CheckConstraint("expires_at > created_at", name="expires_after_created"),
        CheckConstraint(
            "NOT (consumed_at IS NOT NULL AND revoked_at IS NOT NULL)",
            name="consumed_xor_revoked",
        ),
        # One active code per purpose and e-mail (issuing a new one revokes the previous first).
        Index(
            "uq_email_codes_active_purpose_email",
            "purpose",
            "email",
            unique=True,
            postgresql_where=text("consumed_at IS NULL AND revoked_at IS NULL"),
        ),
        Index("ix_email_codes_expires_at", "expires_at"),
        # Daily cap and failure lock sum over one address's recent rows.
        Index("ix_email_codes_email_created_at", "email", "created_at"),
    )

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid7)
    purpose: Mapped[str] = mapped_column(String(20))
    email: Mapped[str] = mapped_column(CITEXT)
    # CASCADE: deleting the account deletes its pending codes. NULL only for 'register'.
    user_id: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), index=True
    )
    code_hash: Mapped[str] = mapped_column(String(64))
    attempts: Mapped[int] = mapped_column(Integer, server_default=text("0"))
    max_attempts: Mapped[int] = mapped_column(SmallInteger, server_default=text("5"))
    # SET NULL: removing the issuing admin must not remove or resurrect the audit trail.
    created_by: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("users.id", ondelete="SET NULL"), index=True
    )
    # Only for 'register': the invite this code was requested with. Verification and completion
    # re-validate it under a row lock, and it is consumed only when the account is created.
    invite_id: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("invites.id", ondelete="CASCADE"), index=True
    )
    # WRONG guesses only (`attempts` also counts the correct one): they drive the per-address
    # temporary lock, so a legitimate success never moves a user closer to a lock.
    failed_attempts: Mapped[int] = mapped_column(Integer, server_default=text("0"))
    last_failed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    # Issuers set created_at from the injected clock (the DB default is only for raw inserts).
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    consumed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
