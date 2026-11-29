import enum
import uuid
from datetime import datetime
from typing import Any

from sqlalchemy import CheckConstraint, DateTime, Enum, ForeignKey, Index, Integer, String, text
from sqlalchemy.dialects.postgresql import JSONB, UUID
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base
from app.models.food import GTIN14_LENGTH, _enum_values


class LookupOutcome(enum.StrEnum):
    FOUND = "found"
    NOT_FOUND = "not_found"
    NEEDS_REVIEW = "needs_review"


class BarcodeLookup(Base):
    """Server-side result of the last Open Food Facts lookup of a GTIN (the negative cache).

    Deliberately has no user column: which user scanned which code is never stored. Transient
    upstream failures are not recorded (nothing is cached on 503).

    `attempts` counts the upstream lookups and refresh back-offs recorded for this code since it
    was first seen; it is never reset (an operational counter, not a rule).
    """

    __tablename__ = "barcode_lookups"
    __table_args__ = (
        CheckConstraint(f"gtin14 ~ '^[0-9]{{{GTIN14_LENGTH}}}$'", name="gtin14_digits"),
        CheckConstraint("attempts >= 0", name="attempts_nonneg"),
        # FK column of a SET NULL reference: deleting a food must not scan the table.
        Index(
            "ix_barcode_lookups_food_id", "food_id", postgresql_where=text("food_id IS NOT NULL")
        ),
    )

    gtin14: Mapped[str] = mapped_column(String(GTIN14_LENGTH), primary_key=True)
    outcome: Mapped[LookupOutcome] = mapped_column(
        Enum(LookupOutcome, name="lookup_outcome", values_callable=_enum_values)
    )
    # SET NULL: the quarantined or approved food may be deleted by moderation.
    food_id: Mapped[uuid.UUID | None] = mapped_column(
        UUID(as_uuid=True), ForeignKey("foods.id", ondelete="SET NULL")
    )
    # needs_review only: cleaned prefill {name, brand, per100, flags} served while fresh.
    payload: Mapped[dict[str, Any] | None] = mapped_column(JSONB(none_as_null=True))
    fetched_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    next_attempt_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    attempts: Mapped[int] = mapped_column(Integer, default=0, server_default="0")
