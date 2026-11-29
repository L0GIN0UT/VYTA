import enum
import uuid
from datetime import datetime

from sqlalchemy import (
    BigInteger,
    CheckConstraint,
    DateTime,
    Enum,
    Float,
    ForeignKey,
    Index,
    String,
    func,
    text,
)
from sqlalchemy.dialects.postgresql import UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base
from app.models.recipe import MAX_NAME_LENGTH

# Plausibility limits for per-100 g values. Source of truth is the client's NutrientPlausibility
# (apps/android/shared/.../food/NutrientPlausibility.kt); the DB enforces them for every
# source except 'off', so a catalog import (Open Food Facts) is not blocked by noisy upstream data.
MAX_KCAL_PER_100G = 902.0  # pure fat is 9 kcal/g: 100 g * 9.02
MAX_GRAMS_PER_100G = 100.0
SUM_EPSILON_G = 0.5
MAX_UNIT_GRAMS = 2000
MAX_GTIN_LENGTH = 32


class FoodSource(enum.StrEnum):
    OFF = "off"
    USER = "user"
    ADMIN = "admin"


class FoodStatus(enum.StrEnum):
    PENDING = "pending"
    APPROVED = "approved"
    REJECTED = "rejected"
    HIDDEN = "hidden"


def _enum_values(enum_cls: type[enum.StrEnum]) -> list[str]:
    return [m.value for m in enum_cls]


_GRAM_FIELDS = ("protein", "fat", "carbs", "fiber", "sugar", "salt")
_NONNEG = " AND ".join(
    [f"{c} >= 0" for c in ("kcal", *_GRAM_FIELDS[:3])]
    + [f"({c} IS NULL OR {c} >= 0)" for c in _GRAM_FIELDS[3:]]
)
_PLAUSIBLE = (
    "source = 'off' OR ("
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
        Index("ix_foods_gtin", "gtin"),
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
