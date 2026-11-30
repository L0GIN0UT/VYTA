"""weight entries: one synced weigh-in per user and local day (slice 4.6, ADR-0014)

Additive only: one new per-user synced table. Downgrade drops it (destructive: the synced weight
history is lost; clients re-push it only while their outbox still holds it, so downgrade only to
roll back the same release).

Revision ID: 0010
Revises: 0009
Create Date: 2026-11-30
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0010"
down_revision: str | None = "0009"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

TABLE = "weight_entries"


def _check(name: str, sqltext: str) -> sa.CheckConstraint:
    return sa.CheckConstraint(sqltext, name=op.f(f"ck_{TABLE}_{name}"))


def upgrade() -> None:
    op.create_table(
        TABLE,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("weight_kg", sa.Float(), nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.Column("deleted_at", sa.BigInteger(), nullable=True),
        sa.Column("server_seq", sa.BigInteger(), nullable=False),
        sa.Column("last_op_id", sa.UUID(), nullable=False),
        sa.Column("updated_at", sa.BigInteger(), nullable=False),
        sa.Column(
            "server_updated_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        _check("weight_kg", "weight_kg BETWEEN 30.0 AND 300.0"),
        _check("date", "date >= DATE '2000-01-01'"),
        _check("updated_after_created", "created_at >= 0 AND updated_at >= created_at"),
        _check("deleted_eq_updated", "deleted_at IS NULL OR deleted_at = updated_at"),
        _check("updated_at_nonneg", "updated_at >= 0"),
        _check("server_seq_positive", "server_seq > 0"),
        sa.ForeignKeyConstraint(
            ["user_id"], ["users.id"], name=op.f(f"fk_{TABLE}_user_id_users"), ondelete="CASCADE"
        ),
        sa.UniqueConstraint("user_id", "server_seq", name=op.f(f"uq_{TABLE}_user_id_server_seq")),
        sa.PrimaryKeyConstraint("user_id", "date", name=op.f(f"pk_{TABLE}")),
    )


def downgrade() -> None:
    op.drop_table(TABLE)
