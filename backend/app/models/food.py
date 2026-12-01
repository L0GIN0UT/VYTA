import enum
import uuid
from datetime import datetime

from sqlalchemy import (
    BigInteger,
    Boolean,
    CheckConstraint,
    Computed,
    DateTime,
    Enum,
    Float,
    ForeignKey,
    Index,
    String,
    func,
    text,
)
from sqlalchemy.dialects.postgresql import ARRAY, TSVECTOR, UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base
from app.models.recipe import MAX_NAME_LENGTH

# Plausibility limits for per-100 g values. Source of truth is the client's NutrientPlausibility
# (apps/android/shared/.../food/NutrientPlausibility.kt); the DB enforces them for every
# source except quarantined 'off' rows (status <> 'approved'): noisy upstream data is kept for
# moderation but can never be approved (= visible to users) unless it is plausible.
MAX_KCAL_PER_100G = 902.0  # pure fat is 9 kcal/g: 100 g * 9.02
MAX_GRAMS_PER_100G = 100.0
SUM_EPSILON_G = 0.5
MAX_UNIT_GRAMS = 2000
MAX_GTIN_LENGTH = 32
GTIN14_LENGTH = 14
MAX_SYNONYMS_LENGTH = 400
MAX_EXTERNAL_ID_LENGTH = 64

# Generated columns (computed by Postgres, never written by the app).
# gtin14: any 8..14-digit gtin zero-padded to 14, so EAN-13 / UPC-A / GTIN-14 forms of one code
# match. search_text: lower-cased "name brand synonyms" with e-diaeresis folded to e (ё/е are
# interchangeable in Russian text). search_vector: Russian full-text vector over search_text.
GTIN14_EXPR = f"CASE WHEN gtin ~ '^[0-9]{{8,14}}$' THEN lpad(gtin, {GTIN14_LENGTH}, '0') END"
SEARCH_TEXT_EXPR = (
    "replace(lower(name || ' ' || coalesce(brand, '') || coalesce(' ' || synonyms, '')), 'ё', 'е')"
)
# A generated column cannot reference another generated column: repeat the text expression.
SEARCH_VECTOR_EXPR = f"to_tsvector('russian'::regconfig, {SEARCH_TEXT_EXPR})"


class FoodSource(enum.StrEnum):
    OFF = "off"
    USER = "user"
    ADMIN = "admin"
    # Curated generic foods imported offline from an open reference dataset (ADR-0014).
    REFERENCE = "reference"


class FoodStatus(enum.StrEnum):
    PENDING = "pending"
    APPROVED = "approved"
    REJECTED = "rejected"
    HIDDEN = "hidden"
    # A user's own food not offered to the shared catalog: visible to its author only (ADR-0013).
    PRIVATE = "private"


def _enum_values(enum_cls: type[enum.StrEnum]) -> list[str]:
    return [m.value for m in enum_cls]


_GRAM_FIELDS = ("protein", "fat", "carbs", "fiber", "sugar", "salt")
_NONNEG = " AND ".join(
    [f"{c} >= 0" for c in ("kcal", *_GRAM_FIELDS[:3])]
    + [f"({c} IS NULL OR {c} >= 0)" for c in _GRAM_FIELDS[3:]]
)
_PLAUSIBLE = (
    "(source = 'off' AND status <> 'approved') OR ("
    f"kcal <= {MAX_KCAL_PER_100G} AND "
    + " AND ".join(
        [f"protein <= {MAX_GRAMS_PER_100G}", f"fat <= {MAX_GRAMS_PER_100G}"]
        + [f"carbs <= {MAX_GRAMS_PER_100G}"]
        + [f"({c} IS NULL OR {c} <= {MAX_GRAMS_PER_100G})" for c in _GRAM_FIELDS[3:]]
    )
    + f" AND protein + fat + carbs + COALESCE(fiber, 0) <= {MAX_GRAMS_PER_100G + SUM_EPSILON_G}"
    + f" AND (sugar IS NULL OR sugar <= carbs + {SUM_EPSILON_G}))"
)


class Food(Base):
    """Shared catalog row. User-created foods (source = user) are synced to their creator."""

    __tablename__ = "foods"
    __table_args__ = (
        CheckConstraint("char_length(btrim(name)) > 0", name="name_not_blank"),
        CheckConstraint(_NONNEG, name="nutrients_nonneg"),
        CheckConstraint(_PLAUSIBLE, name="nutrients_plausible"),
        CheckConstraint(
            "created_at >= 0 AND updated_at >= created_at", name="updated_after_created"
        ),
        CheckConstraint("(server_seq IS NULL) = (last_op_id IS NULL)", name="seq_iff_op"),
        CheckConstraint("server_seq IS NULL OR server_seq > 0", name="server_seq_positive"),
        CheckConstraint("source <> 'user' OR server_seq IS NOT NULL", name="user_food_synced"),
        CheckConstraint(
            "source <> 'off' OR (created_by IS NULL AND server_seq IS NULL)", name="off_unowned"
        ),
        # ADR-0014: reference foods are imported by the operator: unowned, not synced, and always
        # carry the id they have in the source dataset (the upsert key).
        CheckConstraint(
            "source <> 'reference' OR "
            "(created_by IS NULL AND server_seq IS NULL AND external_id IS NOT NULL)",
            name="reference_shape",
        ),
        CheckConstraint(
            "external_id IS NULL OR source = 'reference'", name="external_id_reference"
        ),
        # ADR-0013: only user foods can be private or offered for sharing.
        CheckConstraint("status <> 'private' OR source = 'user'", name="private_is_user"),
        CheckConstraint("NOT share_requested OR source = 'user'", name="share_requested_is_user"),
        # A user food that is neither hidden nor private is in (or went through) moderation, which
        # only happens after the author asked for it.
        CheckConstraint(
            "source <> 'user' OR share_requested OR status IN ('private', 'hidden')",
            name="user_unshared_is_private",
        ),
        CheckConstraint(
            "source <> 'user' OR NOT share_requested OR status <> 'private'",
            name="user_shared_not_private",
        ),
        # Admin moderation queue: filter by status, page by (created_at, id); approved is the bulk
        # and private foods are never moderated.
        Index(
            "ix_foods_moderation_queue",
            "status",
            "created_at",
            "id",
            postgresql_where=text("status NOT IN ('approved', 'private')"),
        ),
        Index("ix_foods_gtin", "gtin"),
        Index("ix_foods_gtin14", "gtin14"),
        Index(
            "uq_foods_off_gtin14",
            "gtin14",
            unique=True,
            postgresql_where=text("source = 'off'"),
        ),
        Index(
            "uq_foods_reference_external_id",
            "external_id",
            unique=True,
            postgresql_where=text("source = 'reference'"),
        ),
        Index(
            "ix_foods_search_text_trgm",
            "search_text",
            postgresql_using="gin",
            postgresql_ops={"search_text": "gin_trgm_ops"},
        ),
        Index("ix_foods_search_vector", "search_vector", postgresql_using="gin"),
        Index(
            "uq_foods_created_by_server_seq",
            "created_by",
            "server_seq",
            unique=True,
            postgresql_where=text("created_by IS NOT NULL"),
        ),
    )

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True)
    gtin: Mapped[str | None] = mapped_column(String(MAX_GTIN_LENGTH))
    name: Mapped[str] = mapped_column(String(MAX_NAME_LENGTH))
    brand: Mapped[str | None] = mapped_column(String(MAX_NAME_LENGTH))
    kcal: Mapped[float] = mapped_column(Float)
    protein: Mapped[float] = mapped_column(Float)
    fat: Mapped[float] = mapped_column(Float)
    carbs: Mapped[float] = mapped_column(Float)
    fiber: Mapped[float | None] = mapped_column(Float)
    sugar: Mapped[float | None] = mapped_column(Float)
    salt: Mapped[float | None] = mapped_column(Float)
    source: Mapped[FoodSource] = mapped_column(
        Enum(FoodSource, name="food_source", values_callable=_enum_values)
    )
    status: Mapped[FoodStatus] = mapped_column(
        Enum(FoodStatus, name="food_status", values_callable=_enum_values)
    )
    # SET NULL: a catalog food outlives its author (other users may reference it).
    created_by: Mapped[uuid.UUID | None] = mapped_column(
        ForeignKey("users.id", ondelete="SET NULL")
    )
    created_at: Mapped[int] = mapped_column(BigInteger)
    updated_at: Mapped[int] = mapped_column(BigInteger)
    # Set only for foods synced by their author; NULL for off/admin catalog rows.
    server_seq: Mapped[int | None] = mapped_column(BigInteger)
    last_op_id: Mapped[uuid.UUID | None] = mapped_column(UUID(as_uuid=True))
    server_updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), server_default=func.now()
    )
    gtin14: Mapped[str | None] = mapped_column(
        String(GTIN14_LENGTH), Computed(GTIN14_EXPR, persisted=True)
    )
    search_text: Mapped[str] = mapped_column(Computed(SEARCH_TEXT_EXPR, persisted=True))
    search_vector: Mapped[str] = mapped_column(
        TSVECTOR, Computed(SEARCH_VECTOR_EXPR, persisted=True)
    )
    # Cleaning / quality flags of imported (off) rows, e.g. salt_from_sodium; empty otherwise.
    quality_flags: Mapped[list[str]] = mapped_column(
        ARRAY(String), server_default=text("'{}'"), default=list
    )
    # When an off row was last fetched from Open Food Facts (drives refresh) and OFF's own
    # last_modified_t (seconds, informational).
    fetched_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    off_last_modified: Mapped[int | None] = mapped_column(BigInteger)
    # The author's request to publish the food in the shared catalog (ADR-0013). Synced.
    share_requested: Mapped[bool] = mapped_column(
        Boolean, server_default=text("false"), default=False
    )
    # Alternative names and spellings searched together with name and brand (reference foods).
    synonyms: Mapped[str | None] = mapped_column(String(MAX_SYNONYMS_LENGTH))
    # Id in the source dataset, "<dataset>:<id>" (reference foods only), e.g. "usda:171000".
    external_id: Mapped[str | None] = mapped_column(String(MAX_EXTERNAL_ID_LENGTH))
    # Epoch ms; set when a moderator fixed the row by hand: refresh must not overwrite it.
    locked_at: Mapped[int | None] = mapped_column(BigInteger)


class FoodUnit(Base):
    """Household measure ("spoon", "piece") of a food."""

    __tablename__ = "food_units"
    __table_args__ = (
        CheckConstraint("char_length(btrim(name)) > 0", name="name_not_blank"),
        CheckConstraint(f"grams > 0 AND grams <= {MAX_UNIT_GRAMS}", name="grams"),
        CheckConstraint("deleted_at IS NULL OR deleted_at = updated_at", name="deleted_eq_updated"),
        CheckConstraint("updated_at >= 0", name="updated_at_nonneg"),
        CheckConstraint("(server_seq IS NULL) = (last_op_id IS NULL)", name="seq_iff_op"),
        CheckConstraint("server_seq IS NULL OR server_seq > 0", name="server_seq_positive"),
        Index(
            "uq_food_units_owner_id_server_seq",
            "owner_id",
            "server_seq",
            unique=True,
            postgresql_where=text("owner_id IS NOT NULL"),
        ),
    )

    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True)
    food_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("foods.id", ondelete="CASCADE"), index=True
    )
    # Denormalised foods.created_by so pull can page a user's units by (owner_id, server_seq).
    owner_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    name: Mapped[str] = mapped_column(String(MAX_NAME_LENGTH))
    grams: Mapped[float] = mapped_column(Float)
    updated_at: Mapped[int] = mapped_column(BigInteger)
    deleted_at: Mapped[int | None] = mapped_column(BigInteger)
    server_seq: Mapped[int | None] = mapped_column(BigInteger)
    last_op_id: Mapped[uuid.UUID | None] = mapped_column(UUID(as_uuid=True))
    server_updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), server_default=func.now()
    )
