"""The single rule for which catalog foods a user may see.

Every catalog read goes through `visible_to`: approved foods of any source, plus the caller's own
foods in any status. Quarantined Open Food Facts rows (source off, status pending, no owner) match
neither branch, so they are invisible to everyone until a moderator approves them.
"""

import uuid

from sqlalchemy import ColumnElement, and_, or_

from app.models import Food, FoodSource, FoodStatus


def visible_to(user_id: uuid.UUID) -> ColumnElement[bool]:
    return or_(Food.status == FoodStatus.APPROVED, Food.created_by == user_id)


def unseen_by_admin() -> ColumnElement[bool]:
    """Foods an admin must not see (ADR-0013): private ones, and hidden user foods whose author has
    since withdrawn the request (they were never offered again, so there is nothing to moderate)."""
    return or_(
        Food.status == FoodStatus.PRIVATE,
        and_(
            Food.status == FoodStatus.HIDDEN,
            Food.source == FoodSource.USER,
            Food.share_requested.is_(False),
        ),
    )


def is_unseen_by_admin(food: Food) -> bool:
    """Python twin of `unseen_by_admin` for an already loaded row."""
    return food.status is FoodStatus.PRIVATE or (
        food.status is FoodStatus.HIDDEN
        and food.source is FoodSource.USER
        and not food.share_requested
    )
