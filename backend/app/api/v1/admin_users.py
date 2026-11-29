"""User management (docs/api/admin.md): list, details, disable, enable."""

from typing import Annotated

from fastapi import APIRouter, Depends, Query

from app.api.admin_limits import admin_rate_limit, admin_status_change_rate_limit
from app.api.deps import AdminUser, ClockDep, SessionmakerDep, SettingsDep, require_admin
from app.models import User, UserStatus
from app.schemas.admin_users import AdminUserDetail, AdminUserItem, AdminUserPage
from app.services.admin.users import (
    MAX_QUERY_LENGTH,
    AdminUserDetails,
    AdminUserService,
    parse_user_id,
)

# The router-level dependency guarantees no route added here can skip the admin check.
router = APIRouter(
    prefix="/admin/users",
    tags=["admin"],
    dependencies=[Depends(require_admin), Depends(admin_rate_limit)],
)

DEFAULT_LIMIT = 50
MAX_LIMIT = 100


def get_service(
    sessionmaker: SessionmakerDep, clock: ClockDep, settings: SettingsDep
) -> AdminUserService:
    return AdminUserService(sessionmaker, clock, settings.ADMIN_LOCK_TIMEOUT_MS)


ServiceDep = Annotated[AdminUserService, Depends(get_service)]


def _item(user: User) -> AdminUserItem:
    return AdminUserItem(
        id=user.id,
        email=user.email,
        role=user.role.value,
        status=user.status.value,
        created_at=user.created_at,
    )


def _detail(details: AdminUserDetails) -> AdminUserDetail:
    return AdminUserDetail(
        **_item(details.user).model_dump(),
        last_active_at=details.last_active_at,
        active_sessions=details.active_sessions,
    )


@router.get("")
async def list_users(
    service: ServiceDep,
    status: UserStatus | None = None,
    q: Annotated[str | None, Query(max_length=MAX_QUERY_LENGTH)] = None,
    limit: Annotated[int, Query(ge=1, le=MAX_LIMIT)] = DEFAULT_LIMIT,
    cursor: Annotated[str | None, Query(max_length=128)] = None,
) -> AdminUserPage:
    page = await service.list_page(status=status, q=q, limit=limit, cursor=cursor)
    return AdminUserPage(items=[_item(u) for u in page.items], next_cursor=page.next_cursor)


@router.get("/{user_id}")
async def get_user(user_id: str, service: ServiceDep) -> AdminUserDetail:
    return _detail(await service.get(parse_user_id(user_id)))


@router.post("/{user_id}/disable", dependencies=[Depends(admin_status_change_rate_limit)])
async def disable_user(user_id: str, admin: AdminUser, service: ServiceDep) -> AdminUserDetail:
    return _detail(await service.disable(admin.id, parse_user_id(user_id)))


@router.post("/{user_id}/enable", dependencies=[Depends(admin_status_change_rate_limit)])
async def enable_user(user_id: str, admin: AdminUser, service: ServiceDep) -> AdminUserDetail:
    return _detail(await service.enable(admin.id, parse_user_id(user_id)))
