"""private user foods: food_status 'private', foods.share_requested (ADR-0013)

Policy A for existing rows: a user food that is still pending was never reviewed, so it becomes
private (share_requested = false) and gets a new per-user server_seq so that the author's next
pull delivers the change; approved / rejected / hidden user foods keep their status and get
share_requested = true. Four CHECKs keep the pair (status, share_requested) consistent and the
moderation-queue index excludes private rows.

Operations: run it with the API stopped (the bump assumes nobody pushes meanwhile; it also takes
a SHARE ROW EXCLUSIVE lock on user_sync_state). The CHECKs are added validated; on a very large
foods table add them NOT VALID and VALIDATE CONSTRAINT later instead. Deploy the server before the
client: an old client sends no share_requested, which the server reads as "keep" (new foods stay
private).

Downgrade is refused while private foods exist: the old enum has no 'private', and turning them
into 'pending' or 'hidden' would hand them to moderators (hidden user foods with a request flag
are shown to admins). Delete or publish the private foods first. share_requested is dropped.

Revision ID: 0009
Revises: 0008
Create Date: 2026-11-30
"""

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op

revision: str = "0009"
down_revision: str | None = "0008"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

QUEUE_INDEX = "ix_foods_moderation_queue"
PLAUSIBLE_CK = "ck_foods_nutrients_plausible"
CHECKS = {
    "ck_foods_private_is_user": "status <> 'private' OR source = 'user'",
    "ck_foods_share_requested_is_user": "NOT share_requested OR source = 'user'",
    "ck_foods_user_unshared_is_private": (
        "source <> 'user' OR share_requested OR status IN ('private', 'hidden')"
    ),
    "ck_foods_user_shared_not_private": (
        "source <> 'user' OR NOT share_requested OR status <> 'private'"
    ),
}
PLAUSIBLE = (
    "(source = 'off' AND status <> 'approved') OR ("
    "kcal <= 902.0 AND protein <= 100.0 AND fat <= 100.0 AND carbs <= 100.0 AND "
    "(fiber IS NULL OR fiber <= 100.0) AND (sugar IS NULL OR sugar <= 100.0) AND "
    "(salt IS NULL OR salt <= 100.0) AND "
    "protein + fat + carbs + COALESCE(fiber, 0) <= 100.5 AND "
    "(sugar IS NULL OR sugar <= carbs + 0.5))"
)

# Moves the matching user foods to a new status and takes the next server_seq of each author (in
# the author's order) in the same statement, so no author's sequence has gaps or duplicates.
BUMP_TEMPLATE = """
WITH changed AS (
    SELECT id, created_by,
           row_number() OVER (PARTITION BY created_by ORDER BY server_seq, id) AS rn
    FROM foods
    WHERE {where}
), moved AS (
    UPDATE foods f
    SET status = '{target}', {extra} server_seq = s.last_seq + c.rn, server_updated_at = now()
    FROM changed c JOIN user_sync_state s ON s.user_id = c.created_by
    WHERE f.id = c.id
    RETURNING f.created_by
)
UPDATE user_sync_state s
SET last_seq = s.last_seq + m.cnt
FROM (SELECT created_by, count(*) AS cnt FROM moved GROUP BY created_by) m
WHERE s.user_id = m.created_by
"""


LEFTOVER_PENDING = """
UPDATE foods
SET status = 'private', share_requested = false
WHERE source = 'user' AND status = 'pending' AND NOT share_requested
"""


def upgrade() -> None:
    # A new enum value cannot be used in the transaction that adds it.
    with op.get_context().autocommit_block():
        op.execute("ALTER TYPE food_status ADD VALUE IF NOT EXISTS 'private'")

    op.add_column(
        "foods",
        sa.Column("share_requested", sa.Boolean(), server_default=sa.text("false"), nullable=False),
    )
    op.execute(
        "UPDATE foods SET share_requested = true "
        "WHERE source = 'user' AND status IN ('approved', 'rejected', 'hidden')"
    )
    op.execute("LOCK TABLE user_sync_state IN SHARE ROW EXCLUSIVE MODE")
    op.execute(
        BUMP_TEMPLATE.format(
            where="source = 'user' AND status = 'pending'",
            target="private",
            extra="share_requested = false,",
        )
    )
    # Rows the bump could not reach (no sync counter row): still never reviewed, so private.
    op.execute(LEFTOVER_PENDING)
    for name, condition in CHECKS.items():
        op.create_check_constraint(op.f(name), "foods", condition)
    op.drop_index(QUEUE_INDEX, table_name="foods")
    op.create_index(
        QUEUE_INDEX,
        "foods",
        ["status", "created_at", "id"],
        unique=False,
        postgresql_where=sa.text("status NOT IN ('approved', 'private')"),
    )


def downgrade() -> None:
    if (
        op.get_bind()
        .execute(sa.text("SELECT EXISTS (SELECT 1 FROM foods WHERE status = 'private')"))
        .scalar_one()
    ):
        raise RuntimeError(
            "0009 cannot be downgraded while private foods exist: delete or publish them first"
        )
    for name in CHECKS:
        op.drop_constraint(op.f(name), "foods", type_="check")
    # Objects that mention the status column block the enum swap: drop and recreate them.
    op.drop_index(QUEUE_INDEX, table_name="foods")
    op.drop_constraint(op.f(PLAUSIBLE_CK), "foods", type_="check")
    op.drop_column("foods", "share_requested")

    op.execute("ALTER TYPE food_status RENAME TO food_status_old")
    op.execute("CREATE TYPE food_status AS ENUM ('pending', 'approved', 'rejected', 'hidden')")
    op.execute(
        "ALTER TABLE foods ALTER COLUMN status TYPE food_status USING status::text::food_status"
    )
    op.execute("DROP TYPE food_status_old")

    op.create_check_constraint(op.f(PLAUSIBLE_CK), "foods", PLAUSIBLE)
    op.create_index(
        QUEUE_INDEX,
        "foods",
        ["status", "created_at", "id"],
        unique=False,
        postgresql_where=sa.text("status <> 'approved'"),
    )
