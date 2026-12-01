"""Hardening of the OFF dump reader and the Russian staples (medians of OFF products)."""

from pathlib import Path

import pytest

from app.services.catalog_seed.mapping import load_mapping
from app.services.catalog_seed.off_dump import (
    MAX_JSONL_LINE,
    count_off_products,
    iter_off_products,
    qualify,
)
from app.services.catalog_seed.off_medians import MIN_PRODUCTS, MedianReport, build_rows, collect
from app.services.catalog_seed.staples import STAPLES
from tests.catalog_support import with_check

GOOD_JSONL = (
    '{"code": "4601234567893", "product_name": "Йогурт", "countries_tags": ["en:russia"],'
    ' "nutriments": {"energy-kcal_100g": 95, "proteins_100g": 3.1, "fat_100g": 2.5,'
    ' "carbohydrates_100g": 14.5}}\n'
)


def test_jsonl_hostile_lines_are_counted_not_fatal(tmp_path: Path) -> None:
    path = tmp_path / "hostile.jsonl"
    with path.open("wb") as handle:
        handle.write(("[" * 200_000 + "\n").encode())  # recursion bomb
        handle.write(b'{"name": "\xff\xfe broken utf-8"}\n')
        handle.write(b'{"x": "' + b"a" * (MAX_JSONL_LINE + 10) + b'"}\n')  # oversized
        handle.write(GOOD_JSONL.encode())
    report = count_off_products(iter_off_products(path))
    assert report.qualifying == 1
    assert report.not_stored["bad_line"] >= 2  # the recursion bomb and the oversized line


def test_a_serving_larger_than_the_package_is_dropped() -> None:
    product = {
        "code": "4601234567893",
        "product_name": "Йогурт",
        "countries_tags": ["en:russia"],
        "serving_quantity": "500",
        "product_quantity": "100",
        "nutriments": {
            "energy-kcal_100g": 95,
            "proteins_100g": 3.1,
            "fat_100g": 2.5,
            "carbohydrates_100g": 14.5,
        },
    }
    verdict = qualify(product)
    assert not isinstance(verdict, str)
    assert [(u.name, u.grams) for u in verdict[1].units] == [("упаковка", 100.0)]


def test_drinks_are_recognised_by_category_in_the_csv(tmp_path: Path) -> None:
    columns = [
        "code",
        "countries_tags",
        "categories_tags",
        "product_name",
        "energy-kcal_100g",
        "energy-kj_100g",
        "energy_100g",
        "proteins_100g",
        "fat_100g",
        "carbohydrates_100g",
    ]
    row = [
        "4601234567893",
        "en:russia",
        "en:beverages,en:sodas",
        "Вода",
        "0",
        "",
        "",
        "0",
        "0",
        "0",
    ]
    path = tmp_path / "drinks.csv"
    path.write_text("\t".join(columns) + "\n" + "\t".join(row) + "\n", encoding="utf-8")
    [product] = list(iter_off_products(path))
    assert product["product_quantity_unit"] == "ml"
    verdict = qualify(product)
    assert not isinstance(verdict, str)  # an all-zero drink is real, not missing data
    assert "per_100ml" in verdict[1].flags


def staple_product(
    n: int, name: str, kcal: float, protein: float, fat: float, carbs: float
) -> dict[str, object]:
    return {
        "code": with_check(f"46012345{n:04d}"),
        "product_name": name,
        "countries_tags": ["en:russia"],
        "nutriments": {
            "energy-kcal_100g": kcal,
            "proteins_100g": protein,
            "fat_100g": fat,
            "carbohydrates_100g": carbs,
        },
    }


def test_staple_median_needs_enough_matching_products() -> None:
    rules = [r for r in STAPLES if r.slug in ("tvorog-5", "tvorog-9")]
    products = [staple_product(n, "Творог 5 %", 120 + n % 3, 16, 5, 3) for n in range(9)]
    products += [
        staple_product(100 + n, "Творог 9%", 157, 16, 9, 3) for n in range(MIN_PRODUCTS - 1)
    ]
    products += [staple_product(200, "Творог мягкий 5 %", 97, 8.8, 5, 4.2)]  # not the plain staple
    report = MedianReport()
    rows = build_rows(rules, collect(products, rules, report), report)
    assert [row.source_id for row, _ in rows] == ["tvorog-5"]
    assert report.counts == {"tvorog-5": 9, "tvorog-9": MIN_PRODUCTS - 1}
    assert report.skipped == [("tvorog-9", f"only {MIN_PRODUCTS - 1} products")]
    values = rows[0][1]
    # kcal of the nine products: 120, 121, 122 three times each -> median 121
    assert (values["kcal"], values["protein"], values["fat"], values["carbs"]) == (
        121.0,
        16.0,
        5.0,
        3.0,
    )
    assert [(u.name, u.grams) for u in rows[0][0].units] == [("упаковка", 200.0), ("пачка", 180.0)]
    assert values["quality_flags"] == ["median_of_9_off_products"]
    assert values["fiber"] is None  # nobody states it


@pytest.mark.parametrize(
    ("name", "slug", "expected"),
    [
        ("Творог 5%", "tvorog-5", True),
        ("Творог 5,0 %", "tvorog-5", True),
        ("Творог Вологодский 5 %", "tvorog-5", True),
        ("Творожок 5 %", "tvorog-5", False),
        ("Творог 15 %", "tvorog-5", False),  # 15 is not 5
        ("Творог 0,5 %", "tvorog-5", False),
        ("Творог 0,5 %", "tvorog-0", True),
        ("Творог обезжиренный", "tvorog-0", True),
        ("Творог клубника 5 %", "tvorog-5", False),
        ("Кефир 3,2%", "kefir-3.2", True),
        ("Ряженка 4 %", "ryazhenka", True),
        ("Молоко сгущённое варёное", "sgushchenka-varenaya", True),
        ("Вафли со вкусом варёной сгущёнки", "sgushchenka-varenaya", False),
        ("Квас хлебный", "kvas", True),
        ("Вафли в шоколаде", "vafli", False),
        ("Хлеб Бородинский нарезка", "hleb-borodinsky", True),
        ("Сухари Бородинские", "hleb-borodinsky", False),
    ],
)
def test_staple_patterns(name: str, slug: str, expected: bool) -> None:
    rule = next(r for r in STAPLES if r.slug == slug)
    assert rule.matches(name) is expected


def test_staple_names_and_slugs_do_not_collide_with_the_generic_mapping() -> None:
    mapped = {r.name_ru.casefold() for r in load_mapping()}
    assert not mapped & {r.name_ru.casefold() for r in STAPLES}
    assert len({r.slug for r in STAPLES}) == len(STAPLES)
