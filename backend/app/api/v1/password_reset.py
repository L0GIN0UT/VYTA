from typing import Any

from fastapi import APIRouter, BackgroundTasks, Depends, Response

from app.api.deps import (
    AuthRateLimitsDep,
    MailSenderDep,
    PasswordServiceDep,
    no_store,
    send_after_response,
)
from app.schemas.auth import (
    CodeVerifyRequest,
    ForgotRequest,
    PasswordResetRequest,
    ResetTokenOut,
)

# Public (unauthenticated) endpoints: the e-mailed code (then the reset token) is the credential.
router = APIRouter(prefix="/auth", tags=["auth"])


@router.post("/password/forgot", status_code=202)
async def forgot(
    body: ForgotRequest,
    service: PasswordServiceDep,
    limits: AuthRateLimitsDep,
    sender: MailSenderDep,
    background: BackgroundTasks,
) -> dict[str, Any]:
    await limits.check_code_start_ip(register=False)
    mail = await service.forgot(email=body.email, address_gate=limits.address_gate(body.email))
    send_after_response(background, sender, mail)
    return {}


@router.post("/password/verify", dependencies=[Depends(no_store)])
async def verify(
    body: CodeVerifyRequest, service: PasswordServiceDep, limits: AuthRateLimitsDep
) -> ResetTokenOut:
    await limits.check_code_verify(body.email)
    token = await service.verify_reset(email=body.email, code=body.code)
    return ResetTokenOut(reset_token=token.token, expires_in_s=token.expires_in_s)


@router.post("/password/reset", status_code=204)
async def reset(
    body: PasswordResetRequest, service: PasswordServiceDep, limits: AuthRateLimitsDep
) -> Response:
    await limits.check_token_redeem()
    await service.reset(reset_token=body.reset_token, new_password=body.new_password)
    return Response(status_code=204)
