"""profile and goal plans: user_profiles (singleton) and goal_plans (history by valid_from)

Additive only: two new per-user synced tables (slice 4.2 server sync). Downgrade drops both
(destructive: the synced profile and plan history are lost; clients re-push them only while their
outbox still holds them, so downgrade only to roll back the same release).

Revision ID: 0008
Revises: 0007
Create Date: 2026-11-30
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0008"
down_revision: str | None = "0007"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def _synced_columns() -> list[sa.Column[object]]:
    return [
        sa.Column("server_seq", sa.BigInteger(), nullable=False),
        sa.Column("last_op_id", sa.UUID(), nullable=False),
        sa.Column("updated_at", sa.BigInteger(), nullable=False),
        sa.Column(
            "server_updated_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
    ]


def _per_user_constraints(table: str) -> list[sa.schema.SchemaItem]:
    return [
        sa.CheckConstraint("updated_at >= 0", name=op.f(f"ck_{table}_updated_at_nonneg")),
        sa.CheckConstraint("server_seq > 0", name=op.f(f"ck_{table}_server_seq_positive")),
        sa.ForeignKeyConstraint(
            ["user_id"], ["users.id"], name=op.f(f"fk_{table}_user_id_users"), ondelete="CASCADE"
        ),
        sa.UniqueConstraint("user_id", "server_seq", name=op.f(f"uq_{table}_user_id_server_seq")),
    ]


def _check(table: str, name: str, sqltext: str) -> sa.CheckConstraint:
    return sa.CheckConstraint(sqltext, name=op.f(f"ck_{table}_{name}"))


def upgrade() -> None:
    t = "user_profiles"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("sex", sa.String(), nullable=False),
        sa.Column("age_years", sa.Integer(), nullable=False),
        sa.Column("age_recorded_on", sa.Date(), nullable=False),
        sa.Column("height_cm", sa.Float(), nullable=False),
        sa.Column("weight_kg", sa.Float(), nullable=False),
        sa.Column("activity", sa.String(), nullable=False),
        *_synced_columns(),
        _check(t, "sex", "sex IN ('male', 'female')"),
        _check(t, "age_years", "age_years BETWEEN 18 AND 100"),
        _check(t, "height_cm", "height_cm BETWEEN 120.0 AND 230.0"),
        _check(t, "weight_kg", "weight_kg BETWEEN 30.0 AND 300.0"),
        _check(
            t, "activity", "activity IN ('sedentary', 'light', 'moderate', 'high', 'very_high')"
        ),
        _check(t, "age_recorded_on", "age_recorded_on >= DATE '2000-01-01'"),
        *_per_user_constraints(t),
        sa.PrimaryKeyConstraint("user_id", name=op.f(f"pk_{t}")),
    )

    t = "goal_plans"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("valid_from", sa.Date(), nullable=False),
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("goal_type", sa.String(), nullable=False),
        sa.Column("rate_kg_week", sa.Float(), nullable=False),
        sa.Column("effective_rate_kg_week", sa.Float(), nullable=False),
        sa.Column("protein_g_kg", sa.Float(), nullable=False),
        sa.Column("fat_g_kg", sa.Float(), nullable=False),
        sa.Column("bmr", sa.Float(), nullable=False),
        sa.Column("tdee", sa.Float(), nullable=False),
        sa.Column("kcal_target", sa.Integer(), nullable=False),
        sa.Column("protein_g", sa.Integer(), nullable=False),
        sa.Column("fat_g", sa.Integer(), nullable=False),
        sa.Column("carb_g", sa.Integer(), nullable=False),
        sa.Column("below_floor_confirmed", sa.Boolean(), nullable=False),
        sa.Column("target_weight_kg", sa.Float(), nullable=True),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        *_synced_columns(),
        _check(t, "goal_type", "goal_type IN ('cut', 'maintain', 'gain')"),
        _check(t, "rate_kg_week", "rate_kg_week BETWEEN -1.5 AND 1.0"),
        _check(
            t,
            "rate_matches_goal",
            "(goal_type = 'cut' AND rate_kg_week < 0) OR (goal_type = 'maintain' "
            "AND rate_kg_week = 0) OR (goal_type = 'gain' AND rate_kg_week > 0)",
        ),
        _check(t, "effective_rate_kg_week", "abs(effective_rate_kg_week) <= 3.0"),
        _check(t, "protein_g_kg", "protein_g_kg > 0 AND protein_g_kg <= 5.0"),
        _check(t, "fat_g_kg", "fat_g_kg > 0 AND fat_g_kg <= 5.0"),
        _check(t, "bmr", "bmr > 0 AND bmr <= 5000.0"),
        _check(t, "tdee", "tdee > 0 AND tdee <= 12000.0"),
        _check(t, "kcal_target", "kcal_target BETWEEN 1000 AND 13500"),
        _check(t, "protein_g", "protein_g BETWEEN 0 AND 2000"),
        _check(t, "fat_g", "fat_g BETWEEN 0 AND 2000"),
        _check(t, "carb_g", "carb_g BETWEEN 0 AND 2000"),
        _check(
            t,
            "target_weight_kg",
            "target_weight_kg IS NULL OR (target_weight_kg BETWEEN 30.0 AND 300.0)",
        ),
        _check(t, "maintain_no_target", "goal_type <> 'maintain' OR target_weight_kg IS NULL"),
        _check(t, "updated_after_created", "created_at >= 0 AND updated_at >= created_at"),
        _check(t, "valid_from", "valid_from >= DATE '2000-01-01'"),
        sa.UniqueConstraint("user_id", "id", name=op.f(f"uq_{t}_user_id_id")),
        *_per_user_constraints(t),
        sa.PrimaryKeyConstraint("user_id", "valid_from", name=op.f(f"pk_{t}")),
    )


def downgrade() -> None:
    op.drop_table("goal_plans")
    op.drop_table("user_profiles")
