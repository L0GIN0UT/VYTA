from typing import Annotated, Literal

from fastapi import APIRouter, Depends, Query
from fastapi.responses import StreamingResponse

from app.api.deps import (
    ClockDep,
    CurrentUser,
    RateLimiterDep,
    SessionDep,
    SessionmakerDep,
    SettingsDep,
)
from app.core.errors import BatchInvalid, RateLimited
from app.services.export.stream import ExportStreamConfig, stream_csv_export, stream_json_export

router = APIRouter(prefix="/me", tags=["me"])

JSON_MEDIA_TYPE = "application/json"
CSV_MEDIA_TYPE = "text/csv; charset=utf-8"


async def export_rate_limit(
    limiter: RateLimiterDep, user: CurrentUser, settings: SettingsDep
) -> None:
    # Checked before the stream opens: a rejected request costs no database work.
    result = await limiter.hit(
        f"export:{user.id}",
        limit=settings.EXPORT_RATE_LIMIT,
        window_s=settings.EXPORT_RATE_WINDOW_S,
    )
    if not result.allowed:
        raise RateLimited(result.retry_after_s)


@router.get("/export", dependencies=[Depends(export_rate_limit)])
async def export_data(
    user: CurrentUser,
    session: SessionDep,
    sessionmaker: SessionmakerDep,
    settings: SettingsDep,
    clock: ClockDep,
    export_format: Annotated[Literal["json", "csv"], Query(alias="format")] = "json",
    dataset: Annotated[Literal["diary", "water", "weight"] | None, Query()] = None,
) -> StreamingResponse:
    """The caller's own data; the owner is always the authenticated user."""
    if (export_format == "csv") != (dataset is not None):
        raise BatchInvalid("dataset is required for csv and not allowed for json")
    user_id = user.id
    # Release the auth transaction's connection: the stream opens its own session.
    await session.rollback()
    now = clock()
    config = ExportStreamConfig(
        sessionmaker,
        settings.EXPORT_STATEMENT_TIMEOUT_MS,
        settings.EXPORT_IDLE_TX_TIMEOUT_MS,
        settings.EXPORT_MAX_DURATION_S,
    )
    stamp = now.strftime("%Y%m%d")
    headers = {
        "Cache-Control": "no-store",
        "X-Content-Type-Options": "nosniff",
    }
    if dataset is not None:
        headers["Content-Disposition"] = f'attachment; filename="vyta-export-{stamp}-{dataset}.csv"'
        return StreamingResponse(
            stream_csv_export(config, user_id, dataset), media_type=CSV_MEDIA_TYPE, headers=headers
        )
    headers["Content-Disposition"] = f'attachment; filename="vyta-export-{stamp}.json"'
    return StreamingResponse(
        stream_json_export(config, user_id, now), media_type=JSON_MEDIA_TYPE, headers=headers
    )
