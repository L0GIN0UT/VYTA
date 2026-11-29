"""admin and lifecycle: password_resets, server_state, job_runs, pending_file_deletions

Additive only. server_state is seeded with its single row (sync_epoch = 1). Downgrade drops the
four tables (destructive for outstanding reset codes, job history and queued file deletions).

Revision ID: 0005
Revises: 0004
Create Date: 2026-11-29
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0005"
down_revision: str | None = "0004"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "password_resets",
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("code_hash", sa.String(length=64), nullable=False),
        sa.Column("created_by", sa.UUID(), nullable=True),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("used_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("revoked_at", sa.DateTime(timezone=True), nullable=True),
        sa.CheckConstraint(
            "char_length(code_hash) = 64", name=op.f("ck_password_resets_code_hash_len")
        ),
        sa.CheckConstraint(
            "expires_at > created_at", name=op.f("ck_password_resets_expires_after_created")
        ),
        sa.CheckConstraint(
            "NOT (used_at IS NOT NULL AND revoked_at IS NOT NULL)",
            name=op.f("ck_password_resets_used_xor_revoked"),
        ),
        sa.ForeignKeyConstraint(
            ["created_by"],
            ["users.id"],
            name=op.f("fk_password_resets_created_by_users"),
            ondelete="SET NULL",
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_password_resets_user_id_users"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_password_resets")),
        sa.UniqueConstraint("code_hash", name=op.f("uq_password_resets_code_hash")),
    )
    op.create_index(
        op.f("ix_password_resets_created_by"), "password_resets", ["created_by"], unique=False
    )
    op.create_index(
        op.f("ix_password_resets_user_id"), "password_resets", ["user_id"], unique=False
    )

    op.create_table(
        "server_state",
        sa.Column("id", sa.SmallInteger(), autoincrement=False, nullable=False),
        sa.Column("sync_epoch", sa.BigInteger(), nullable=False),
        sa.CheckConstraint("id = 1", name=op.f("ck_server_state_single_row")),
        sa.CheckConstraint("sync_epoch >= 1", name=op.f("ck_server_state_epoch_positive")),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_server_state")),
    )
    op.execute("INSERT INTO server_state (id, sync_epoch) VALUES (1, 1)")

    op.create_table(
        "job_runs",
        sa.Column("name", sa.Text(), nullable=False),
        sa.Column("last_started_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_finished_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_success_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_status", sa.String(length=16), nullable=True),
        sa.Column("last_error", sa.String(length=500), nullable=True),
        sa.Column("last_rows", sa.BigInteger(), nullable=True),
        sa.CheckConstraint(
            "last_status IN ('ok', 'error', 'running')", name=op.f("ck_job_runs_status_known")
        ),
        sa.PrimaryKeyConstraint("name", name=op.f("pk_job_runs")),
    )

    op.create_table(
        "pending_file_deletions",
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("storage_key", sa.Text(), nullable=False),
        sa.Column("reason", sa.String(length=50), nullable=False),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        sa.Column("attempts", sa.Integer(), server_default=sa.text("0"), nullable=False),
        sa.Column(
            "next_attempt_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        sa.Column("last_error", sa.String(length=500), nullable=True),
        sa.CheckConstraint(
            "attempts >= 0", name=op.f("ck_pending_file_deletions_attempts_non_negative")
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_pending_file_deletions")),
        sa.UniqueConstraint("storage_key", name=op.f("uq_pending_file_deletions_storage_key")),
    )
    op.create_index(
        "ix_pending_file_deletions_next_attempt_at",
        "pending_file_deletions",
        ["next_attempt_at"],
        unique=False,
    )


def downgrade() -> None:
    op.drop_index("ix_pending_file_deletions_next_attempt_at", table_name="pending_file_deletions")
    op.drop_table("pending_file_deletions")
    op.drop_table("job_runs")
    op.drop_table("server_state")
    op.drop_index(op.f("ix_password_resets_user_id"), table_name="password_resets")
    op.drop_index(op.f("ix_password_resets_created_by"), table_name="password_resets")
    op.drop_table("password_resets")
