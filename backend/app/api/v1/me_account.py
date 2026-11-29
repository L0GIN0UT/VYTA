import structlog
from fastapi import APIRouter, Request, Response
from pydantic import BaseModel, ConfigDict, Field
from sqlalchemy.exc import DBAPIError

from app.api.deps import (
    ClockDep,
    CurrentUser,
    RateLimiterDep,
    SessionDep,
    SessionmakerDep,
    SettingsDep,
    client_ip,
)
from app.core import security
from app.core.errors import PasswordMismatch, RateLimited
from app.services.account.deletion import AccountDeleter
from app.services.account.ledger import DeletionLedger
from app.services.file_deletions import LocalFileStore, delete_files_now

log = structlog.get_logger()

router = APIRouter(prefix="/me", tags=["me"])


class DeleteAccountRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    password: str = Field(max_length=1024)


@router.post("/delete", status_code=204)
async def delete_account(
    request: Request,
    body: DeleteAccountRequest,
    user: CurrentUser,
    session: SessionDep,
    sessionmaker: SessionmakerDep,
    settings: SettingsDep,
    clock: ClockDep,
    limiter: RateLimiterDep,
) -> Response:
    user_id = user.id
    password_hash = user.password_hash
    # Rate limits first (per user and per IP), then Argon2: a guessing loop costs nothing here.
    ip = client_ip(request, settings)
    for key in (f"account-delete:{user_id}", f"account-delete-ip:{ip}"):
        result = await limiter.hit(
            key,
            limit=settings.ACCOUNT_DELETE_RATE_LIMIT,
            window_s=settings.ACCOUNT_DELETE_RATE_WINDOW_S,
        )
        if not result.allowed:
            raise RateLimited(result.retry_after_s)
    await session.rollback()  # no connection or lock held while Argon2 runs
    if not await security.verify_password(password_hash, body.password):
        raise PasswordMismatch
    deleter = AccountDeleter(
        sessionmaker,
        lock_timeout_ms=settings.SYNC_LOCK_TIMEOUT_MS,
        retry_after_s=settings.SYNC_RETRY_AFTER_S,
        ledger=DeletionLedger(settings.ACCOUNT_DELETION_LEDGER_DIR),
        now=clock,
    )
    outcome = await deleter.delete(user_id)
    if outcome.storage_keys and settings.FILE_STORAGE_DIR is not None:
        try:
            await delete_files_now(
                sessionmaker,
                LocalFileStore(settings.FILE_STORAGE_DIR),
                outcome.storage_keys,
                clock(),
            )
        except (DBAPIError, OSError, ValueError) as exc:
            # The account is already gone; the drain job removes whatever is still queued.
            log.warning("account_files_deferred", error=type(exc).__name__)
    return Response(status_code=204)
