import uuid

from sqlalchemy import BigInteger, CheckConstraint, Float, Index, String
from sqlalchemy.dialects.postgresql import UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base
from app.models.diary import MAX_ENTRY_GRAMS
from app.models.sync import SyncedColumns, synced_table_args, user_fk

MAX_COOKED_WEIGHT_G = 50_000.0  # mirrored by the client (Limits.MAX_COOKED_WEIGHT_G)
MAX_NAME_LENGTH = 200  # mirrored by the client use cases (SaveRecipe, SaveManualFood)

_DELETED_EQ_UPDATED = "deleted_at IS NULL OR deleted_at = updated_at"


class Recipe(SyncedColumns, Base):
    __tablename__ = "recipes"
    __table_args__ = synced_table_args(
        CheckConstraint("char_length(btrim(name)) > 0", name="name_not_blank"),
        CheckConstraint(
            f"cooked_weight_g > 0 AND cooked_weight_g <= {MAX_COOKED_WEIGHT_G}",
            name="cooked_weight_g",
        ),
        CheckConstraint(
            "created_at >= 0 AND updated_at >= created_at", name="updated_after_created"
        ),
        CheckConstraint(_DELETED_EQ_UPDATED, name="deleted_eq_updated"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True)
    name: Mapped[str] = mapped_column(String(MAX_NAME_LENGTH))
    cooked_weight_g: Mapped[float] = mapped_column(Float)
    created_at: Mapped[int] = mapped_column(BigInteger)
    deleted_at: Mapped[int | None] = mapped_column(BigInteger)


class RecipeItem(SyncedColumns, Base):
    __tablename__ = "recipe_items"
    __table_args__ = synced_table_args(
        CheckConstraint(f"grams > 0 AND grams <= {MAX_ENTRY_GRAMS}", name="grams"),
        CheckConstraint(_DELETED_EQ_UPDATED, name="deleted_eq_updated"),
        Index("ix_recipe_items_user_id_recipe_id", "user_id", "recipe_id"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True)
    # Soft references (no FK): ops for an item may arrive before its recipe or food is synced.
    recipe_id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True))
    food_id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True))
    grams: Mapped[float] = mapped_column(Float)
    deleted_at: Mapped[int | None] = mapped_column(BigInteger)


class Favorite(SyncedColumns, Base):
    __tablename__ = "favorites"
    __table_args__ = synced_table_args(
        CheckConstraint(_DELETED_EQ_UPDATED, name="deleted_eq_updated"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    food_id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True)
    deleted_at: Mapped[int | None] = mapped_column(BigInteger)
