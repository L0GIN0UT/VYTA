import datetime as dt
import uuid

from sqlalchemy import (
    BigInteger,
    Boolean,
    CheckConstraint,
    Date,
    Float,
    Integer,
    String,
    UniqueConstraint,
)
from sqlalchemy.dialects.postgresql import UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base
from app.models.sync import SyncedColumns, synced_table_args, user_fk

# Caps mirror the client (BodyProfile / GoalsModels.kt). The server must never be stricter than
# what the client can produce, so these are plausibility bounds, not nutrition recommendations.
SEXES = ("male", "female")
ACTIVITIES = ("sedentary", "light", "moderate", "high", "very_high")
GOAL_TYPES = ("cut", "maintain", "gain")
MIN_AGE_YEARS = 18
MAX_AGE_YEARS = 100
MIN_HEIGHT_CM = 120.0
MAX_HEIGHT_CM = 230.0
MIN_WEIGHT_KG = 30.0
MAX_WEIGHT_KG = 300.0
# Desired weekly change in kg: loss up to 1.5, gain up to 1.0 (client SavePlan limits).
MIN_RATE_KG_WEEK = -1.5
MAX_RATE_KG_WEEK = 1.0
# The rate actually achievable after the calorie floor is applied; never beyond +-3 kg/week.
MAX_EFFECTIVE_RATE_KG_WEEK = 3.0
MAX_G_PER_KG = 5.0
# Largest legal body (300 kg, 230 cm, male, age 18): Mifflin-St Jeor gives 4352.5 kcal.
MAX_BMR_KCAL = 5000.0
# The adaptive TDEE is capped at 2.5 x BMR (docs/product-spec.md 3.1): 2.5 x 4352.5 = 10881.25.
MAX_TDEE_KCAL = 12000.0
MIN_KCAL_TARGET = 1000
# TDEE cap plus the largest daily surplus of a gain plan: 12000 + 1.0 kg/week * 7700 / 7 = 13100,
# rounded up to 13500 (3 % headroom for target rounding and a faster pace in a later version).
MAX_KCAL_TARGET = 13500
MAX_MACRO_G = 2000
# Plausibility window of calendar dates (a plan day, the day an age was recorded). The lower bound
# is also a CHECK; the upper bound (today + skew) needs the clock, so only the payload has it.
MIN_PLAUSIBLE_DATE = dt.date(2000, 1, 1)
MAX_DATE_AHEAD_DAYS = 2


def _in(values: tuple[str, ...]) -> str:
    return ", ".join("'" + v + "'" for v in values)


class UserProfile(SyncedColumns, Base):
    """The user's body profile: one row per user (wire entity `profile`, entity_id `self`)."""

    __tablename__ = "user_profiles"
    __table_args__ = synced_table_args(
        CheckConstraint(f"sex IN ({_in(SEXES)})", name="sex"),
        CheckConstraint(f"age_years BETWEEN {MIN_AGE_YEARS} AND {MAX_AGE_YEARS}", name="age_years"),
        CheckConstraint(f"height_cm BETWEEN {MIN_HEIGHT_CM} AND {MAX_HEIGHT_CM}", name="height_cm"),
        CheckConstraint(f"weight_kg BETWEEN {MIN_WEIGHT_KG} AND {MAX_WEIGHT_KG}", name="weight_kg"),
        CheckConstraint(f"activity IN ({_in(ACTIVITIES)})", name="activity"),
        CheckConstraint(f"age_recorded_on >= DATE '{MIN_PLAUSIBLE_DATE}'", name="age_recorded_on"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    sex: Mapped[str] = mapped_column(String)
    age_years: Mapped[int] = mapped_column(Integer)
    age_recorded_on: Mapped[dt.date] = mapped_column(Date)
    height_cm: Mapped[float] = mapped_column(Float)
    weight_kg: Mapped[float] = mapped_column(Float)
    activity: Mapped[str] = mapped_column(String)


class GoalPlan(SyncedColumns, Base):
    """Goal plan history, one row per `valid_from` day (wire entity `goal_plan`)."""

    __tablename__ = "goal_plans"
    __table_args__ = synced_table_args(
        CheckConstraint(f"goal_type IN ({_in(GOAL_TYPES)})", name="goal_type"),
        CheckConstraint(
            f"rate_kg_week BETWEEN {MIN_RATE_KG_WEEK} AND {MAX_RATE_KG_WEEK}", name="rate_kg_week"
        ),
        CheckConstraint(
            "(goal_type = 'cut' AND rate_kg_week < 0) OR (goal_type = 'maintain' "
            "AND rate_kg_week = 0) OR (goal_type = 'gain' AND rate_kg_week > 0)",
            name="rate_matches_goal",
        ),
        CheckConstraint(
            f"abs(effective_rate_kg_week) <= {MAX_EFFECTIVE_RATE_KG_WEEK}",
            name="effective_rate_kg_week",
        ),
        CheckConstraint(
            f"protein_g_kg > 0 AND protein_g_kg <= {MAX_G_PER_KG}", name="protein_g_kg"
        ),
        CheckConstraint(f"fat_g_kg > 0 AND fat_g_kg <= {MAX_G_PER_KG}", name="fat_g_kg"),
        CheckConstraint(f"bmr > 0 AND bmr <= {MAX_BMR_KCAL}", name="bmr"),
        CheckConstraint(f"tdee > 0 AND tdee <= {MAX_TDEE_KCAL}", name="tdee"),
        CheckConstraint(
            f"kcal_target BETWEEN {MIN_KCAL_TARGET} AND {MAX_KCAL_TARGET}", name="kcal_target"
        ),
        CheckConstraint(f"protein_g BETWEEN 0 AND {MAX_MACRO_G}", name="protein_g"),
        CheckConstraint(f"fat_g BETWEEN 0 AND {MAX_MACRO_G}", name="fat_g"),
        CheckConstraint(f"carb_g BETWEEN 0 AND {MAX_MACRO_G}", name="carb_g"),
        CheckConstraint(
            "target_weight_kg IS NULL OR "
            f"(target_weight_kg BETWEEN {MIN_WEIGHT_KG} AND {MAX_WEIGHT_KG})",
            name="target_weight_kg",
        ),
        CheckConstraint(
            "goal_type <> 'maintain' OR target_weight_kg IS NULL", name="maintain_no_target"
        ),
        CheckConstraint(
            "created_at >= 0 AND updated_at >= created_at", name="updated_after_created"
        ),
        CheckConstraint(f"valid_from >= DATE '{MIN_PLAUSIBLE_DATE}'", name="valid_from"),
        # An id belongs to one day: a second day with the same id is a client bug, not a 500.
        UniqueConstraint("user_id", "id"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    valid_from: Mapped[dt.date] = mapped_column(Date, primary_key=True)
    # Plain column: two devices may create a plan for the same day with different ids; the
    # LWW winner's id is kept (see docs/api/sync.md).
    id: Mapped[uuid.UUID] = mapped_column(UUID(as_uuid=True))
    goal_type: Mapped[str] = mapped_column(String)
    rate_kg_week: Mapped[float] = mapped_column(Float)
    effective_rate_kg_week: Mapped[float] = mapped_column(Float)
    protein_g_kg: Mapped[float] = mapped_column(Float)
    fat_g_kg: Mapped[float] = mapped_column(Float)
    bmr: Mapped[float] = mapped_column(Float)
    tdee: Mapped[float] = mapped_column(Float)
    kcal_target: Mapped[int] = mapped_column(Integer)
    protein_g: Mapped[int] = mapped_column(Integer)
    fat_g: Mapped[int] = mapped_column(Integer)
    carb_g: Mapped[int] = mapped_column(Integer)
    below_floor_confirmed: Mapped[bool] = mapped_column(Boolean)
    target_weight_kg: Mapped[float | None] = mapped_column(Float)
    created_at: Mapped[int] = mapped_column(BigInteger)


class WeightEntry(SyncedColumns, Base):
    """One weigh-in per local calendar day (wire entity `weight_entry`, entity_id = the date).

    A second weigh-in on the same day replaces the first (the client keeps one per day), and a
    later weigh-in on a deleted day revives the row, so the entity is `revivable` in the registry.
    """

    __tablename__ = "weight_entries"
    __table_args__ = synced_table_args(
        CheckConstraint(f"weight_kg BETWEEN {MIN_WEIGHT_KG} AND {MAX_WEIGHT_KG}", name="weight_kg"),
        CheckConstraint(f"date >= DATE '{MIN_PLAUSIBLE_DATE}'", name="date"),
        CheckConstraint(
            "created_at >= 0 AND updated_at >= created_at", name="updated_after_created"
        ),
        CheckConstraint("deleted_at IS NULL OR deleted_at = updated_at", name="deleted_eq_updated"),
    )

    user_id: Mapped[uuid.UUID] = user_fk()
    date: Mapped[dt.date] = mapped_column(Date, primary_key=True)
    weight_kg: Mapped[float] = mapped_column(Float)
    created_at: Mapped[int] = mapped_column(BigInteger)
    deleted_at: Mapped[int | None] = mapped_column(BigInteger)
