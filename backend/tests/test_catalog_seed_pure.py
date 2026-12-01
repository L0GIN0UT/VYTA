"""Catalog seeding without a database: mapping file, USDA reader, sanity gate, OFF qualifying."""

import dataclasses
import zipfile
from pathlib import Path

import pytest

from app.services.catalog_seed.mapping import (
    DEFAULT_MAPPING,
    MappingError,
    load_mapping,
)
from app.services.catalog_seed.off_dump import (
    OffDumpError,
    count_off_products,
    iter_off_products,
    qualify,
)
from app.services.catalog_seed.sanity import ENERGY_MISMATCH, check_per100
from app.services.catalog_seed.usda import UsdaFormatError, read_usda_nutrients

FIXTURES = Path(__file__).parent / "fixtures" / "catalog_seed"
USDA = FIXTURES / "usda"
GRECHKA = "170686"
OAT_BRAN = "168872"  # SR Legacy's own values disagree with its energy


def test_committed_mapping_is_valid_and_large() -> None:
    rows = load_mapping(DEFAULT_MAPPING)
    assert len(rows) >= 1300
    names = {r.name_ru for r in rows}
    assert {"Гречка отварная", "Куриная грудка запечённая"} <= names
    # every food has a household measure of its own or none; units are positive grams
    assert all(u.grams > 0 for r in rows for u in r.units)


def test_mapping_parses_synonyms_and_units() -> None:
    rows = load_mapping(FIXTURES / "mapping.csv")
    grechka = next(r for r in rows if r.source_id == GRECHKA)
    assert grechka.external_id == "usda:170686"
    assert "греча" in grechka.synonyms
    assert [(u.name, u.grams) for u in grechka.units] == [("стакан", 168.0), ("ст. л.", 10.0)]


@pytest.mark.parametrize(
    "row",
    [
        "usda,170686,Гречка,,стакан=0",  # grams must be positive
        "usda,170686,Гречка,,стакан",  # no grams at all
        "usda,170686,,,",  # blank name
        "usda,abc,Гречка,,",  # id is not a number
        "other,1,Гречка,,",  # unknown source
        "usda,1,Гречка,,стакан=1;стакан=2",  # duplicate unit
        "usda,1,Гре‮чка,,",  # bidi control character
    ],
)
def test_mapping_rejects_malformed_rows(tmp_path: Path, row: str) -> None:
    path = tmp_path / "m.csv"
    path.write_text("source,source_id,name_ru,synonyms,units\n" + row + "\n", encoding="utf-8")
    with pytest.raises(MappingError):
        load_mapping(path)


def test_mapping_rejects_duplicates_and_wrong_header(tmp_path: Path) -> None:
    dup = tmp_path / "dup.csv"
    dup.write_text(
        "source,source_id,name_ru,synonyms,units\nusda,1,А,,\nusda,1,Б,,\n", encoding="utf-8"
    )
    with pytest.raises(MappingError, match="duplicate"):
        load_mapping(dup)
    same_name = tmp_path / "name.csv"
    same_name.write_text(
        "source,source_id,name_ru,synonyms,units\nusda,1,Еда,,\nusda,2,еда,,\n", encoding="utf-8"
    )
    with pytest.raises(MappingError, match="duplicate name"):
        load_mapping(same_name)
    header = tmp_path / "header.csv"
    header.write_text("a,b\n1,2\n", encoding="utf-8")
    with pytest.raises(MappingError, match="columns"):
        load_mapping(header)


def test_usda_values_are_converted_to_vyta_semantics() -> None:
    nutrients = read_usda_nutrients(USDA, {GRECHKA, "999"})
    assert set(nutrients) == {GRECHKA}  # unknown ids are simply absent
    per100 = nutrients[GRECHKA].per100()
    # Hand-computed from the SR Legacy row (buckwheat groats, roasted, cooked):
    # carbs 19.94 by difference - fibre 2.7 = 17.24; sodium 4 mg x 2.5 = 0.01 g salt; sugar 0.9
    assert per100 == pytest.approx(
        {
            "kcal": 92.0,
            "protein": 3.38,
            "fat": 0.62,
            "carbs": 17.24,
            "fiber": 2.7,
            "sugar": 0.9,
            "salt": 0.01,
        }
    )
    assert nutrients[GRECHKA].rejection() is None


def test_usda_specific_atwater_factors_are_read_and_applied() -> None:
    raw = read_usda_nutrients(USDA, {GRECHKA})[GRECHKA]
    assert raw.atwater == (3.37, 8.37, 3.78)
    # 3.37 x 3.38 + 8.37 x 0.62 + 3.78 x 19.94 = 91.95 (the declared energy is 92)
    assert raw.specific_kcal() == pytest.approx(91.95, abs=0.01)


def test_energy_that_only_fits_the_foods_own_factors_is_accepted() -> None:
    nutrients = read_usda_nutrients(USDA, {OAT_BRAN})[OAT_BRAN]
    assert nutrients.rejection() == ENERGY_MISMATCH  # general factors: 366 kcal against 246
    with_factors = dataclasses.replace(nutrients, atwater=(1.82, 8.37, 2.35))
    assert with_factors.specific_kcal() == pytest.approx(245.94, abs=0.01)
    assert with_factors.rejection() is None
    absurd = dataclasses.replace(nutrients, kcal=600.0, atwater=(1.82, 8.37, 2.35))
    assert absurd.rejection() == ENERGY_MISMATCH  # fits neither


def test_sugar_never_exceeds_carbs() -> None:
    raw = read_usda_nutrients(USDA, {GRECHKA})[GRECHKA]
    odd = dataclasses.replace(raw, sugar=30.0)
    assert odd.per100()["sugar"] == odd.per100()["carbs"]


def test_usda_reads_a_zip_with_a_nested_folder(tmp_path: Path) -> None:
    archive = tmp_path / "sr.zip"
    with zipfile.ZipFile(archive, "w") as zf:
        zf.write(USDA / "food_nutrient.csv", "FoodData_Central_sr/food_nutrient.csv")
    assert set(read_usda_nutrients(archive, {GRECHKA})) == {GRECHKA}


def test_usda_rejects_a_foreign_file(tmp_path: Path) -> None:
    (tmp_path / "food_nutrient.csv").write_text("a,b\n1,2\n", encoding="utf-8")
    with pytest.raises(UsdaFormatError):
        read_usda_nutrients(tmp_path, {"1"})
    with pytest.raises(UsdaFormatError):
        read_usda_nutrients(_empty_zip(tmp_path), {"1"})


def _empty_zip(tmp_path: Path) -> Path:
    path = tmp_path / "empty.zip"
    with zipfile.ZipFile(path, "w") as zf:
        zf.writestr("readme.txt", "no nutrients here")
    return path


def test_sanity_rejects_energy_that_contradicts_the_macros() -> None:
    ok = {"kcal": 120.0, "protein": 5.0, "fat": 3.0, "carbs": 15.0}
    assert check_per100(ok) is None
    assert check_per100({**ok, "kcal": 30.0}) == ENERGY_MISMATCH
    assert check_per100({**ok, "kcal": 900.0}) == ENERGY_MISMATCH


def test_sanity_rejects_missing_and_out_of_bounds_values() -> None:
    assert check_per100({"kcal": 100.0, "protein": None, "fat": 1.0, "carbs": 1.0}) == (
        "missing_protein"
    )
    assert check_per100({"kcal": 1000.0, "protein": 0.0, "fat": 0.0, "carbs": 0.0}) == (
        "implausible_kcal"
    )
    assert check_per100({"kcal": 400.0, "protein": 60.0, "fat": 30.0, "carbs": 30.0}) == (
        "implausible_macros"
    )


def test_sanity_counts_alcohol_energy() -> None:
    wine = {"kcal": 83.0, "protein": 0.1, "fat": 0.0, "carbs": 2.6}
    assert check_per100(wine) == ENERGY_MISMATCH
    assert check_per100(wine, alcohol_g=9.9) is None  # 9.9 g ethanol x 7 kcal/g


def test_off_sample_qualifying_rules() -> None:
    products = list(iter_off_products(FIXTURES / "off_sample.csv"))
    verdicts = {p["code"]: qualify(p) for p in products}
    reasons = sorted(v for v in verdicts.values() if isinstance(v, str))
    assert reasons == [
        "bad_code",
        "incomplete_or_implausible",  # no protein
        "incomplete_or_implausible",  # 900 kcal from 3 g of macros
        "not_a_retail_product",  # in-store code 20...
        "not_russia",
    ]
    qualifying = {v[0] for v in verdicts.values() if not isinstance(v, str)}
    assert len(qualifying) == 3  # yogurt (two rows, one GTIN-14), buckwheat, oat cookies
    report = count_off_products(iter_off_products(FIXTURES / "off_sample.csv"))
    assert (report.scanned, report.russian, report.qualifying) == (9, 8, 4)


def test_off_kilojoules_only_product_is_converted() -> None:
    cookies = next(
        p
        for p in iter_off_products(FIXTURES / "off_sample.csv")
        if "Печенье" in p.get("product_name", "")
    )
    verdict = qualify(cookies)
    assert not isinstance(verdict, str)
    assert verdict[1].per100["kcal"] == pytest.approx(239.0, abs=0.5)
    assert "energy_from_kj" in verdict[1].flags


def test_off_jsonl_matches_csv(tmp_path: Path) -> None:
    path = tmp_path / "dump.jsonl"
    path.write_text(
        '{"code": "4601234567893", "product_name": "Йогурт", "countries_tags": ["en:russia"],'
        ' "nutriments": {"energy-kcal_100g": 95, "proteins_100g": 3.1, "fat_100g": 2.5,'
        ' "carbohydrates_100g": 14.5}}\nnot json\n[1]\n',
        encoding="utf-8",
    )
    report = count_off_products(iter_off_products(path))
    assert (report.scanned, report.qualifying) == (3, 1)
    assert report.not_stored["bad_line"] == 2  # garbage and a non-object line


def test_off_rejects_unknown_file_types(tmp_path: Path) -> None:
    other = tmp_path / "dump.parquet"
    other.write_bytes(b"PAR1")
    with pytest.raises(OffDumpError):
        list(iter_off_products(other))
    bad_header = tmp_path / "bad.csv"
    bad_header.write_text("a\tb\n1\t2\n", encoding="utf-8")
    with pytest.raises(OffDumpError):
        list(iter_off_products(bad_header))
