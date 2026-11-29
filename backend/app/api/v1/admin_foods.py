"""Catalog moderation (docs/api/admin.md): queue, one food, approve/reject/hide, fix."""

from datetime import timedelta
from typing import Annotated

from fastapi import APIRouter, Depends, Query

from app.api.admin_limits import admin_rate_limit
from app.api.deps import AdminUser, ClockDep, SessionmakerDep, SettingsDep, require_admin
from app.models import FoodSource, FoodStatus
from app.schemas.admin_foods import (
    AdminFood,
    AdminFoodAuthor,
    AdminFoodPage,
    AdminFoodStatus,
    DecisionRequest,
    FixRequest,
)
from app.schemas.catalog import Per100, UnitDto
from app.services.admin.foods import (
    AdminFoodService,
    AdminFoodView,
    Reviewed,
    parse_food_id,
)

# The router-level dependency guarantees no route added here can skip the admin check.
router = APIRouter(
    prefix="/admin/foods",
    tags=["admin"],
    dependencies=[Depends(require_admin), Depends(admin_rate_limit)],
)

DEFAULT_LIMIT = 50
MAX_LIMIT = 100


def get_service(
    sessionmaker: SessionmakerDep, clock: ClockDep, settings: SettingsDep
) -> AdminFoodService:
    return AdminFoodService(sessionmaker, clock, timedelta(hours=settings.CATALOG_NOT_FOUND_TTL_H))


ServiceDep = Annotated[AdminFoodService, Depends(get_service)]


def admin_food(view: AdminFoodView) -> AdminFood:
    food = view.food
    return AdminFood(
        id=food.id,
        name=food.name,
        brand=food.brand,
        gtin=food.gtin,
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
        quality_flags=list(food.quality_flags),
        created_at=food.created_at,
        updated_at=food.updated_at,
        locked=food.locked_at is not None,
        author=(
            AdminFoodAuthor(id=view.author.id, email=view.author.email)
            if view.author is not None
            else None
        ),
        units=[UnitDto(id=u.id, name=u.name, grams=u.grams) for u in view.units],
        plausibility=view.plausibility,
    )


@router.get("")
async def list_foods(
    service: ServiceDep,
    status: AdminFoodStatus = "pending",
    source: FoodSource | None = None,
    limit: Annotated[int, Query(ge=1, le=MAX_LIMIT)] = DEFAULT_LIMIT,
    cursor: Annotated[str | None, Query(max_length=128)] = None,
) -> AdminFoodPage:
    page = await service.list_queue(
        status=FoodStatus(status), source=source, limit=limit, cursor=cursor
    )
    return AdminFoodPage(items=[admin_food(v) for v in page.items], next_cursor=page.next_cursor)


@router.get("/{food_id}")
async def get_food(food_id: str, service: ServiceDep) -> AdminFood:
    return admin_food(await service.get(parse_food_id(food_id)))


def _reviewed(body: DecisionRequest) -> Reviewed:
    return Reviewed(updated_at=body.expected_updated_at, status=FoodStatus(body.expected_status))


@router.post("/{food_id}/approve")
async def approve_food(
    food_id: str, body: DecisionRequest, admin: AdminUser, service: ServiceDep
) -> AdminFood:
    view = await service.approve(admin.id, parse_food_id(food_id), _reviewed(body))
    return admin_food(view)


@router.post("/{food_id}/reject")
async def reject_food(
    food_id: str, body: DecisionRequest, admin: AdminUser, service: ServiceDep
) -> AdminFood:
    view = await service.reject(admin.id, parse_food_id(food_id), _reviewed(body))
    return admin_food(view)


@router.post("/{food_id}/hide")
async def hide_food(
    food_id: str, body: DecisionRequest, admin: AdminUser, service: ServiceDep
) -> AdminFood:
    view = await service.hide(admin.id, parse_food_id(food_id), _reviewed(body))
    return admin_food(view)


@router.patch("/{food_id}")
async def fix_food(
    food_id: str, body: FixRequest, admin: AdminUser, service: ServiceDep
) -> AdminFood:
    view = await service.fix(
        admin.id, parse_food_id(food_id), _reviewed(body), body.fixes.model_dump(exclude_unset=True)
    )
    return admin_food(view)
