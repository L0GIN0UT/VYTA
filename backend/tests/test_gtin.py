"""GTIN rules mirror the client BarcodeParser (apps/android/.../barcode); same vectors."""

import pytest

from app.core.gtin import GtinClass, GtinError, display_gtin, parse_gtin


def with_check(body: str) -> str:
    total = sum(int(ch) * (3 if i % 2 == 0 else 1) for i, ch in enumerate(reversed(body)))
    return body + str((10 - total % 10) % 10)


@pytest.mark.parametrize(
    ("raw", "gtin14", "off_code"),
    [
        ("4006381333931", "04006381333931", "4006381333931"),
        ("96385074", "00000096385074", "0000096385074"),
        ("036000291452", "00036000291452", "0036000291452"),
        ("04006381333931", "04006381333931", "4006381333931"),
        ("14006381333938", "14006381333938", "14006381333938"),
    ],
)
def test_valid_codes_are_padded_to_gtin14(raw: str, gtin14: str, off_code: str) -> None:
    parsed = parse_gtin(raw)
    assert parsed.gtin14 == gtin14
    assert parsed.off_code == off_code
    assert parsed.klass is GtinClass.PRODUCT
    assert parsed.lookup_in_off


@pytest.mark.parametrize(
    "raw",
    [
        "4006381333932",  # bad check digit
        "96385075",
        "036000291453",
        "123456789",  # 9 digits: unsupported length
        "abcdefgh",
        "",
        "4006381333931 ",
        "40063813339311111",
        "٤٠٠٦٣٨١٣٣٣٩٣١",  # non-ASCII digits
    ],
)
def test_invalid_codes_raise(raw: str) -> None:
    with pytest.raises(GtinError):
        parse_gtin(raw)


@pytest.mark.parametrize("prefix", ["02", "04", "20", "25", "29"])
def test_in_store_prefixes(prefix: str) -> None:
    parsed = parse_gtin(with_check(prefix + "1234567890"))
    assert parsed.klass is GtinClass.IN_STORE
    assert not parsed.lookup_in_off


def test_upc_a_variable_weight_is_in_store() -> None:
    assert parse_gtin(with_check("2" + "1234567890")).klass is GtinClass.IN_STORE


@pytest.mark.parametrize("prefix", ["98", "99", "05"])
def test_coupon_prefixes(prefix: str) -> None:
    assert parse_gtin(with_check(prefix + "1234567890")).klass is GtinClass.COUPON


def test_books() -> None:
    assert parse_gtin("9780306406157").klass is GtinClass.BOOK
    assert parse_gtin(with_check("979123456789")).klass is GtinClass.BOOK


def test_rcn8_is_in_store() -> None:
    for first in "02":
        assert parse_gtin(with_check(first + "123456")).klass is GtinClass.IN_STORE
    assert parse_gtin("96385074").klass is GtinClass.PRODUCT


def test_indicator_nine_is_variable_measure() -> None:
    assert parse_gtin(with_check("9460123456789")).klass is GtinClass.VARIABLE_MEASURE


def test_russian_retail_prefix_is_product() -> None:
    assert parse_gtin(with_check("460123456789")).klass is GtinClass.PRODUCT


@pytest.mark.parametrize(
    ("gtin14", "display"),
    [
        ("04006381333931", "4006381333931"),
        ("00000096385074", "96385074"),
        ("00036000291452", "036000291452"),
        ("14006381333938", "14006381333938"),
    ],
)
def test_display_form_matches_client(gtin14: str, display: str) -> None:
    assert display_gtin(gtin14) == display
