"""Domain exceptions and their single mapping to RFC 9457 problem+json responses."""

from http import HTTPStatus
from typing import Any, Literal, cast

import structlog
from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

PROBLEM_JSON = "application/problem+json"
log = structlog.get_logger()
RESERVED_PROBLEM_KEYS = frozenset({"type", "title", "status", "code", "detail"})


class DomainError(Exception):
    status = 500
    code = "internal_error"
    title = "Internal error"

    def __init__(self, detail: str | None = None, headers: dict[str, str] | None = None) -> None:
        super().__init__(detail or self.title)
        self.detail = detail
        self.headers = headers
        # Extra problem+json members (machine-readable, never user data).
        self.extra: dict[str, Any] = {}


class InviteInvalid(DomainError):
    status, code, title = 400, "invite_invalid", "Invite code is invalid"


class EmailTaken(DomainError):
    status, code, title = 409, "email_taken", "Email is already registered"


class WeakPassword(DomainError):
    status, code, title = 422, "weak_password", "Password must be 10 to 128 characters"


class InvalidCredentials(DomainError):
    status, code, title = 401, "invalid_credentials", "Invalid email or password"


class AccountDisabled(DomainError):
    status, code, title = 403, "account_disabled", "Account is disabled"


class TokenInvalid(DomainError):
    status, code, title = 401, "token_invalid", "Token is invalid or expired"

    def __init__(self, detail: str | None = None, headers: dict[str, str] | None = None) -> None:
        super().__init__(detail, headers or {"WWW-Authenticate": "Bearer"})


class UserGone(TokenInvalid):
    """The authenticated account was deleted while the request was in flight."""


class RefreshReused(DomainError):
    status, code, title = 401, "refresh_reused", "Refresh token was already used"


class Forbidden(DomainError):
    status, code, title = 403, "forbidden", "Forbidden"


class NotFound(DomainError):
    status, code, title = 404, "not_found", "Not found"


class InvalidCursor(DomainError):
    status, code, title = 422, "invalid_cursor", "Invalid pagination cursor"


class CursorReset(DomainError):
    """Cursor is invalid for this server state (ahead after a restore, or the epoch changed):
    the client must re-pull from scratch. `reason` is a machine-readable problem member."""

    status, code, title = 409, "cursor_reset", "Sync cursor must be reset"

    def __init__(self, reason: Literal["epoch_changed", "ahead"] | None = None) -> None:
        super().__init__()
        if reason is not None:
            self.extra = {"reason": reason}


class BatchInvalid(DomainError):
    status, code, title = 422, "validation_error", "Request validation failed"


class SyncBusy(DomainError):
    """Another push of the same user is still running (the client retries later)."""

    status, code, title = 429, "sync_busy", "A sync push is already in progress"

    def __init__(self, retry_after_s: int) -> None:
        super().__init__(headers={"Retry-After": str(retry_after_s)})


class SyncUnavailable(DomainError):
    """Transient database contention (lock timeout, deadlock, serialization failure)."""

    status, code, title = 503, "sync_unavailable", "Sync is temporarily unavailable"

    def __init__(self, retry_after_s: int) -> None:
        super().__init__(headers={"Retry-After": str(retry_after_s)})


class InvalidGtin(DomainError):
    status, code, title = 422, "invalid_gtin", "Barcode is not a valid GTIN"


class FoodNotFound(DomainError):
    status, code, title = 404, "food_not_found", "Food not found"


class UpstreamUnavailable(DomainError):
    """The product source (Open Food Facts) cannot answer now; nothing was cached."""

    status, code, title = 503, "upstream_unavailable", "Product source is temporarily unavailable"

    def __init__(self, retry_after_s: int) -> None:
        # Never cached: an outage must not stick in a client or proxy cache.
        super().__init__(headers={"Retry-After": str(retry_after_s), "Cache-Control": "no-store"})


class TemporarilyUnavailable(DomainError):
    """Generic transient contention (e.g. a lock timeout): retry later."""

    status, code, title = 503, "temporarily_unavailable", "Temporarily unavailable, retry later"

    def __init__(self, retry_after_s: int) -> None:
        super().__init__(headers={"Retry-After": str(retry_after_s)})


class ModerationConflict(DomainError):
    """The moderator decided on a stale version of the food (it changed in the meantime)."""

    status, code, title = 409, "moderation_conflict", "The food was changed; reload and retry"


class EmailCodeInvalid(DomainError):
    """Uniform for wrong, expired, used and over-attempted codes (and disabled accounts)."""

    status, code, title = 400, "code_invalid", "Code is invalid or expired"


class RegistrationTokenInvalid(DomainError):
    """Unknown, used, expired registration token (or its invite/e-mail no longer qualifies)."""

    status, code, title = 400, "registration_token_invalid", "Registration token is invalid"


class ResetTokenInvalid(DomainError):
    status, code, title = 400, "reset_token_invalid", "Reset token is invalid"


class EmailCodeCooldown(DomainError):
    """A new code was requested too soon after the previous one."""

    status, code, title = 429, "code_cooldown", "Wait before requesting another code"

    def __init__(self, retry_after_s: int) -> None:
        super().__init__(headers={"Retry-After": str(retry_after_s)})


class UserDisabled(DomainError):
    """The target account is disabled (e.g. no password-reset code is issued for it)."""

    status, code, title = 409, "user_disabled", "The account is disabled"


class LastAdmin(DomainError):
    status, code, title = 409, "last_admin", "The last active administrator cannot be removed"


class CannotModifySelf(DomainError):
    status, code, title = 409, "cannot_modify_self", "You cannot do this to your own account"


class PasswordMismatch(DomainError):
    # 403, not 401: the session is valid, only the re-confirmation failed (a 401 would make the
    # client drop its tokens and log the user out).
    status, code, title = 403, "invalid_password", "Password is incorrect"


class RateLimited(DomainError):
    status, code, title = 429, "rate_limited", "Too many requests"

    def __init__(self, retry_after_s: int) -> None:
        super().__init__(headers={"Retry-After": str(retry_after_s)})


def problem(
    status: int,
    code: str,
    title: str,
    detail: str | None = None,
    headers: dict[str, str] | None = None,
    **extra: Any,
) -> JSONResponse:
    clash = RESERVED_PROBLEM_KEYS & extra.keys()
    if clash:
        raise ValueError(f"problem extra members must not override {sorted(clash)}")
    body: dict[str, Any] = {"type": "about:blank", "title": title, "status": status, "code": code}
    if detail is not None:
        body["detail"] = detail
    body.update(extra)
    return JSONResponse(body, status_code=status, media_type=PROBLEM_JSON, headers=headers)


async def _domain_error(_: Request, exc: Exception) -> JSONResponse:
    exc = cast(DomainError, exc)
    return problem(exc.status, exc.code, exc.title, exc.detail, exc.headers, **exc.extra)


async def _validation_error(_: Request, exc: Exception) -> JSONResponse:
    exc = cast(RequestValidationError, exc)
    # Deliberately drops `input`/`ctx`: they can echo passwords or tokens back to the client.
    errors = [{"loc": [str(p) for p in e["loc"]], "msg": e["msg"]} for e in exc.errors()]
    return problem(422, "validation_error", "Request validation failed", errors=errors)


_HTTP_CODES = {401: "token_invalid", 403: "forbidden", 404: "not_found", 405: "method_not_allowed"}


def _status_title(status: int) -> str:
    try:
        return HTTPStatus(status).phrase
    except ValueError:
        return "Error"


async def _http_error(_: Request, exc: Exception) -> JSONResponse:
    exc = cast(StarletteHTTPException, exc)
    code = _HTTP_CODES.get(exc.status_code, "http_error")
    headers = dict(exc.headers) if exc.headers else None
    return problem(exc.status_code, code, _status_title(exc.status_code), headers=headers)


async def _unhandled(_: Request, exc: Exception) -> JSONResponse:
    log.error("unhandled_exception", exc_info=exc)
    return problem(500, "internal_error", "Internal error")


def register_error_handlers(app: FastAPI) -> None:
    app.add_exception_handler(DomainError, _domain_error)
    app.add_exception_handler(RequestValidationError, _validation_error)
    app.add_exception_handler(StarletteHTTPException, _http_error)
    app.add_exception_handler(Exception, _unhandled)
