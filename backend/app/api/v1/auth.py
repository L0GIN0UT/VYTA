from typing import Any

from fastapi import APIRouter, BackgroundTasks, Depends, Response

from app.api.deps import (
    AuthRateLimitsDep,
    AuthServiceDep,
    MailSenderDep,
    RegistrationServiceDep,
    no_store,
    send_after_response,
)
from app.schemas.auth import (
    CodeVerifyRequest,
    LoginRequest,
    RefreshRequest,
    RegisterCompleteRequest,
    RegisterStartRequest,
    RegistrationTokenOut,
    SessionOut,
    session_out,
)

router = APIRouter(prefix="/auth", tags=["auth"])


@router.post("/register/start", status_code=202)
async def register_start(
    body: RegisterStartRequest,
    service: RegistrationServiceDep,
    limits: AuthRateLimitsDep,
    sender: MailSenderDep,
    background: BackgroundTasks,
) -> dict[str, Any]:
    await limits.check_code_start_ip(register=True)
    mail = await service.start(
        invite_code=body.invite_code,
        email=body.email,
        address_gate=limits.address_gate(body.email),
    )
    send_after_response(background, sender, mail)
    return {}


@router.post("/register/verify", dependencies=[Depends(no_store)])
async def register_verify(
    body: CodeVerifyRequest, service: RegistrationServiceDep, limits: AuthRateLimitsDep
) -> RegistrationTokenOut:
    await limits.check_code_verify(body.email)
    token = await service.verify(email=body.email, code=body.code)
    return RegistrationTokenOut(registration_token=token.token, expires_in_s=token.expires_in_s)


@router.post("/register/complete", status_code=201, dependencies=[Depends(no_store)])
async def register_complete(
    body: RegisterCompleteRequest, service: RegistrationServiceDep, limits: AuthRateLimitsDep
) -> SessionOut:
    await limits.check_token_redeem()
    issued = await service.complete(
        registration_token=body.registration_token, password=body.password
    )
    return session_out(issued)


@router.post("/login")
async def login(
    body: LoginRequest, service: AuthServiceDep, limits: AuthRateLimitsDep
) -> SessionOut:
    # The e-mail is only known after body parsing, hence an explicit call, not a dependency.
    await limits.check_login(body.email)
    return session_out(await service.login(email=body.email, password=body.password))


@router.post("/refresh")
async def refresh(body: RefreshRequest, service: AuthServiceDep) -> SessionOut:
    return session_out(await service.refresh(refresh_token=body.refresh_token))


@router.post("/logout", status_code=204)
async def logout(body: RefreshRequest, service: AuthServiceDep) -> Response:
    await service.logout(refresh_token=body.refresh_token)
    return Response(status_code=204)
