"""What a user export contains. New per-user data (e.g. photos in slice 4.7) is added by
appending an `ExportSection`; `tests/test_export_completeness.py` fails when a table that
references `users.id` is neither exported here nor listed in `NOT_EXPORTED_TABLES`.
"""

import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime
from typing import Any

from sqlalchemy import Select, select

from app.models import Invite
from app.services.sync.registry import REGISTRY, EntitySpec

# Tables with a foreign key to users.id that are deliberately NOT part of the export, with why.
# The first element of each pair is the table name.
NOT_EXPORTED_TABLES: dict[str, str] = {
    "refresh_tokens": "credentials of the session mechanism, not user data",
    "email_codes": "short-lived verification secrets (hashes)",
    "email_tokens": "single-use proof-of-mailbox tokens (hashes)",
    "sync_ops": "idempotency journal of the sync protocol; the data itself is exported",
    "user_sync_state": "per-user sequence counter, an implementation detail",
}

# Tables whose rows are exported through a section: table name -> section name.
EXPORTED_TABLES: dict[str, str] = {
    "foods": "foods",
    "food_units": "food_units",
    "favorites": "favorites",
    "recipes": "recipes",
    "recipe_items": "recipe_items",
    "diary_entries": "diary_entries",
    "diary_days": "diary_days",
    "water_entries": "water_entries",
    "meal_slots": "meal_slots",
    "user_profiles": "profile",
    "goal_plans": "goal_plans",
    "weight_entries": "weight_entries",
    "invites": "invites_created",
}


@dataclass(frozen=True)
class ExportContext:
    user_id: uuid.UUID
    now: datetime


@dataclass(frozen=True)
class ExportSection:
    name: str
    # Live rows of the user, in a stable order.
    statement: Callable[[uuid.UUID], Select[Any]]
    to_json: Callable[[Any, ExportContext], dict[str, Any]]


def _synced_section(
    section: str, entity: str, owner_filter: str, order_by: str = "server_seq"
) -> ExportSection:
    spec: EntitySpec = REGISTRY[entity]
    model = spec.model

    def statement(user_id: uuid.UUID) -> Select[Any]:
        stmt = select(model).where(getattr(model, owner_filter) == user_id)
        if spec.tombstones:
            stmt = stmt.where(model.deleted_at.is_(None))
        # Default: server_seq is unique per user, so the order is stable. A custom column must
        # be part of the key (unique per user) to stay stable too.
        return stmt.order_by(getattr(model, order_by))

    return ExportSection(section, statement, lambda row, _ctx: spec.to_wire(row))


def invite_status(invite: Invite, now: datetime) -> str:
    if invite.used_at is not None:
        return "used"
    if invite.revoked_at is not None:
        return "revoked"
    if invite.expires_at <= now:
        return "expired"
    return "active"


def _invite_json(invite: Invite, ctx: ExportContext) -> dict[str, Any]:
    # Never the code (only its hash is stored, and that must not leave the server).
    data: dict[str, Any] = {
        "id": str(invite.id),
        "created_at": invite.created_at.isoformat(),
        "expires_at": invite.expires_at.isoformat(),
        "status": invite_status(invite, ctx.now),
    }
    if invite.note is not None:
        data["note"] = invite.note
    return data


def _invites_statement(user_id: uuid.UUID) -> Select[Any]:
    return select(Invite).where(Invite.created_by == user_id).order_by(Invite.created_at, Invite.id)


SECTIONS: tuple[ExportSection, ...] = (
    _synced_section("foods", "food", "created_by"),
    _synced_section("food_units", "food_unit", "owner_id"),
    _synced_section("favorites", "favorite", "user_id"),
    _synced_section("recipes", "recipe", "user_id"),
    _synced_section("recipe_items", "recipe_item", "user_id"),
    _synced_section("diary_entries", "diary_entry", "user_id"),
    _synced_section("diary_days", "diary_day", "user_id"),
    _synced_section("water_entries", "water_entry", "user_id"),
    _synced_section("meal_slots", "meal_slot", "user_id"),
    # A list like every section: zero or one element.
    _synced_section("profile", "profile", "user_id"),
    _synced_section("goal_plans", "goal_plan", "user_id", order_by="valid_from"),
    _synced_section("weight_entries", "weight_entry", "user_id", order_by="date"),
    ExportSection("invites_created", _invites_statement, _invite_json),
)
