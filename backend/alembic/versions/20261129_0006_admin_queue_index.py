"""admin moderation queue: partial index on foods

Additive and non-destructive: one partial index, dropped again by the downgrade. It serves
`GET /v1/admin/foods` (filter by status, order by created_at, id) for every status except the
large approved majority.

Revision ID: 0006
Revises: 0005
Create Date: 2026-11-29
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0006"
down_revision: str | None = "0005"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_index(
        "ix_foods_moderation_queue",
        "foods",
        ["status", "created_at", "id"],
        unique=False,
        postgresql_where=sa.text("status <> 'approved'"),
    )


def downgrade() -> None:
    op.drop_index(
        "ix_foods_moderation_queue",
        table_name="foods",
        postgresql_where=sa.text("status <> 'approved'"),
    )
