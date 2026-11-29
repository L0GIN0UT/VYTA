"""sync: per-user change counter, op journal, diary/recipe/favorite tables, foods and units

Adds user_sync_state (per-user server_seq counter), sync_ops (idempotency journal), the per-user
synced tables (composite PK (user_id, key)) and the shared foods / food_units catalog tables.
Enum types food_source/food_status are created with foods and dropped on downgrade.
Downgrade drops all of these tables (destructive: all synced data is lost).

Revision ID: 0003
Revises: 0002
Create Date: 2026-11-29
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0003"
down_revision: str | None = "0002"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

PER_USER_TABLES = (
    "diary_entries",
    "diary_days",
    "water_entries",
    "meal_slots",
    "recipes",
    "recipe_items",
    "favorites",
)
DELETED_EQ_UPDATED = "deleted_at IS NULL OR deleted_at = updated_at"
UPDATED_AFTER_CREATED = "created_at >= 0 AND updated_at >= created_at"
KCAL_LIMIT = "902.0"
GRAM_LIMIT = "100.0"
MACRO_SUM_LIMIT = "100.5"
SUGAR_EPSILON = "0.5"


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


def _pk(table: str, *columns: str) -> sa.PrimaryKeyConstraint:
    return sa.PrimaryKeyConstraint(*columns, name=op.f(f"pk_{table}"))


def _create_sync_core() -> None:
    op.create_table(
        "user_sync_state",
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("last_seq", sa.BigInteger(), server_default="0", nullable=False),
        _check("user_sync_state", "last_seq_nonneg", "last_seq >= 0"),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["users.id"],
            name=op.f("fk_user_sync_state_user_id_users"),
            ondelete="CASCADE",
        ),
        _pk("user_sync_state", "user_id"),
    )
    op.create_table(
        "sync_ops",
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("op_id", sa.UUID(), nullable=False),
        sa.Column("entity", sa.String(length=32), nullable=False),
        sa.Column("entity_id", sa.String(length=64), nullable=False),
        sa.Column("request_hash", sa.LargeBinary(), nullable=False),
        sa.Column("result", postgresql.JSONB(astext_type=sa.Text()), nullable=False),
        sa.Column(
            "received_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        _check("sync_ops", "request_hash_len", "octet_length(request_hash) = 32"),
        sa.ForeignKeyConstraint(
            ["user_id"], ["users.id"], name=op.f("fk_sync_ops_user_id_users"), ondelete="CASCADE"
        ),
        _pk("sync_ops", "user_id", "op_id"),
    )
    op.create_index("ix_sync_ops_received_at", "sync_ops", ["received_at"], unique=False)


def _create_diary_tables() -> None:
    t = "diary_entries"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("meal_slot", sa.String(length=64), nullable=False),
        sa.Column("food_id", sa.UUID(), nullable=True),
        sa.Column("recipe_id", sa.UUID(), nullable=True),
        sa.Column("unit_id", sa.UUID(), nullable=True),
        sa.Column("grams", sa.Float(), nullable=False),
        sa.Column("nutrients_snapshot", postgresql.JSONB(astext_type=sa.Text()), nullable=True),
        sa.Column("status", sa.String(), nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.Column("deleted_at", sa.BigInteger(), nullable=True),
        *_synced_columns(),
        _check(t, "grams", "grams > 0 AND grams <= 5000"),
        _check(t, "status", "status IN ('draft', 'recognizing', 'confirmed')"),
        _check(t, "meal_slot_len", "char_length(meal_slot) BETWEEN 1 AND 64"),
        _check(t, "one_source", "food_id IS NULL OR recipe_id IS NULL"),
        _check(
            t,
            "confirmed_complete",
            "status <> 'confirmed' OR ((food_id IS NOT NULL OR recipe_id IS NOT NULL) "
            "AND nutrients_snapshot IS NOT NULL)",
        ),
        _check(t, "updated_after_created", UPDATED_AFTER_CREATED),
        _check(t, "deleted_eq_updated", DELETED_EQ_UPDATED),
        *_per_user_constraints(t),
        _pk(t, "user_id", "id"),
    )
    op.create_index("ix_diary_entries_user_id_date", t, ["user_id", "date"], unique=False)

    t = "diary_days"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("completed", sa.Boolean(), nullable=False),
        *_synced_columns(),
        *_per_user_constraints(t),
        _pk(t, "user_id", "date"),
    )

    t = "water_entries"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("date", sa.Date(), nullable=False),
        sa.Column("ml", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.Column("deleted_at", sa.BigInteger(), nullable=True),
        *_synced_columns(),
        _check(t, "ml", "ml BETWEEN 1 AND 5000"),
        _check(t, "updated_after_created", UPDATED_AFTER_CREATED),
        _check(t, "deleted_eq_updated", DELETED_EQ_UPDATED),
        *_per_user_constraints(t),
        _pk(t, "user_id", "id"),
    )
    op.create_index("ix_water_entries_user_id_date", t, ["user_id", "date"], unique=False)

    t = "meal_slots"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("key", sa.String(length=64), nullable=False),
        sa.Column("name", sa.String(length=100), nullable=False),
        sa.Column("sort_order", sa.Integer(), nullable=False),
        sa.Column("default_minute", sa.Integer(), nullable=False),
        sa.Column("hidden", sa.Boolean(), nullable=False),
        *_synced_columns(),
        _check(t, "key_len", "char_length(key) BETWEEN 1 AND 64"),
        _check(t, "name_not_blank", "char_length(btrim(name)) > 0"),
        _check(t, "sort_order_nonneg", "sort_order >= 0"),
        _check(t, "default_minute", "default_minute BETWEEN 0 AND 1439"),
        *_per_user_constraints(t),
        _pk(t, "user_id", "key"),
    )


def _create_recipe_tables() -> None:
    t = "recipes"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("name", sa.String(length=200), nullable=False),
        sa.Column("cooked_weight_g", sa.Float(), nullable=False),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.Column("deleted_at", sa.BigInteger(), nullable=True),
        *_synced_columns(),
        _check(t, "name_not_blank", "char_length(btrim(name)) > 0"),
        _check(t, "cooked_weight_g", "cooked_weight_g > 0 AND cooked_weight_g <= 50000.0"),
        _check(t, "updated_after_created", UPDATED_AFTER_CREATED),
        _check(t, "deleted_eq_updated", DELETED_EQ_UPDATED),
        *_per_user_constraints(t),
        _pk(t, "user_id", "id"),
    )

    t = "recipe_items"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("recipe_id", sa.UUID(), nullable=False),
        sa.Column("food_id", sa.UUID(), nullable=False),
        sa.Column("grams", sa.Float(), nullable=False),
        sa.Column("deleted_at", sa.BigInteger(), nullable=True),
        *_synced_columns(),
        _check(t, "grams", "grams > 0 AND grams <= 5000"),
        _check(t, "deleted_eq_updated", DELETED_EQ_UPDATED),
        *_per_user_constraints(t),
        _pk(t, "user_id", "id"),
    )
    op.create_index("ix_recipe_items_user_id_recipe_id", t, ["user_id", "recipe_id"], unique=False)

    t = "favorites"
    op.create_table(
        t,
        sa.Column("user_id", sa.UUID(), nullable=False),
        sa.Column("food_id", sa.UUID(), nullable=False),
        sa.Column("deleted_at", sa.BigInteger(), nullable=True),
        *_synced_columns(),
        _check(t, "deleted_eq_updated", DELETED_EQ_UPDATED),
        *_per_user_constraints(t),
        _pk(t, "user_id", "food_id"),
    )


def _create_food_tables() -> None:
    gram_cols = ("fiber", "sugar", "salt")
    nonneg = " AND ".join(
        ["kcal >= 0", "protein >= 0", "fat >= 0", "carbs >= 0"]
        + [f"({c} IS NULL OR {c} >= 0)" for c in gram_cols]
    )
    plausible = (
        "source = 'off' OR ("
        f"kcal <= {KCAL_LIMIT} AND protein <= {GRAM_LIMIT} AND fat <= {GRAM_LIMIT} "
        f"AND carbs <= {GRAM_LIMIT} AND "
        + " AND ".join(f"({c} IS NULL OR {c} <= {GRAM_LIMIT})" for c in gram_cols)
        + f" AND protein + fat + carbs + COALESCE(fiber, 0) <= {MACRO_SUM_LIMIT}"
        + f" AND (sugar IS NULL OR sugar <= carbs + {SUGAR_EPSILON}))"
    )
    t = "foods"
    op.create_table(
        t,
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("gtin", sa.String(length=32), nullable=True),
        sa.Column("name", sa.String(length=200), nullable=False),
        sa.Column("brand", sa.String(length=200), nullable=True),
        sa.Column("kcal", sa.Float(), nullable=False),
        sa.Column("protein", sa.Float(), nullable=False),
        sa.Column("fat", sa.Float(), nullable=False),
        sa.Column("carbs", sa.Float(), nullable=False),
        sa.Column("fiber", sa.Float(), nullable=True),
        sa.Column("sugar", sa.Float(), nullable=True),
        sa.Column("salt", sa.Float(), nullable=True),
        sa.Column("source", sa.Enum("off", "user", "admin", name="food_source"), nullable=False),
        sa.Column(
            "status",
            sa.Enum("pending", "approved", "rejected", "hidden", name="food_status"),
            nullable=False,
        ),
        sa.Column("created_by", sa.UUID(), nullable=True),
        sa.Column("created_at", sa.BigInteger(), nullable=False),
        sa.Column("updated_at", sa.BigInteger(), nullable=False),
        sa.Column("server_seq", sa.BigInteger(), nullable=True),
        sa.Column("last_op_id", sa.UUID(), nullable=True),
        sa.Column(
            "server_updated_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        _check(t, "name_not_blank", "char_length(btrim(name)) > 0"),
        _check(t, "nutrients_nonneg", nonneg),
        _check(t, "nutrients_plausible", plausible),
        _check(t, "updated_after_created", UPDATED_AFTER_CREATED),
        _check(t, "seq_iff_op", "(server_seq IS NULL) = (last_op_id IS NULL)"),
        _check(t, "server_seq_positive", "server_seq IS NULL OR server_seq > 0"),
        _check(t, "user_food_synced", "source <> 'user' OR server_seq IS NOT NULL"),
        sa.ForeignKeyConstraint(
            ["created_by"],
            ["users.id"],
            name=op.f("fk_foods_created_by_users"),
            ondelete="SET NULL",
        ),
        _pk(t, "id"),
    )
    op.create_index("ix_foods_gtin", t, ["gtin"], unique=False)
    op.create_index(
        "uq_foods_created_by_server_seq",
        t,
        ["created_by", "server_seq"],
        unique=True,
        postgresql_where=sa.text("created_by IS NOT NULL"),
    )

    t = "food_units"
    op.create_table(
        t,
        sa.Column("id", sa.UUID(), nullable=False),
        sa.Column("food_id", sa.UUID(), nullable=False),
        sa.Column("owner_id", sa.UUID(), nullable=True),
        sa.Column("name", sa.String(length=200), nullable=False),
        sa.Column("grams", sa.Float(), nullable=False),
        sa.Column("updated_at", sa.BigInteger(), nullable=False),
        sa.Column("deleted_at", sa.BigInteger(), nullable=True),
        sa.Column("server_seq", sa.BigInteger(), nullable=True),
        sa.Column("last_op_id", sa.UUID(), nullable=True),
        sa.Column(
            "server_updated_at",
            sa.DateTime(timezone=True),
            server_default=sa.text("now()"),
            nullable=False,
        ),
        _check(t, "name_not_blank", "char_length(btrim(name)) > 0"),
        _check(t, "grams", "grams > 0 AND grams <= 2000"),
        _check(t, "deleted_eq_updated", DELETED_EQ_UPDATED),
        _check(t, "updated_at_nonneg", "updated_at >= 0"),
        _check(t, "seq_iff_op", "(server_seq IS NULL) = (last_op_id IS NULL)"),
        _check(t, "server_seq_positive", "server_seq IS NULL OR server_seq > 0"),
        sa.ForeignKeyConstraint(
            ["food_id"], ["foods.id"], name=op.f("fk_food_units_food_id_foods"), ondelete="CASCADE"
        ),
        sa.ForeignKeyConstraint(
            ["owner_id"],
            ["users.id"],
            name=op.f("fk_food_units_owner_id_users"),
            ondelete="CASCADE",
        ),
        _pk(t, "id"),
    )
    op.create_index(op.f("ix_food_units_food_id"), t, ["food_id"], unique=False)
    op.create_index(
        "uq_food_units_owner_id_server_seq",
        t,
        ["owner_id", "server_seq"],
        unique=True,
        postgresql_where=sa.text("owner_id IS NOT NULL"),
    )


def upgrade() -> None:
    _create_sync_core()
    _create_diary_tables()
    _create_recipe_tables()
    _create_food_tables()


def downgrade() -> None:
    op.drop_table("food_units")
    op.drop_table("foods")
    for table in reversed(PER_USER_TABLES):
        op.drop_table(table)
    op.drop_table("sync_ops")
    op.drop_table("user_sync_state")
    op.execute("DROP TYPE food_status")
    op.execute("DROP TYPE food_source")
