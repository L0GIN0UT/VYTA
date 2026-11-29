"""The single rule for which catalog foods a user may see.

Every catalog read goes through `visible_to`: approved foods of any source, plus the caller's own
foods in any status. Quarantined Open Food Facts rows (source off, status pending, no owner) match
neither branch, so they are invisible to everyone until a moderator approves them.
"""

import uuid

from sqlalchemy import ColumnElement, or_

from app.models import Food, FoodStatus


def visible_to(user_id: uuid.UUID) -> ColumnElement[bool]:
    return or_(Food.status == FoodStatus.APPROVED, Food.created_by == user_id)
