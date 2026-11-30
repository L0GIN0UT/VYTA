"""reference foods: food_source 'reference', foods.synonyms / external_id (ADR-0014)

Adds the `reference` source (curated generic foods imported offline from an open dataset), the
`synonyms` text that search matches next to name and brand, and `external_id`, the id in the source
dataset that makes re-imports idempotent. The generated search_text / search_vector columns now
include the synonyms, so both are dropped and recreated together with their GIN indexes (a
generated column cannot be altered in place); Postgres rewrites the table once. Two CHECKs keep
reference rows unowned and unsynced and `external_id` exclusive to them.

Operations: run with the API stopped if `foods` is large (the rewrite takes a table lock). Nothing
is deleted. Downgrade is refused while reference rows exist (they would lose their id and their
source); the enum value itself stays, Postgres cannot drop one, and is harmless.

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

OLD_TEXT = "replace(lower(name || ' ' || coalesce(brand, '')), 'ё', 'е')"
NEW_TEXT = (
    "replace(lower(name || ' ' || coalesce(brand, '') || coalesce(' ' || synonyms, '')), 'ё', 'е')"
)
CHECKS = {
    "ck_foods_reference_shape": (
        "source <> 'reference' OR "
        "(created_by IS NULL AND server_seq IS NULL AND external_id IS NOT NULL)"
    ),
    "ck_foods_external_id_reference": "external_id IS NULL OR source = 'reference'",
}


def _drop_search() -> None:
    op.drop_index("ix_foods_search_vector", table_name="foods")
    op.drop_index("ix_foods_search_text_trgm", table_name="foods")
    op.drop_column("foods", "search_vector")
    op.drop_column("foods", "search_text")


def _create_search(text_expr: str) -> None:
    op.add_column(
        "foods",
        sa.Column(
            "search_text", sa.String(), sa.Computed(text_expr, persisted=True), nullable=False
        ),
    )
    op.add_column(
        "foods",
        sa.Column(
            "search_vector",
            sa.dialects.postgresql.TSVECTOR(),
            sa.Computed(f"to_tsvector('russian'::regconfig, {text_expr})", persisted=True),
            nullable=False,
        ),
    )
    op.create_index(
        "ix_foods_search_text_trgm",
        "foods",
        ["search_text"],
        postgresql_using="gin",
        postgresql_ops={"search_text": "gin_trgm_ops"},
    )
    op.create_index("ix_foods_search_vector", "foods", ["search_vector"], postgresql_using="gin")


def upgrade() -> None:
    # A new enum value cannot be used in the transaction that adds it.
    with op.get_context().autocommit_block():
        op.execute("ALTER TYPE food_source ADD VALUE IF NOT EXISTS 'reference'")
    op.add_column("foods", sa.Column("synonyms", sa.String(length=400), nullable=True))
    op.add_column("foods", sa.Column("external_id", sa.String(length=64), nullable=True))
    _drop_search()
    _create_search(NEW_TEXT)
    op.create_index(
        "uq_foods_reference_external_id",
        "foods",
        ["external_id"],
        unique=True,
        postgresql_where=sa.text("source = 'reference'"),
    )
    for name, condition in CHECKS.items():
        op.create_check_constraint(op.f(name), "foods", condition)


def downgrade() -> None:
    if (
        op.get_bind()
        .execute(sa.text("SELECT EXISTS (SELECT 1 FROM foods WHERE source = 'reference')"))
        .scalar_one()
    ):
        raise RuntimeError(
            "0010 cannot be downgraded while reference foods exist: delete them first"
        )
    for name in CHECKS:
        op.drop_constraint(op.f(name), "foods", type_="check")
    op.drop_index("uq_foods_reference_external_id", table_name="foods")
    _drop_search()
    _create_search(OLD_TEXT)
    op.drop_column("foods", "external_id")
    op.drop_column("foods", "synonyms")
