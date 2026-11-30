"""ORM rows to catalog DTOs, and loading of household units for a set of foods."""

import uuid
from collections import defaultdict
from collections.abc import Iterable, Sequence

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import FoodNotFound
from app.models import Food, FoodSource, FoodStatus, FoodUnit
from app.schemas.catalog import Attribution, FoodDto, Per100, UnitDto


async def load_units(
    session: AsyncSession, food_ids: Iterable[uuid.UUID]
) -> dict[uuid.UUID, list[FoodUnit]]:
    ids = list(food_ids)
    units: dict[uuid.UUID, list[FoodUnit]] = defaultdict(list)
    if not ids:
        return units
    rows = await session.scalars(
        select(FoodUnit)
        .where(FoodUnit.food_id.in_(ids), FoodUnit.deleted_at.is_(None))
        .order_by(FoodUnit.grams, FoodUnit.id)
    )
    for unit in rows:
        units[unit.food_id].append(unit)
    return units


def food_dto(food: Food, units: Sequence[FoodUnit], caller_id: uuid.UUID) -> FoodDto:
    # Defence in depth: the visibility rule already hides other users' private foods (ADR-0013).
    if food.status is FoodStatus.PRIVATE and food.created_by != caller_id:
        raise FoodNotFound
    return FoodDto(
        id=food.id,
        gtin=food.gtin,
        name=food.name,
        brand=food.brand,
        per100=Per100(
            kcal=food.kcal,
            protein=food.protein,
            fat=food.fat,
            carbs=food.carbs,
            fiber=food.fiber,
            sugar=food.sugar,
            salt=food.salt,
        ),
        source=food.source.value,
        status=food.status.value,
        owned=food.created_by == caller_id,
        created_at=food.created_at,
        updated_at=food.updated_at,
        units=[UnitDto(id=u.id, name=u.name, grams=u.grams) for u in units],
        attribution=Attribution() if food.source is FoodSource.OFF else None,
    )
