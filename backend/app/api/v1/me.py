from typing import Any

from fastapi import APIRouter, BackgroundTasks, Depends

from app.api.deps import (
    AuthRateLimitsDep,
    CurrentUser,
    MailSenderDep,
    PasswordServiceDep,
    no_store,
    send_after_response,
)
from app.schemas.auth import (
    EmptyRequest,
    MeOut,
    PasswordChangeStartRequest,
    PasswordCodeCompleteRequest,
    SessionOut,
    session_out,
)
from app.services.password_flows import PURPOSE_CHANGE, PURPOSE_RESET

router = APIRouter(tags=["me"])


@router.get("/me")
async def me(user: CurrentUser) -> MeOut:
    return MeOut(id=user.id, email=user.email, role=user.role.value, created_at=user.created_at)


@router.post("/me/password/start", status_code=202)
async def password_start(
    body: PasswordChangeStartRequest,
    user: CurrentUser,
    service: PasswordServiceDep,
    limits: AuthRateLimitsDep,
    sender: MailSenderDep,
    background: BackgroundTasks,
) -> dict[str, Any]:
    await limits.check_me_password(user.id, phase="start")
    mail = await service.change_start(user=user, current_password=body.current_password)
    send_after_response(background, sender, mail)
    return {}


@router.post("/me/password/complete", dependencies=[Depends(no_store)])
async def password_complete(
    body: PasswordCodeCompleteRequest,
    user: CurrentUser,
    service: PasswordServiceDep,
    limits: AuthRateLimitsDep,
) -> SessionOut:
    await limits.check_me_password(user.id, phase="complete")
    issued = await service.complete(
        user=user, code=body.code, new_password=body.new_password, purpose=PURPOSE_CHANGE
    )
    return session_out(issued)


@router.post("/me/password/forgot-start", status_code=202)
async def password_forgot_start(
    body: EmptyRequest,
    user: CurrentUser,
    service: PasswordServiceDep,
    limits: AuthRateLimitsDep,
    sender: MailSenderDep,
    background: BackgroundTasks,
) -> dict[str, Any]:
    del body  # the empty object only pins the request shape
    await limits.check_me_password(user.id, phase="start")
    mail = await service.forgot_start(user=user)
    send_after_response(background, sender, mail)
    return {}


@router.post("/me/password/complete-forgot", dependencies=[Depends(no_store)])
async def password_complete_forgot(
    body: PasswordCodeCompleteRequest,
    user: CurrentUser,
    service: PasswordServiceDep,
    limits: AuthRateLimitsDep,
) -> SessionOut:
    await limits.check_me_password(user.id, phase="complete")
    issued = await service.complete(
        user=user, code=body.code, new_password=body.new_password, purpose=PURPOSE_RESET
    )
    return session_out(issued)
