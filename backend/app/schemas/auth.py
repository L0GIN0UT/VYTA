import uuid
from datetime import datetime
from typing import Annotated, Literal

from pydantic import BaseModel, BeforeValidator, ConfigDict, Field

from app.core import security
from app.core.emails import MAX_EMAIL_LENGTH, normalize_email
from app.services.auth import IssuedSession


def _strict_email(value: object) -> object:
    return normalize_email(value, strict=True) if isinstance(value, str) else value


def _login_email(value: object) -> object:
    return normalize_email(value) if isinstance(value, str) else value


# Registration: normalized and format-validated (ValueError -> 422 validation_error).
Email = Annotated[str, BeforeValidator(_strict_email)]
# Login: same normalization, but a malformed address is just "invalid credentials".
LoginEmail = Annotated[str, BeforeValidator(_login_email)]


class _Strict(BaseModel):
    # Unknown fields (e.g. role, status, user_id) are rejected, never silently accepted.
    model_config = ConfigDict(extra="forbid")


class RegisterStartRequest(_Strict):
    # Over-long / malformed invite codes yield invite_invalid in the service.
    invite_code: str
    email: Email


class CodeVerifyRequest(_Strict):
    email: Email
    # Format is checked by comparison: any wrong value is just a wrong (counted) guess.
    code: str = Field(max_length=32)


class RegistrationTokenOut(BaseModel):
    registration_token: str
    expires_in_s: int


class ResetTokenOut(BaseModel):
    reset_token: str
    expires_in_s: int


class RegisterCompleteRequest(_Strict):
    registration_token: str = Field(max_length=security.TOKEN_MAX_LENGTH)
    # Length policy (weak_password) is the service's job; the body-size limit bounds the input.
    password: str


class ForgotRequest(_Strict):
    email: Email


class PasswordResetRequest(_Strict):
    reset_token: str = Field(max_length=security.TOKEN_MAX_LENGTH)
    new_password: str


class PasswordChangeStartRequest(_Strict):
    current_password: str = Field(max_length=1024)


class PasswordCodeCompleteRequest(_Strict):
    code: str = Field(max_length=32)
    new_password: str


class EmptyRequest(_Strict):
    pass


class AdminResetCodeOut(BaseModel):
    code: str
    expires_at: datetime


class LoginRequest(_Strict):
    email: LoginEmail = Field(max_length=MAX_EMAIL_LENGTH * 2)
    password: str = Field(max_length=1024)


class RefreshRequest(_Strict):
    refresh_token: str = Field(max_length=256)


class UserOut(BaseModel):
    id: uuid.UUID
    email: str
    role: Literal["user", "admin"]


class SessionOut(BaseModel):
    access_token: str
    refresh_token: str
    token_type: Literal["bearer"] = "bearer"  # noqa: S105
    expires_in: int
    user: UserOut


class MeOut(UserOut):
    created_at: datetime


def session_out(issued: IssuedSession) -> SessionOut:
    return SessionOut(
        access_token=issued.access_token,
        refresh_token=issued.refresh_token,
        expires_in=issued.expires_in,
        user=UserOut(id=issued.user.id, email=issued.user.email, role=issued.user.role.value),
    )
