"""Builders shared by the catalog tests: GTINs, Open Food Facts payloads, direct DB inserts."""

import uuid
from datetime import datetime
from typing import Any

from fastapi import FastAPI
from sqlalchemy import select

from app.core.ids import uuid7
from app.models import Food, FoodSource, FoodStatus, FoodUnit, User
from app.services.sync.seq import allocate_seq

JSON = dict[str, Any]
T0 = 1_764_000_000_000


def with_check(body: str) -> str:
    """Append the GS1 mod-10 check digit (any length)."""
    total = sum(int(ch) * (3 if i % 2 == 0 else 1) for i, ch in enumerate(reversed(body)))
    return body + str((10 - total % 10) % 10)


def ean13(body12: str) -> str:
    return with_check(body12)


GTIN_A = ean13("460100000001")
GTIN_B = ean13("460100000002")
GTIN_C = ean13("460100000003")


def gtin14(ean: str) -> str:
    return ean.rjust(14, "0")


def off_product(**overrides: Any) -> JSON:
    """A plausible Russian yogurt (100 g: 120 kcal, P 5, F 7, C 9.6)."""
    base: JSON = {
        "product_name": "Йогурт",
        "brands": "Бренд, Другой",
        "countries_tags": ["en:russia"],
        "last_modified_t": 1_700_000_000,
        "serving_quantity": 125,
        "product_quantity": 500,
        "nutriments": {
            "energy-kcal_100g": 120.0,
            "proteins_100g": 5.0,
            "fat_100g": 7.0,
            "carbohydrates_100g": 9.6,
            "sugars_100g": 9.0,
            "salt_100g": 0.1,
        },
    }
    base.update(overrides)
    return base


def broken_off_product() -> JSON:
    """Known to OFF but without protein: needs review."""
    product = off_product(product_name="Сырок глазированный")
    del product["nutriments"]["proteins_100g"]
    return product


def mismatching_off_product() -> JSON:
    """All values present but the declared energy contradicts the macros: quarantined row."""
    product = off_product(product_name="Сомнительный напиток")
    product["nutriments"]["energy-kcal_100g"] = 10.0
    return product


async def user_id_of(app: FastAPI, email: str) -> uuid.UUID:
    async with app.state.sessionmaker() as session:
        found: uuid.UUID | None = await session.scalar(select(User.id).where(User.email == email))
    assert found is not None
    return found


async def insert_food(
    app: FastAPI,
    *,
    name: str = "Овсянка",
    owner: uuid.UUID | None = None,
    source: FoodSource | None = None,
    status: FoodStatus = FoodStatus.APPROVED,
    gtin: str | None = None,
    brand: str | None = None,
    kcal: float = 100.0,
    protein: float = 5.0,
    fat: float = 3.0,
    carbs: float = 15.0,
    fiber: float | None = None,
    fetched_at: datetime | None = None,
    locked_at: int | None = None,
    units: tuple[tuple[str, float], ...] = (),
    food_id: uuid.UUID | None = None,
    created_at: int = T0,
    external_id: str | None = None,
    quality_flags: list[str] | None = None,
) -> uuid.UUID:
    """Insert a catalog row directly (user foods get the sync columns the CHECKs require)."""
    resolved = source or (FoodSource.USER if owner else FoodSource.ADMIN)
    synced = resolved is FoodSource.USER
    fid = food_id or uuid7()
    async with app.state.sessionmaker() as session, session.begin():
        session.add(
            Food(
                id=fid,
                gtin=gtin,
                name=name,
                brand=brand,
                kcal=kcal,
                protein=protein,
                fat=fat,
                carbs=carbs,
                fiber=fiber,
                source=resolved,
                status=status,
                # ADR-0013: a user food is private/hidden or was offered to the catalog.
                share_requested=synced and status not in (FoodStatus.PRIVATE, FoodStatus.HIDDEN),
                created_by=owner,
                external_id=external_id
                or (f"usda:{fid.int % 10**9}" if resolved is FoodSource.REFERENCE else None),
                quality_flags=quality_flags or [],
                created_at=created_at,
                updated_at=created_at,
                server_seq=await allocate_seq(session, owner) if synced and owner else None,
                last_op_id=uuid7() if synced else None,
                fetched_at=fetched_at,
                locked_at=locked_at,
            )
        )
        await session.flush()
        for unit_name, grams in units:
            session.add(
                FoodUnit(
                    id=uuid7(),
                    food_id=fid,
                    owner_id=None,
                    name=unit_name,
                    grams=grams,
                    updated_at=created_at,
                )
            )
    return fid
