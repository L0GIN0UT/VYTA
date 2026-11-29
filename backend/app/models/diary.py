import datetime as dt
import uuid
from typing import Any

from sqlalchemy import BigInteger, Boolean, CheckConstraint, Date, Float, Index, Integer, String
from sqlalchemy.dialects.postgresql import JSONB, UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base
from app.models.sync import SyncedColumns, synced_table_args, user_fk

# Limits mirror the client CHECKs (Diary.sq, Limits in NutrientPlausibility.kt).
MAX_ENTRY_GRAMS = 5000
MAX_WATER_ML = 5000
MAX_MEAL_SLOT_KEY = 64
MAX_MEAL_SLOT_NAME = 100
MAX_MINUTE_OF_DAY = 1439
ENTRY_STATUSES = ("draft", "recognizing", "confirmed")
_STATUS_LIST = ", ".join("'" + s + "'" for s in ENTRY_STATUSES)

_DELETED_EQ_UPDATED = "deleted_at IS NULL OR deleted_at = updated_at"
_UPDATED_AFTER_CREATED = "created_at >= 0 AND updated_at >= created_at"


class DiaryEntry(SyncedColumns, Base):
    __tablename__ = "diary_entries"
    __table_args__ = synced_table_args(
        CheckConstraint(f"grams > 0 AND grams <= {MAX_ENTRY_GRAMS}", name="grams"),
        CheckConstraint(f"status IN ({_STATUS_LIST})", name="status"),
        CheckConstraint(
            f"char_length(meal_slot) BETWEEN 1 AND {MAX_MEAL_SLOT_KEY}", name="meal_slot_len"
        ),
        CheckConstraint("food_id IS NULL OR recipe_id IS NULL", name="one_source"),
        CheckConstraint(
            "status <> 'confirmed' OR ((food_id IS NOT NULL OR recipe_id IS NOT NULL) "
            "AND nutrients_snapshot IS NOT NULL)",
            name="confirmed_complete",
        ),
        CheckConstraint(_UPDATED_AFTER_CREATED, name="updated_after_created"),
        CheckConstraint(_DELETED_EQ_UPDATED, name="deleted_eq_updated"),
        Index("ix_diary_entries_user_id_date", "user_id", "date"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True)
    date: Mapped[dt.date] = mapped_column(Date)
    meal_slot: Mapped[str] = mapped_column(String(MAX_MEAL_SLOT_KEY))
    # Soft references: the referenced food/recipe/unit may not be synced yet (or ever, for
    # catalog foods resolved in slice 4.5), so there is deliberately no FK.
    food_id: Mapped[uuid.UUID | None] = mapped_column(UUID(as_uuid=True))
    recipe_id: Mapped[uuid.UUID | None] = mapped_column(UUID(as_uuid=True))
    unit_id: Mapped[uuid.UUID | None] = mapped_column(UUID(as_uuid=True))
    grams: Mapped[float] = mapped_column(Float)
    nutrients_snapshot: Mapped[dict[str, Any] | None] = mapped_column(JSONB)
    status: Mapped[str] = mapped_column(String)
    created_at: Mapped[int] = mapped_column(BigInteger)
    deleted_at: Mapped[int | None] = mapped_column(BigInteger)


class DiaryDay(SyncedColumns, Base):
    __tablename__ = "diary_days"
    __table_args__ = synced_table_args()

    user_id: Mapped[uuid.UUID] = user_fk()
    date: Mapped[dt.date] = mapped_column(Date, primary_key=True)
    completed: Mapped[bool] = mapped_column(Boolean)


class WaterEntry(SyncedColumns, Base):
    __tablename__ = "water_entries"
    __table_args__ = synced_table_args(
        CheckConstraint(f"ml BETWEEN 1 AND {MAX_WATER_ML}", name="ml"),
        CheckConstraint(_UPDATED_AFTER_CREATED, name="updated_after_created"),
        CheckConstraint(_DELETED_EQ_UPDATED, name="deleted_eq_updated"),
        Index("ix_water_entries_user_id_date", "user_id", "date"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True)
    date: Mapped[dt.date] = mapped_column(Date)
    ml: Mapped[int] = mapped_column(Integer)
    created_at: Mapped[int] = mapped_column(BigInteger)
    deleted_at: Mapped[int | None] = mapped_column(BigInteger)


class MealSlot(SyncedColumns, Base):
    __tablename__ = "meal_slots"
    __table_args__ = synced_table_args(
        CheckConstraint(f"char_length(key) BETWEEN 1 AND {MAX_MEAL_SLOT_KEY}", name="key_len"),
        CheckConstraint("char_length(btrim(name)) > 0", name="name_not_blank"),
        CheckConstraint("sort_order >= 0", name="sort_order_nonneg"),
        CheckConstraint(f"default_minute BETWEEN 0 AND {MAX_MINUTE_OF_DAY}", name="default_minute"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    key: Mapped[str] = mapped_column(String(MAX_MEAL_SLOT_KEY), primary_key=True)
    name: Mapped[str] = mapped_column(String(MAX_MEAL_SLOT_NAME))
    sort_order: Mapped[int] = mapped_column(Integer)
    default_minute: Mapped[int] = mapped_column(Integer)
    hidden: Mapped[bool] = mapped_column(Boolean)
