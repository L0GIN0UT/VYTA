"""Cleaning of Open Food Facts products into VYTA's per-100 g model (pure functions)."""

from typing import Any

import pytest

from app.models.recipe import MAX_NAME_LENGTH
from app.services.catalog.off_cleaning import clean_product

JSON = dict[str, Any]


def product(**overrides: Any) -> JSON:
    """A clean Russian dairy product: 100 g, 120 kcal, P 5, F 7, C 9.6 (Atwater ~ 120)."""
    base: JSON = {
        "code": "4607001234565",
        "product_name": "Йогурт",
        "brands": "Бренд",
        "countries_tags": ["en:russia"],
        "last_modified_t": 1_700_000_000,
        "nutriments": {
            "energy-kcal_100g": 120.0,
            "proteins_100g": 5.0,
            "fat_100g": 7.0,
            "carbohydrates_100g": 9.6,
            "fiber_100g": 0.0,
            "sugars_100g": 9.0,
            "salt_100g": 0.1,
        },
    }
    base.update(overrides)
    return base


def with_nutriments(**values: Any) -> JSON:
    p = product()
    p["nutriments"] = {**p["nutriments"], **values}
    return p


def without(*keys: str) -> JSON:
    p = product()
    for key in keys:
        p["nutriments"].pop(key, None)
    return p


def test_clean_product_is_approved() -> None:
    cleaned = clean_product(product())
    assert cleaned.approved
    assert cleaned.flags == ()
    assert cleaned.name == "Йогурт"
    assert cleaned.brand == "Бренд"
    assert cleaned.per100 == {
        "kcal": 120.0,
        "protein": 5.0,
        "fat": 7.0,
        "carbs": 9.6,
        "fiber": 0.0,
        "sugar": 9.0,
        "salt": 0.1,
    }
    assert cleaned.off_last_modified == 1_700_000_000


def test_us_only_product_subtracts_fibre_from_carbs() -> None:
    # US labels: total carbohydrate includes fibre. 100 g: P 10, F 5, total C 50 of which 10 fibre.
    p = product(countries_tags=["en:united-states"])
    p["nutriments"].update(
        {
            "energy-kcal_100g": 265.0,  # 4*10 + 9*5 + 4*40 + 2*10
            "proteins_100g": 10.0,
            "fat_100g": 5.0,
            "carbohydrates_100g": 50.0,
            "fiber_100g": 10.0,
            "sugars_100g": 5.0,
        }
    )
    cleaned = clean_product(p)
    assert cleaned.per100["carbs"] == 40.0
    assert "carbs_fiber_adjusted" in cleaned.flags


def test_us_only_adjustment_never_goes_negative() -> None:
    p = product(countries_tags=["en:united-states", "en:canada"])
    p["nutriments"].update({"carbohydrates_100g": 2.0, "fiber_100g": 3.0})
    assert clean_product(p).per100["carbs"] == 0.0


def test_ambiguous_country_uses_atwater_fit_to_decide() -> None:
    nutriments = {
        "energy-kcal_100g": 265.0,  # 4*10 + 9*5 + 4*(50-10) + 2*10 = 265 when carbs exclude fibre
        "proteins_100g": 10.0,
        "fat_100g": 5.0,
        "carbohydrates_100g": 50.0,
        "fiber_100g": 10.0,
        "sugars_100g": 5.0,
        "salt_100g": 0.5,
    }
    ambiguous = product(countries_tags=[])
    ambiguous["nutriments"] = dict(nutriments)
    cleaned = clean_product(ambiguous)
    assert cleaned.per100["carbs"] == 40.0
    assert "carbs_fiber_adjusted" in cleaned.flags

    # Same numbers, but kcal fits carbs as declared (EU style: fibre not in carbohydrates).
    eu = product(countries_tags=[])
    eu["nutriments"] = {**nutriments, "energy-kcal_100g": 305.0}
    cleaned_eu = clean_product(eu)
    assert cleaned_eu.per100["carbs"] == 50.0
    assert "carbs_fiber_adjusted" not in cleaned_eu.flags


def test_non_us_country_is_never_adjusted() -> None:
    p = product(countries_tags=["en:germany"])
    p["nutriments"].update(
        {"energy-kcal_100g": 265.0, "proteins_100g": 10.0, "fat_100g": 5.0}
        | {"carbohydrates_100g": 50.0, "fiber_100g": 10.0}
    )
    assert clean_product(p).per100["carbs"] == 50.0


def test_salt_is_derived_from_sodium() -> None:
    cleaned = clean_product(without("salt_100g") | {"nutriments": _sodium(0.4)})
    assert cleaned.per100["salt"] == pytest.approx(1.0)  # 0.4 g sodium * 2.5 (EU 1169/2011)
    assert "salt_from_sodium" in cleaned.flags
    assert cleaned.approved


def _sodium(grams: float) -> JSON:
    n: JSON = without("salt_100g")["nutriments"]
    n["sodium_100g"] = grams
    return n


def test_inconsistent_salt_and_sodium_is_flagged_but_salt_kept() -> None:
    n = _sodium(0.4)
    n["salt_100g"] = 2.0
    cleaned = clean_product(product(nutriments=n))
    assert cleaned.per100["salt"] == 2.0
    assert "salt_inconsistent" in cleaned.flags


def test_energy_falls_back_to_kilojoules() -> None:
    n = without("energy-kcal_100g")["nutriments"]
    n["energy-kj_100g"] = 502.0  # 120 kcal * 4.184
    cleaned = clean_product(product(nutriments=n))
    assert cleaned.per100["kcal"] == pytest.approx(120.0, abs=0.1)
    assert "energy_from_kj" in cleaned.flags
    assert cleaned.approved


def test_generic_energy_field_is_kilojoules() -> None:
    n = without("energy-kcal_100g")["nutriments"]
    n["energy_100g"] = 502.0
    assert clean_product(product(nutriments=n)).per100["kcal"] == pytest.approx(120.0, abs=0.1)


def test_kcal_stored_as_kj_is_flagged_as_mismatch() -> None:
    n = without("energy-kcal_100g")["nutriments"]
    n["energy_100g"] = 120.0  # really kcal: 120 / 4.184 = 28.7 kcal vs Atwater ~120
    cleaned = clean_product(product(nutriments=n))
    assert not cleaned.approved
    assert "energy_mismatch" in cleaned.flags


@pytest.mark.parametrize(
    ("missing", "flag"),
    [
        ("proteins_100g", "missing_protein"),
        ("fat_100g", "missing_fat"),
        ("carbohydrates_100g", "missing_carbs"),
        ("energy-kcal_100g", "missing_kcal"),
    ],
)
def test_missing_required_nutrient_needs_review(missing: str, flag: str) -> None:
    cleaned = clean_product(without(missing))
    assert not cleaned.approved
    assert flag in cleaned.flags
    assert not cleaned.storable


def test_per_serving_only_data_is_not_used() -> None:
    p = product()
    p["nutriments"] = {
        "energy-kcal_serving": 120.0,
        "proteins_serving": 5.0,
        "fat_serving": 7.0,
        "carbohydrates_serving": 9.6,
        "energy-kcal_prepared_100g": 120.0,
    }
    cleaned = clean_product(p)
    assert not cleaned.approved
    assert cleaned.per100["kcal"] is None
    assert "missing_kcal" in cleaned.flags


def test_prepared_values_are_ignored() -> None:
    n = without("energy-kcal_100g", "proteins_100g")["nutriments"]
    n.update({"energy-kcal_prepared_100g": 120.0, "proteins_prepared_100g": 5.0})
    assert not clean_product(product(nutriments=n)).approved


@pytest.mark.parametrize("bad", [-1.0, float("nan"), float("inf"), "abc", None, True, [1]])
def test_invalid_values_are_dropped(bad: Any) -> None:
    cleaned = clean_product(with_nutriments(fiber_100g=bad, sugars_100g=bad))
    assert cleaned.per100["fiber"] is None
    assert cleaned.per100["sugar"] is None
    assert cleaned.approved


def test_numeric_strings_are_accepted() -> None:
    cleaned = clean_product(with_nutriments(proteins_100g="5.0"))
    assert cleaned.per100["protein"] == 5.0


def test_implausible_values_need_review_but_keep_numbers() -> None:
    cleaned = clean_product(
        with_nutriments(**{"energy-kcal_100g": 950.0, "fat_100g": 150.0, "carbohydrates_100g": 0.0})
    )
    assert not cleaned.approved
    assert any(f.startswith("implausible_") for f in cleaned.flags)
    assert cleaned.storable


def test_name_precedence_ru_first() -> None:
    p = product(product_name_ru="Йогурт русский", product_name="Yogurt", generic_name_ru="Молочный")
    assert clean_product(p).name == "Йогурт русский"
    p = product(product_name_ru="", product_name="Yogurt", generic_name_ru="Молочный")
    assert clean_product(p).name == "Yogurt"
    p = product(product_name_ru=" ", product_name=None, generic_name_ru="Молочный")
    assert clean_product(p).name == "Молочный"


def test_missing_name_needs_review() -> None:
    cleaned = clean_product(product(product_name="", product_name_ru=None))
    assert not cleaned.approved
    assert "missing_name" in cleaned.flags
    assert not cleaned.storable


def test_text_is_cleaned() -> None:
    nul, bidi, newline, tab = chr(0), chr(0x202E), chr(10), chr(9)
    raw = f"  Йо{nul}гурт{bidi}  <b>вкусный</b>{newline}&amp; {tab} сладкий "
    assert clean_product(product(product_name=raw)).name == "Йогурт вкусный & сладкий"


def test_name_and_brand_are_truncated() -> None:
    cleaned = clean_product(product(product_name="я" * 500, brands="б" * 500))
    assert cleaned.name is not None and len(cleaned.name) == MAX_NAME_LENGTH
    assert cleaned.brand is not None and len(cleaned.brand) == MAX_NAME_LENGTH


def test_first_brand_only() -> None:
    assert clean_product(product(brands=" Первый , Второй ,")).brand == "Первый"
    assert clean_product(product(brands="")).brand is None
    assert clean_product(product(brands=None)).brand is None


def test_beverage_per_100_ml_is_flagged() -> None:
    cleaned = clean_product(product(product_quantity_unit="ml"))
    assert "per_100ml" in cleaned.flags
    assert cleaned.approved


def test_units_from_serving_and_package() -> None:
    cleaned = clean_product(
        product(serving_quantity="30", product_quantity=450, product_quantity_unit="g")
    )
    assert [(u.name, u.grams) for u in cleaned.units] == [("порция", 30.0), ("упаковка", 450.0)]


@pytest.mark.parametrize("value", [0, -5, 2001, "x", None, float("nan")])
def test_implausible_unit_quantities_are_skipped(value: Any) -> None:
    cleaned = clean_product(product(serving_quantity=value, product_quantity=value))
    assert cleaned.units == ()


def test_unit_in_unknown_measure_is_skipped() -> None:
    assert clean_product(product(serving_quantity=30, serving_quantity_unit="oz")).units == ()


def test_garbage_shapes_do_not_raise() -> None:
    cleaned = clean_product({"nutriments": "oops", "brands": 5, "product_name": ["x"]})
    assert not cleaned.approved
    cleaned = clean_product({"nutriments": None, "countries_tags": "en:russia"})
    assert not cleaned.approved
