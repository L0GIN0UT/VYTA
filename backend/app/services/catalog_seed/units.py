"""Household measures of imported (unowned) foods, kept in step with the import."""

import uuid
from collections import defaultdict
from collections.abc import Mapping

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.ids import uuid7
from app.models import FoodUnit

UnitSet = Mapping[str, float]  # unit name -> grams


async def sync_units(
    session: AsyncSession, wanted: Mapping[uuid.UUID, UnitSet], now_ms: int
) -> None:
    """Make each food's unowned units equal to `wanted`.

    Clients cache units by id (diary entries reference them), so units are matched by name:
    grams are updated in place, only vanished units are deleted and new ones inserted.
    """
    if not wanted:
        return
    existing: dict[uuid.UUID, dict[str, FoodUnit]] = defaultdict(dict)
    rows = await session.scalars(
        select(FoodUnit).where(FoodUnit.food_id.in_(list(wanted)), FoodUnit.owner_id.is_(None))
    )
    for unit in rows:
        existing[unit.food_id][unit.name] = unit
    for food_id, units in wanted.items():
        current = existing[food_id]
        for name, unit in current.items():
            if name not in units:
                await session.delete(unit)
            elif unit.grams != units[name]:
                unit.grams = units[name]
                unit.updated_at = now_ms
        session.add_all(
            FoodUnit(
                id=uuid7(),
                food_id=food_id,
                owner_id=None,
                name=name,
                grams=grams,
                updated_at=now_ms,
            )
            for name, grams in units.items()
            if name not in current
        )
