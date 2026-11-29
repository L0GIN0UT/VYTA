"""GET /v1/foods?ids= and GET /v1/foods/search."""

import base64
import json
import uuid

import httpx
import pytest
from fastapi import FastAPI

from app.core.ids import uuid7
from app.models import FoodSource, FoodStatus
from tests.catalog_support import JSON, insert_food, user_id_of

H = dict[str, str]


async def ids_get(
    capi: httpx.AsyncClient, headers: H, ids: list[uuid.UUID | str]
) -> httpx.Response:
    return await capi.get("/v1/foods", params={"ids": ",".join(map(str, ids))}, headers=headers)


async def search(capi: httpx.AsyncClient, headers: H, q: str, **params: str | int) -> JSON:
    resp = await capi.get("/v1/foods/search", params={"q": q, **params}, headers=headers)
    assert resp.status_code == 200, resp.text
    body: JSON = resp.json()
    return body


def names(body: JSON) -> list[str]:
    return [f["name"] for f in body["foods"]]


# ---- ids ----


async def test_ids_require_auth(capi: httpx.AsyncClient) -> None:
    assert (await capi.get("/v1/foods", params={"ids": str(uuid7())})).status_code == 401


async def test_ids_return_found_and_missing_in_request_order(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI
) -> None:
    first = await insert_food(catalog_app, name="Первый", units=(("шт", 55.0),))
    second = await insert_food(catalog_app, name="Второй", source=FoodSource.OFF)
    ghost = uuid7()
    resp = await ids_get(capi, alice_c, [second, ghost, first, second])  # duplicate is deduped
    assert resp.status_code == 200
    body = resp.json()
    assert [f["id"] for f in body["foods"]] == [str(second), str(first)]
    assert body["missing"] == [str(ghost)]
    assert body["foods"][0]["attribution"]["license"] == "ODbL-1.0"
    assert body["foods"][1]["attribution"] is None
    assert [(u["name"], u["grams"]) for u in body["foods"][1]["units"]] == [("шт", 55.0)]


async def test_ids_missing_is_indistinguishable_for_hidden_foods(
    capi: httpx.AsyncClient, alice_c: H, bob_c: H, catalog_app: FastAPI
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    pending = await insert_food(catalog_app, owner=alice, status=FoodStatus.PENDING)
    quarantined = await insert_food(
        catalog_app, source=FoodSource.OFF, status=FoodStatus.PENDING, gtin="4607001234565"
    )
    hidden = await insert_food(catalog_app, status=FoodStatus.HIDDEN)
    ghost = uuid7()

    as_bob = (await ids_get(capi, bob_c, [pending, quarantined, hidden, ghost])).json()
    assert as_bob["foods"] == []
    assert as_bob["missing"] == [str(pending), str(quarantined), str(hidden), str(ghost)]

    as_alice = (await ids_get(capi, alice_c, [pending, quarantined, ghost])).json()
    assert [f["id"] for f in as_alice["foods"]] == [str(pending)]
    assert as_alice["foods"][0]["owned"] is True
    assert as_alice["foods"][0]["status"] == "pending"
    assert as_alice["missing"] == [str(quarantined), str(ghost)]


async def test_owned_flag_is_false_for_other_authors(
    capi: httpx.AsyncClient, alice_c: H, bob_c: H, catalog_app: FastAPI
) -> None:
    bob = await user_id_of(catalog_app, "bob@example.com")
    food = await insert_food(catalog_app, owner=bob)
    assert (await ids_get(capi, alice_c, [food])).json()["foods"][0]["owned"] is False
    assert (await ids_get(capi, bob_c, [food])).json()["foods"][0]["owned"] is True


async def test_ids_limit_is_100(capi: httpx.AsyncClient, alice_c: H) -> None:
    ok = await ids_get(capi, alice_c, [uuid7() for _ in range(100)])
    assert ok.status_code == 200
    assert len(ok.json()["missing"]) == 100
    too_many = await ids_get(capi, alice_c, [uuid7() for _ in range(101)])
    assert too_many.status_code == 422
    assert too_many.json()["code"] == "validation_error"


@pytest.mark.parametrize("raw", ["", "not-a-uuid", f"{uuid7()},", f"{uuid7()},,{uuid7()}", ","])
async def test_ids_reject_malformed_input(capi: httpx.AsyncClient, alice_c: H, raw: str) -> None:
    resp = await capi.get("/v1/foods", params={"ids": raw}, headers=alice_c)
    assert resp.status_code == 422


async def test_ids_requires_the_parameter(capi: httpx.AsyncClient, alice_c: H) -> None:
    assert (await capi.get("/v1/foods", headers=alice_c)).status_code == 422


@pytest.mark.parametrize("catalog_settings", [{"CATALOG_IDS_RATE_LIMIT": 1}])
async def test_ids_rate_limited(capi: httpx.AsyncClient, alice_c: H) -> None:
    assert (await ids_get(capi, alice_c, [uuid7()])).status_code == 200
    assert (await ids_get(capi, alice_c, [uuid7()])).status_code == 429


# ---- search ----


async def test_search_requires_auth(capi: httpx.AsyncClient) -> None:
    assert (await capi.get("/v1/foods/search", params={"q": "молоко"})).status_code == 401


async def test_search_finds_word_forms_typos_and_yo(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI
) -> None:
    for name in ("Молоко 3,2%", "Масло сливочное", "Сырок глазированный", "Мёд липовый", "Мука"):
        await insert_food(catalog_app, name=name)
    assert names(await search(capi, alice_c, "сырки")) == ["Сырок глазированный"]  # word form
    assert names(await search(capi, alice_c, "малоко"))[:1] == ["Молоко 3,2%"]  # typo
    assert "Масло сливочное" not in names(await search(capi, alice_c, "малоко"))
    assert names(await search(capi, alice_c, "мед")) == ["Мёд липовый"]  # е finds ё
    assert names(await search(capi, alice_c, "МЁД")) == ["Мёд липовый"]  # ё finds ё, any case
    assert names(await search(capi, alice_c, "мука")) == ["Мука"]


async def test_search_matches_brand(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI
) -> None:
    await insert_food(catalog_app, name="Молоко", brand="Простоквашино")
    await insert_food(catalog_app, name="Молоко", brand="Другое")
    assert [f["brand"] for f in (await search(capi, alice_c, "простоквашино"))["foods"]] == [
        "Простоквашино"
    ]


@pytest.mark.parametrize("q", ["%%", "__", "%_", "a\\", "100%", "\\%"])
async def test_search_treats_wildcards_as_literals(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI, q: str
) -> None:
    for name in ("Кефир 1%", "Кефир 2,5%", "Молоко", "Хлеб"):
        await insert_food(catalog_app, name=name)
    assert (await search(capi, alice_c, q))["foods"] == []


async def test_search_visibility_and_authz(
    capi: httpx.AsyncClient, alice_c: H, bob_c: H, catalog_app: FastAPI
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    await insert_food(catalog_app, name="Алисин секрет", owner=alice, status=FoodStatus.PENDING)
    await insert_food(catalog_app, name="Алисин отклонён", owner=alice, status=FoodStatus.REJECTED)
    await insert_food(catalog_app, name="Алисин общий", owner=alice, status=FoodStatus.APPROVED)
    await insert_food(
        catalog_app, name="Алисин карантин", source=FoodSource.OFF, status=FoodStatus.PENDING
    )
    await insert_food(catalog_app, name="Алисин скрытый", status=FoodStatus.HIDDEN)

    assert sorted(names(await search(capi, alice_c, "алисин"))) == [
        "Алисин общий",
        "Алисин отклонён",
        "Алисин секрет",
    ]
    assert names(await search(capi, bob_c, "алисин")) == ["Алисин общий"]


async def test_search_ranks_own_foods_first_among_equals(
    capi: httpx.AsyncClient, alice_c: H, bob_c: H, catalog_app: FastAPI
) -> None:
    alice = await user_id_of(catalog_app, "alice@example.com")
    bob = await user_id_of(catalog_app, "bob@example.com")
    await insert_food(catalog_app, name="Гречка", owner=bob, brand="чужая")
    await insert_food(catalog_app, name="Гречка", owner=alice, brand="своя")
    assert [f["brand"] for f in (await search(capi, alice_c, "гречка"))["foods"]] == [
        "своя",
        "чужая",
    ]


async def test_search_pagination_has_no_duplicates_or_gaps(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI
) -> None:
    for i in range(25):
        await insert_food(catalog_app, name=f"Хлеб {i:02d}")
    seen: list[str] = []
    cursor: str | None = None
    pages = 0
    while True:
        params: dict[str, str | int] = {"limit": 10}
        if cursor:
            params["cursor"] = cursor
        body = await search(capi, alice_c, "хлеб", **params)
        seen += [f["id"] for f in body["foods"]]
        pages += 1
        cursor = body["next_cursor"]
        if cursor is None:
            break
    assert pages == 3
    assert len(seen) == 25
    assert len(set(seen)) == 25


async def test_search_page_size_and_total_cap(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI
) -> None:
    await insert_food(catalog_app, name="Хлеб")
    default = await search(capi, alice_c, "хлеб")
    assert default["next_cursor"] is None
    for limit in (0, 51):
        resp = await capi.get(
            "/v1/foods/search", params={"q": "хлеб", "limit": limit}, headers=alice_c
        )
        assert resp.status_code == 422

    beyond = base64.urlsafe_b64encode(json.dumps({"v": 1, "o": 200}).encode()).decode()
    resp = await capi.get(
        "/v1/foods/search", params={"q": "хлеб", "cursor": beyond}, headers=alice_c
    )
    assert resp.status_code == 422
    assert resp.json()["code"] == "invalid_cursor"


@pytest.mark.parametrize("cursor", ["!!!", "e30", "bm90LWpzb24"])
async def test_search_rejects_garbage_cursor(
    capi: httpx.AsyncClient, alice_c: H, cursor: str
) -> None:
    resp = await capi.get(
        "/v1/foods/search", params={"q": "хлеб", "cursor": cursor}, headers=alice_c
    )
    assert resp.status_code == 422
    assert resp.json()["code"] == "invalid_cursor"


@pytest.mark.parametrize("q", ["", " ", "a", " м ", "x" * 65, "ab\u0000", "ab\u202e"])
async def test_search_validates_query(capi: httpx.AsyncClient, alice_c: H, q: str) -> None:
    resp = await capi.get("/v1/foods/search", params={"q": q}, headers=alice_c)
    assert resp.status_code == 422
    assert resp.json()["code"] == "validation_error"


async def test_search_query_is_trimmed(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI
) -> None:
    await insert_food(catalog_app, name="Хлеб")
    assert names(await search(capi, alice_c, "  хлеб  ")) == ["Хлеб"]


async def test_search_result_carries_units_and_attribution(
    capi: httpx.AsyncClient, alice_c: H, catalog_app: FastAPI
) -> None:
    await insert_food(catalog_app, name="Йогурт", source=FoodSource.OFF, units=(("порция", 125.0),))
    (food,) = (await search(capi, alice_c, "йогурт"))["foods"]
    assert food["units"][0]["grams"] == 125.0
    assert food["attribution"]["source"] == "off"


@pytest.mark.parametrize("catalog_settings", [{"CATALOG_SEARCH_RATE_LIMIT": 1}])
async def test_search_rate_limited(capi: httpx.AsyncClient, alice_c: H) -> None:
    assert (
        await capi.get("/v1/foods/search", params={"q": "хлеб"}, headers=alice_c)
    ).status_code == 200
    assert (
        await capi.get("/v1/foods/search", params={"q": "хлеб"}, headers=alice_c)
    ).status_code == 429
