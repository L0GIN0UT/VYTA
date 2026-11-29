from typing import Annotated

from fastapi import APIRouter, Depends, Query, Response

from app.api.admin_limits import admin_rate_limit
from app.api.deps import AdminUser, ClockDep, SessionDep, require_admin
from app.schemas.invite import InviteCreate, InviteCreated, InviteItem, InvitePage
from app.services.invites import InviteService

# The router-level dependency guarantees no route here can be added without the admin check.
router = APIRouter(
    prefix="/admin/invites",
    tags=["admin"],
    dependencies=[Depends(require_admin), Depends(admin_rate_limit)],
)


@router.post("", status_code=201)
async def create_invite(
    admin: AdminUser,
    session: SessionDep,
    clock: ClockDep,
    body: InviteCreate | None = None,
) -> InviteCreated:
    params = body or InviteCreate()
    invite, code = await InviteService(session, clock).create(
        admin=admin, expires_in_days=params.expires_in_days, note=params.note
    )
    return InviteCreated(id=invite.id, code=code, expires_at=invite.expires_at, note=invite.note)


@router.get("")
async def list_invites(
    session: SessionDep,
    clock: ClockDep,
    limit: Annotated[int, Query(ge=1, le=100)] = 50,
    cursor: Annotated[str | None, Query(max_length=128)] = None,
) -> InvitePage:
    page = await InviteService(session, clock).list_page(limit=limit, cursor=cursor)
    return InvitePage(
        items=[
            InviteItem(
                id=row.invite.id,
                note=row.invite.note,
                created_at=row.invite.created_at,
                expires_at=row.invite.expires_at,
                status=row.status,
                used_by_email=row.used_by_email,
            )
            for row in page.items
        ],
        next_cursor=page.next_cursor,
    )


@router.delete("/{invite_id}", status_code=204)
async def revoke_invite(invite_id: str, session: SessionDep, clock: ClockDep) -> Response:
    # Path is a plain string: a malformed id is a 404 (no such invite), not a 422.
    await InviteService(session, clock).revoke(invite_id)
    return Response(status_code=204)
