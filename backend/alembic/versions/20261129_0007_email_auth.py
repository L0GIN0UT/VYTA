"""email auth: invite binding and attempt tracking on email_codes, email_tokens

Additive only. email_codes gains invite_id (register codes are bound to the invite they were
requested with), failed_attempts / last_failed_at (per-address temporary lock, wrong guesses
only) and an (email, created_at) index for the daily cap. email_tokens holds the
single-use registration / password-reset tokens issued after a correct code. Downgrade drops
the new table and columns (destructive for outstanding tokens only; codes themselves stay).

Revision ID: 0007
Revises: 0006
Create Date: 2026-11-29
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0007"
down_revision: str | None = "0006"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column("email_codes", sa.Column("invite_id", sa.UUID(), nullable=True))
    op.add_column(
        "email_codes",
        sa.Column("failed_attempts", sa.Integer(), server_default=sa.text("0"), nullable=False),
    )
    op.add_column(
        "email_codes", sa.Column("last_failed_at", sa.DateTime(timezone=True), nullable=True)
    )
    op.create_check_constraint(
        op.f("ck_email_codes_failed_within_attempts"),
        "email_codes",
        "failed_attempts >= 0 AND failed_attempts <= attempts",
    )
    op.create_index(
        "ix_email_codes_email_created_at", "email_codes", ["email", "created_at"], unique=False
    )
    op.create_foreign_key(
        op.f("fk_email_codes_invite_id_invites"),
        "email_codes",
        "invites",
        ["invite_id"],
        ["id"],
        ondelete="CASCADE",
    )
    op.create_index(op.f("ix_email_codes_invite_id"), "email_codes", ["invite_id"], unique=False)
    op.create_check_constraint(
        op.f("ck_email_codes_invite_only_register"),
        "email_codes",
        "invite_id IS NULL OR purpose = 'register'",
    )

    op.create_table(
        "email_tokens",
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("kind", sa.String(length=20), nullable=False),
        sa.Column("token_hash", sa.String(length=64), nullable=False),
        sa.Column("email", postgresql.CITEXT(), nullable=False),
        sa.Column("user_id", sa.UUID(), nullable=True),
        sa.Column("invite_id", sa.UUID(), nullable=True),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("consumed_at", sa.DateTime(timezone=True), nullable=True),
        sa.CheckConstraint(
            "kind IN ('registration', 'password_reset')", name=op.f("ck_email_tokens_kind_known")
        ),
        sa.CheckConstraint(
            "(kind = 'registration') = (invite_id IS NOT NULL)",
            name=op.f("ck_email_tokens_invite_iff_registration"),
        ),
        sa.CheckConstraint(
            "(kind = 'password_reset') = (user_id IS NOT NULL)",
            name=op.f("ck_email_tokens_user_iff_reset"),
        ),
        sa.CheckConstraint(
            "char_length(token_hash) = 64", name=op.f("ck_email_tokens_token_hash_len")
        ),
        sa.CheckConstraint(
            "expires_at > created_at", name=op.f("ck_email_tokens_expires_after_created")
        ),
        sa.ForeignKeyConstraint(
            ["invite_id"],
            ["invites.id"],
            name=op.f("fk_email_tokens_invite_id_invites"),
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_email_tokens_user_id_users"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_email_tokens")),
        sa.UniqueConstraint("token_hash", name=op.f("uq_email_tokens_token_hash")),
    )
    op.create_index(op.f("ix_email_tokens_invite_id"), "email_tokens", ["invite_id"], unique=False)
    op.create_index(op.f("ix_email_tokens_user_id"), "email_tokens", ["user_id"], unique=False)
    op.create_index("ix_email_tokens_expires_at", "email_tokens", ["expires_at"], unique=False)


def downgrade() -> None:
    op.drop_index("ix_email_tokens_expires_at", table_name="email_tokens")
    op.drop_index(op.f("ix_email_tokens_user_id"), table_name="email_tokens")
    op.drop_index(op.f("ix_email_tokens_invite_id"), table_name="email_tokens")
    op.drop_table("email_tokens")
    op.drop_constraint(op.f("ck_email_codes_invite_only_register"), "email_codes", type_="check")
    op.drop_index(op.f("ix_email_codes_invite_id"), table_name="email_codes")
    op.drop_constraint(op.f("fk_email_codes_invite_id_invites"), "email_codes", type_="foreignkey")
    op.drop_index("ix_email_codes_email_created_at", table_name="email_codes")
    op.drop_constraint(op.f("ck_email_codes_failed_within_attempts"), "email_codes", type_="check")
    op.drop_column("email_codes", "last_failed_at")
    op.drop_column("email_codes", "failed_attempts")
    op.drop_column("email_codes", "invite_id")
