"""Resolve food ids (diary entries and recipes reference catalog foods by id)."""

import uuid
from collections.abc import Sequence

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import Food
from app.services.catalog.visibility import visible_to


async def foods_by_ids(
    session: AsyncSession, user_id: uuid.UUID, ids: Sequence[uuid.UUID]
) -> tuple[list[Food], list[uuid.UUID]]:
    """Visible foods in request order and the ids that are missing.

    "Missing" covers both unknown ids and foods the caller may not see, so the response cannot be
    used to probe which ids exist (e.g. another user's pending food).
    """
    rows = await session.scalars(select(Food).where(Food.id.in_(ids), visible_to(user_id)))
    by_id = {food.id: food for food in rows}
    found = [by_id[i] for i in ids if i in by_id]
    missing = [i for i in ids if i not in by_id]
    return found, missing
