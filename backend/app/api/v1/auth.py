from fastapi import APIRouter, Depends, Response

from app.api.deps import AuthRateLimitsDep, AuthServiceDep, register_rate_limit
from app.schemas.auth import (
    LoginRequest,
    RefreshRequest,
    RegisterRequest,
    SessionOut,
    UserOut,
)
from app.services.auth import IssuedSession

router = APIRouter(prefix="/auth", tags=["auth"])


def _session_out(issued: IssuedSession) -> SessionOut:
    return SessionOut(
        access_token=issued.access_token,
        refresh_token=issued.refresh_token,
        expires_in=issued.expires_in,
        user=UserOut(id=issued.user.id, email=issued.user.email, role=issued.user.role.value),
    )


@router.post("/register", status_code=201, dependencies=[Depends(register_rate_limit)])
async def register(body: RegisterRequest, service: AuthServiceDep) -> SessionOut:
    issued = await service.register(
        invite_code=body.invite_code, email=body.email, password=body.password
    )
    return _session_out(issued)


@router.post("/login")
async def login(
    body: LoginRequest, service: AuthServiceDep, limits: AuthRateLimitsDep
) -> SessionOut:
    # The e-mail is only known after body parsing, hence an explicit call, not a dependency.
    await limits.check_login(body.email)
    return _session_out(await service.login(email=body.email, password=body.password))


@router.post("/refresh")
async def refresh(body: RefreshRequest, service: AuthServiceDep) -> SessionOut:
    return _session_out(await service.refresh(refresh_token=body.refresh_token))


@router.post("/logout", status_code=204)
async def logout(body: RefreshRequest, service: AuthServiceDep) -> Response:
    await service.logout(refresh_token=body.refresh_token)
    return Response(status_code=204)
