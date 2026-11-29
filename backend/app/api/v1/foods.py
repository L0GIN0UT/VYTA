"""Catalog endpoints: barcode lookup, id resolution, search (docs/api/catalog.md)."""

import hashlib
import uuid
from typing import Annotated

import structlog
from fastapi import APIRouter, BackgroundTasks, Depends, Header, Path, Query, Request, Response
from pydantic import BaseModel

from app.api.deps import CurrentUser, RateLimiterDep, SessionDep, SettingsDep
from app.core.errors import BatchInvalid, FoodNotFound, InvalidGtin, RateLimited
from app.core.gtin import GtinError, parse_gtin
from app.core.text import is_clean_text
from app.schemas.catalog import (
    FoodFound,
    FoodNeedsReview,
    FoodsByIds,
    FoodSearchResponse,
    Prefill,
    PrefillPer100,
)
from app.services.catalog.by_ids import foods_by_ids
from app.services.catalog.lookup import CatalogLookup, Found, NeedsReview
from app.services.catalog.search import decode_cursor, encode_cursor, search_foods
from app.services.catalog.wire import food_dto, load_units

log = structlog.get_logger()
router = APIRouter(prefix="/foods", tags=["catalog"])

MAX_GTIN_PARAM = 64  # longer than any GTIN: oversized input is a 422 invalid_gtin, not a 404
QUERY_MIN_LENGTH = 2
QUERY_MAX_LENGTH = 64
SEARCH_DEFAULT_LIMIT = 20
SEARCH_MAX_LIMIT = 50
CACHE_REVALIDATE = "private, no-cache"
CACHE_NEVER = "no-store"


def get_catalog(request: Request) -> CatalogLookup:
    catalog: CatalogLookup = request.app.state.catalog
    return catalog


CatalogDep = Annotated[CatalogLookup, Depends(get_catalog)]


async def _limit(
    limiter: RateLimiterDep, kind: str, user: CurrentUser, limit: int, window_s: int
) -> None:
    result = await limiter.hit(f"catalog-{kind}:{user.id}", limit=limit, window_s=window_s)
    if not result.allowed:
        raise RateLimited(result.retry_after_s)


async def barcode_rate_limit(
    limiter: RateLimiterDep, user: CurrentUser, settings: SettingsDep
) -> None:
    s = settings
    await _limit(
        limiter, "barcode", user, s.CATALOG_BARCODE_RATE_LIMIT, s.CATALOG_BARCODE_RATE_WINDOW_S
    )


async def ids_rate_limit(limiter: RateLimiterDep, user: CurrentUser, settings: SettingsDep) -> None:
    s = settings
    await _limit(limiter, "ids", user, s.CATALOG_IDS_RATE_LIMIT, s.CATALOG_IDS_RATE_WINDOW_S)


async def search_rate_limit(
    limiter: RateLimiterDep, user: CurrentUser, settings: SettingsDep
) -> None:
    s = settings
    await _limit(
        limiter, "search", user, s.CATALOG_SEARCH_RATE_LIMIT, s.CATALOG_SEARCH_RATE_WINDOW_S
    )


def _etag(body: BaseModel) -> str:
    digest = hashlib.sha256(body.model_dump_json().encode()).hexdigest()[:32]
    return f'W/"{digest}"'


def _matches(if_none_match: str | None, etag: str) -> bool:
    if if_none_match is None:
        return False
    wanted = etag.removeprefix("W/")
    tags = [t.strip().removeprefix("W/") for t in if_none_match.split(",")]
    return "*" in tags or wanted in tags


@router.get(
    "/by-gtin/{gtin}",
    dependencies=[Depends(barcode_rate_limit)],
    response_model=FoodFound | FoodNeedsReview,
    responses={304: {"description": "Not modified"}},
)
async def by_gtin(
    gtin: Annotated[str, Path(max_length=MAX_GTIN_PARAM)],
    user: CurrentUser,
    session: SessionDep,
    catalog: CatalogDep,
    background: BackgroundTasks,
    response: Response,
    if_none_match: Annotated[str | None, Header()] = None,
) -> FoodFound | FoodNeedsReview | Response:
    try:
        parsed = parse_gtin(gtin)
    except GtinError as exc:
        raise InvalidGtin from exc
    user_id = user.id
    # Release the pooled connection now: the lookup may wait seconds for Open Food Facts and
    # uses its own short sessions.
    await session.commit()
    result = await catalog.by_gtin(user_id, parsed)
    if isinstance(result, NeedsReview):
        response.headers["Cache-Control"] = CACHE_NEVER
        return _needs_review(parsed.gtin14, result)
    if not isinstance(result, Found):
        raise FoodNotFound
    if result.refresh_due:
        background.add_task(catalog.refresh, parsed)
    body = FoodFound(food=food_dto(result.food, result.units, user_id))
    etag = _etag(body)
    headers = {"ETag": etag, "Cache-Control": CACHE_REVALIDATE}
    if _matches(if_none_match, etag):
        return Response(status_code=304, headers=headers)
    response.headers.update(headers)
    return body


def _needs_review(gtin14: str, result: NeedsReview) -> FoodNeedsReview:
    payload = result.payload
    return FoodNeedsReview(
        gtin=gtin14,
        prefill=Prefill(
            name=payload.get("name"),
            brand=payload.get("brand"),
            per100=PrefillPer100.model_validate(payload.get("per100") or {}),
        ),
        flags=list(payload.get("flags") or []),
    )


def _parse_ids(raw: str, max_ids: int) -> list[uuid.UUID]:
    parts = [p.strip() for p in raw.split(",")]
    if not parts or len(parts) > max_ids or any(not p for p in parts):
        raise BatchInvalid(f"ids must hold 1 to {max_ids} comma-separated uuids")
    try:
        parsed = [uuid.UUID(p) for p in parts]
    except ValueError as exc:
        raise BatchInvalid("ids must be uuids") from exc
    return list(dict.fromkeys(parsed))  # dedupe, keep request order


@router.get("", dependencies=[Depends(ids_rate_limit)])
async def foods_by_id(
    ids: Annotated[str, Query(max_length=4096)],
    user: CurrentUser,
    session: SessionDep,
    settings: SettingsDep,
) -> FoodsByIds:
    wanted = _parse_ids(ids, settings.CATALOG_IDS_MAX)
    found, missing = await foods_by_ids(session, user.id, wanted)
    units = await load_units(session, [f.id for f in found])
    return FoodsByIds(
        foods=[food_dto(f, units.get(f.id, []), user.id) for f in found], missing=missing
    )


@router.get("/search", dependencies=[Depends(search_rate_limit)])
async def search(
    q: Annotated[str, Query(max_length=256)],
    user: CurrentUser,
    session: SessionDep,
    limit: Annotated[int, Query(ge=1, le=SEARCH_MAX_LIMIT)] = SEARCH_DEFAULT_LIMIT,
    cursor: Annotated[str | None, Query(max_length=256)] = None,
) -> FoodSearchResponse:
    text = q.strip()
    if not QUERY_MIN_LENGTH <= len(text) <= QUERY_MAX_LENGTH or not is_clean_text(text):
        raise BatchInvalid(f"q must be {QUERY_MIN_LENGTH} to {QUERY_MAX_LENGTH} clean characters")
    page = await search_foods(session, user.id, text, limit, decode_cursor(cursor))
    units = await load_units(session, [f.id for f in page.foods])
    return FoodSearchResponse(
        foods=[food_dto(f, units.get(f.id, []), user.id) for f in page.foods],
        next_cursor=None if page.next_offset is None else encode_cursor(page.next_offset),
    )
