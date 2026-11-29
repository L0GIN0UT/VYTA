import uuid
from datetime import datetime
from typing import Annotated, Literal

from pydantic import BaseModel, BeforeValidator, ConfigDict, Field

from app.core.emails import MAX_EMAIL_LENGTH, normalize_email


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


class RegisterRequest(_Strict):
    # Length policies are enforced in the service so they yield the contract's domain errors
    # (over-long invite_code -> invite_invalid, bad password length -> weak_password).
    invite_code: str
    email: Email
    password: str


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
