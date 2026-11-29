import uuid
from typing import Annotated

from fastapi import APIRouter, Depends, Query, Request

from app.api.deps import (
    ClockDep,
    CurrentUser,
    RateLimiterDep,
    SessionDep,
    SettingsDep,
)
from app.core.errors import BatchInvalid, RateLimited, SyncBusy
from app.schemas.sync import PullResponse, PushRequest, PushResponse
from app.services.sync.pull import pull_changes
from app.services.sync.push import PushService

router = APIRouter(prefix="/sync", tags=["sync"])


async def _limit(
    limiter: RateLimiterDep, kind: str, user: CurrentUser, limit: int, window_s: int
) -> None:
    result = await limiter.hit(f"sync-{kind}:{user.id}", limit=limit, window_s=window_s)
    if not result.allowed:
        raise RateLimited(result.retry_after_s)


async def push_rate_limit(
    limiter: RateLimiterDep, user: CurrentUser, settings: SettingsDep
) -> None:
    await _limit(
        limiter, "push", user, settings.SYNC_PUSH_RATE_LIMIT, settings.SYNC_PUSH_RATE_WINDOW_S
    )


async def pull_rate_limit(
    limiter: RateLimiterDep, user: CurrentUser, settings: SettingsDep
) -> None:
    await _limit(
        limiter, "pull", user, settings.SYNC_PULL_RATE_LIMIT, settings.SYNC_PULL_RATE_WINDOW_S
    )


@router.post("/push", dependencies=[Depends(push_rate_limit)], response_model_exclude_none=True)
async def push(
    request: Request,
    body: PushRequest,
    user: CurrentUser,
    session: SessionDep,
    settings: SettingsDep,
    clock: ClockDep,
) -> PushResponse:
    # The owner is always the authenticated user; nothing in the body can name another one.
    # One push per user at a time: a second one would only queue on the counter lock and tie up
    # a pool connection. In-process (single backend instance, like the rate limiter); the DB
    # lock timeout is the cross-process backstop.
    inflight: set[uuid.UUID] = request.app.state.sync_push_inflight
    user_id = user.id
    if user_id in inflight:
        raise SyncBusy(settings.SYNC_RETRY_AFTER_S)
    inflight.add(user_id)
    try:
        return await PushService(session, settings, user_id, clock()).push(body.ops)
    finally:
        inflight.discard(user_id)


@router.get("/pull", dependencies=[Depends(pull_rate_limit)])
async def pull(
    user: CurrentUser,
    session: SessionDep,
    settings: SettingsDep,
    cursor: Annotated[str | None, Query(max_length=256)] = None,
    limit: Annotated[int | None, Query()] = None,
) -> PullResponse:
    effective = settings.SYNC_PULL_DEFAULT_LIMIT if limit is None else limit
    if not 1 <= effective <= settings.SYNC_PULL_MAX_LIMIT:
        raise BatchInvalid(f"limit must be between 1 and {settings.SYNC_PULL_MAX_LIMIT}")
    return await pull_changes(session, user.id, cursor, effective)
