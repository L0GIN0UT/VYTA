"""Catalog search: Russian full-text (stemming) OR trigram word similarity (typos).

Only visible foods are searched (see visibility.py). The query is never interpolated into SQL and
`%`, `_`, `\\` have no special meaning: the text goes through plainto_tsquery and trigram
similarity, not LIKE.
"""

import base64
import binascii
import json
import uuid
from dataclasses import dataclass

from pydantic import BaseModel, ConfigDict, StrictInt, ValidationError
from sqlalchemy import ColumnElement, case, func, literal, literal_column, or_, select, text
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import InvalidCursor
from app.models import Food, FoodSource
from app.services.catalog.visibility import visible_to

# Shared with the generated column foods.search_text: lower-case, e-diaeresis folded to e.
YO, YE = "ё", "е"
# word_similarity(query, name) of a one-letter typo in a word of 5-8 letters is about 0.4;
# pg_trgm's default (0.6) misses it, unrelated words stay well below 0.3.
WORD_SIMILARITY_THRESHOLD = 0.35
# The user's own foods come first among equals: a boost of half the maximum similarity.
OWN_BOOST = 0.5
# Curated generic foods ("Гречка отварная") rank above store products ("Гречка Бренд ядрица") for a
# generic query, but below the user's own foods and any clearly better text match (ADR-0014).
REFERENCE_BOOST = 0.3
SEARCH_MAX_TOTAL = 200
CURSOR_VERSION = 1
_RUSSIAN: ColumnElement[str] = literal_column("'russian'::regconfig")


def normalize_query(q: str) -> str:
    return q.strip().lower().replace(YO, YE)


class _Cursor(BaseModel):
    model_config = ConfigDict(extra="forbid", frozen=True)

    v: StrictInt
    o: StrictInt


def encode_cursor(offset: int) -> str:
    raw = json.dumps({"v": CURSOR_VERSION, "o": offset}, separators=(",", ":")).encode()
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


def decode_cursor(cursor: str | None) -> int:
    if cursor is None:
        return 0
    try:
        padded = cursor + "=" * (-len(cursor) % 4)
        parsed = _Cursor.model_validate_json(
            base64.b64decode(padded, altchars=b"-_", validate=True)
        )
    except (binascii.Error, ValueError, ValidationError) as exc:
        raise InvalidCursor from exc
    if parsed.v != CURSOR_VERSION or not 0 <= parsed.o < SEARCH_MAX_TOTAL:
        raise InvalidCursor
    return parsed.o


@dataclass(frozen=True)
class SearchPage:
    foods: list[Food]
    next_offset: int | None


async def search_foods(
    session: AsyncSession, user_id: uuid.UUID, q: str, limit: int, offset: int
) -> SearchPage:
    query = normalize_query(q)
    tsquery = func.plainto_tsquery(_RUSSIAN, query)
    similarity = func.word_similarity(literal(query), Food.search_text)
    own_boost = case((Food.created_by == user_id, OWN_BOOST), else_=0.0)
    reference_boost = case((Food.source == FoodSource.REFERENCE, REFERENCE_BOOST), else_=0.0)
    score = func.ts_rank(Food.search_vector, tsquery) + similarity + own_boost + reference_boost
    await session.execute(
        text("SELECT set_config('pg_trgm.word_similarity_threshold', :t, true)"),
        {"t": str(WORD_SIMILARITY_THRESHOLD)},
    )
    window = min(limit, SEARCH_MAX_TOTAL - offset)
    rows = list(
        await session.scalars(
            select(Food)
            .where(
                visible_to(user_id),
                or_(
                    Food.search_vector.bool_op("@@")(tsquery),
                    literal(query).bool_op("<%")(Food.search_text),
                ),
            )
            .order_by(score.desc(), Food.id)
            .offset(offset)
            .limit(window + 1)
        )
    )
    has_more = len(rows) > window
    next_offset = offset + window if has_more and offset + window < SEARCH_MAX_TOTAL else None
    return SearchPage(rows[:window], next_offset)
