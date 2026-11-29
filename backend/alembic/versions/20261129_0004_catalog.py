"""catalog: gtin14, search columns, off provenance, barcode_lookups

Adds to foods: generated gtin14 / search_text / search_vector (+ indexes), quality_flags,
fetched_at, off_last_modified, locked_at; a partial unique index on gtin14 for source = 'off';
and the barcode_lookups negative cache. The plausibility CHECK no longer exempts every off row:
only quarantined (status <> 'approved') ones, so an approved off food is always plausible.

Locking: ADD COLUMN ... GENERATED ... STORED rewrites `foods` under an ACCESS EXCLUSIVE lock
for the duration of the rewrite, and the new CHECK constraints are validated by a full scan.
That is instant on the empty/small table this ships on. If it is ever run on a populated
catalog, schedule a maintenance window or first pre-check that no existing row violates the new
CHECKs (off rows with an owner or `server_seq`; approved off rows that are implausible).

Downgrade is destructive for catalog metadata: drops barcode_lookups and the new columns
(quality flags, fetch times, moderation locks). Foods themselves are kept.

Revision ID: 0004
Revises: 0003
Create Date: 2026-11-29
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0004"
down_revision: str | None = "0003"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

KCAL_LIMIT = "902.0"
GRAM_LIMIT = "100.0"
MACRO_SUM_LIMIT = "100.5"
SUGAR_EPSILON = "0.5"
GRAM_COLS = ("fiber", "sugar", "salt")

GTIN14_EXPR = "CASE WHEN gtin ~ '^[0-9]{8,14}$' THEN lpad(gtin, 14, '0') END"
SEARCH_TEXT_EXPR = "replace(lower(name || ' ' || coalesce(brand, '')), 'ё', 'е')"
# A generated column cannot reference another generated column: repeat the text expression.
SEARCH_VECTOR_EXPR = f"to_tsvector('russian'::regconfig, {SEARCH_TEXT_EXPR})"
PLAUSIBLE_CK = "ck_foods_nutrients_plausible"


def _plausible(exemption: str) -> str:
    return (
        f"{exemption} OR ("
        f"kcal <= {KCAL_LIMIT} AND protein <= {GRAM_LIMIT} AND fat <= {GRAM_LIMIT} "
        f"AND carbs <= {GRAM_LIMIT} AND "
        + " AND ".join(f"({c} IS NULL OR {c} <= {GRAM_LIMIT})" for c in GRAM_COLS)
        + f" AND protein + fat + carbs + COALESCE(fiber, 0) <= {MACRO_SUM_LIMIT}"
        + f" AND (sugar IS NULL OR sugar <= carbs + {SUGAR_EPSILON}))"
    )


def upgrade() -> None:
    op.add_column(
        "foods", sa.Column("gtin14", sa.String(14), sa.Computed(GTIN14_EXPR, persisted=True))
    )
    op.add_column(
        "foods",
        sa.Column("search_text", sa.String(), sa.Computed(SEARCH_TEXT_EXPR, persisted=True)),
    )
    op.add_column(
        "foods",
        sa.Column(
            "search_vector",
            postgresql.TSVECTOR(),
            sa.Computed(SEARCH_VECTOR_EXPR, persisted=True),
        ),
    )
    op.add_column(
        "foods",
        sa.Column(
            "quality_flags",
            postgresql.ARRAY(sa.String()),
            server_default=sa.text("'{}'"),
            nullable=False,
        ),
    )
    op.add_column("foods", sa.Column("fetched_at", sa.DateTime(timezone=True), nullable=True))
    op.add_column("foods", sa.Column("off_last_modified", sa.BigInteger(), nullable=True))
    op.add_column("foods", sa.Column("locked_at", sa.BigInteger(), nullable=True))
    op.alter_column("foods", "search_text", nullable=False)
    op.alter_column("foods", "search_vector", nullable=False)

    op.create_index("ix_foods_gtin14", "foods", ["gtin14"], unique=False)
    op.create_index(
        "uq_foods_off_gtin14",
        "foods",
        ["gtin14"],
        unique=True,
        postgresql_where=sa.text("source = 'off'"),
    )
    op.create_index(
        "ix_foods_search_text_trgm",
        "foods",
        ["search_text"],
        postgresql_using="gin",
        postgresql_ops={"search_text": "gin_trgm_ops"},
    )
    op.create_index("ix_foods_search_vector", "foods", ["search_vector"], postgresql_using="gin")

    op.drop_constraint(op.f(PLAUSIBLE_CK), "foods", type_="check")
    op.create_check_constraint(
        op.f(PLAUSIBLE_CK), "foods", _plausible("(source = 'off' AND status <> 'approved')")
    )
    op.create_check_constraint(
        op.f("ck_foods_off_unowned"),
        "foods",
        "source <> 'off' OR (created_by IS NULL AND server_seq IS NULL)",
    )

    op.create_table(
        "barcode_lookups",
        sa.Column("gtin14", sa.String(14), nullable=False),
        sa.Column(
            "outcome",
            sa.Enum("found", "not_found", "needs_review", name="lookup_outcome"),
            nullable=False,
        ),
        sa.Column("food_id", sa.UUID(), nullable=True),
        sa.Column("payload", postgresql.JSONB(), nullable=True),
        sa.Column("fetched_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("next_attempt_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("attempts", sa.Integer(), server_default="0", nullable=False),
        sa.CheckConstraint("gtin14 ~ '^[0-9]{14}$'", name=op.f("ck_barcode_lookups_gtin14_digits")),
        sa.CheckConstraint("attempts >= 0", name=op.f("ck_barcode_lookups_attempts_nonneg")),
        sa.ForeignKeyConstraint(
            ["food_id"],
            ["foods.id"],
            name=op.f("fk_barcode_lookups_food_id_foods"),
            ondelete="SET NULL",
        ),
        sa.PrimaryKeyConstraint("gtin14", name=op.f("pk_barcode_lookups")),
    )
    op.create_index(
        "ix_barcode_lookups_food_id",
        "barcode_lookups",
        ["food_id"],
        postgresql_where=sa.text("food_id IS NOT NULL"),
    )


def downgrade() -> None:
    op.drop_table("barcode_lookups")
    op.execute("DROP TYPE lookup_outcome")
    op.drop_constraint(op.f("ck_foods_off_unowned"), "foods", type_="check")
    op.drop_constraint(op.f(PLAUSIBLE_CK), "foods", type_="check")
    op.create_check_constraint(op.f(PLAUSIBLE_CK), "foods", _plausible("source = 'off'"))
    op.drop_index("ix_foods_search_vector", table_name="foods")
    op.drop_index("ix_foods_search_text_trgm", table_name="foods")
    op.drop_index("uq_foods_off_gtin14", table_name="foods")
    op.drop_index("ix_foods_gtin14", table_name="foods")
    for column in (
        "locked_at",
        "off_last_modified",
        "fetched_at",
        "quality_flags",
        "search_vector",
        "search_text",
        "gtin14",
    ):
        op.drop_column("foods", column)
