"""GTIN validation and classification (GS1 General Specifications).

Mirrors the client's BarcodeParser (apps/android/shared/.../barcode/BarcodeParser.kt) so that the
server rejects the same codes the client already filters out; keep the two in sync. Pure, no I/O.
"""

import enum
from dataclasses import dataclass

GTIN14_LENGTH = 14
SUPPORTED_LENGTHS = (8, 12, 13, 14)  # GTIN-8, UPC-A / GTIN-12, EAN-13, GTIN-14
_EAN8_LENGTH = 8
_UPCA_LENGTH = 12
_MOD = 10
_WEIGHT_ODD = 3
_ASCII_DIGITS = frozenset("0123456789")

# Indicator digit 9: variable-measure trade item (GS1 General Specifications 2.1.3).
_VARIABLE_MEASURE_INDICATOR = "9"
# RCN-8 (restricted circulation): GTIN-8 starting with 0 or 2.
_RCN8_FIRST_DIGITS = "02"
# Restricted-circulation / in-store prefixes of the EAN-13 part (GS1 prefix list): 02, 04, 20-29.
_IN_STORE_PREFIXES_2 = frozenset({2, 4, *range(20, 30)})
# Coupons (05, 98, 99) and ISBN/ISMN/ISSN books (977-979).
_COUPON_PREFIXES_2 = frozenset({5, 98, 99})
_BOOK_PREFIXES_3 = range(977, 980)


class GtinError(ValueError):
    """The string is not a valid GTIN-8/12/13/14 (length, characters or check digit)."""


class GtinClass(enum.StrEnum):
    PRODUCT = "product"
    VARIABLE_MEASURE = "variable_measure"
    IN_STORE = "in_store"
    COUPON = "coupon"
    BOOK = "book"


@dataclass(frozen=True)
class Gtin:
    gtin14: str
    klass: GtinClass

    @property
    def lookup_in_off(self) -> bool:
        """Only real retail products can be in a product catalog."""
        return self.klass is GtinClass.PRODUCT

    @property
    def off_code(self) -> str:
        """Open Food Facts keys EAN-13 / UPC-A / EAN-8 as 13 digits (zero-padded)."""
        return self.gtin14[1:] if self.gtin14[0] == "0" else self.gtin14


def display_gtin(gtin14: str) -> str:
    """Shortest conventional form of a GTIN-14 (mirrors the client's Gtin.display)."""
    if gtin14.startswith("000000"):
        return gtin14[-_EAN8_LENGTH:]
    if gtin14.startswith("00"):
        return gtin14[-_UPCA_LENGTH:]
    if gtin14.startswith("0"):
        return gtin14[1:]
    return gtin14


def has_valid_check_digit(code: str) -> bool:
    if len(code) < 2:
        return False
    total = sum(int(ch) * (_WEIGHT_ODD if i % 2 == 1 else 1) for i, ch in enumerate(reversed(code)))
    return total % _MOD == 0


def parse_gtin(raw: str) -> Gtin:
    if len(raw) not in SUPPORTED_LENGTHS or not set(raw) <= _ASCII_DIGITS:
        raise GtinError("unsupported length or characters")
    if not has_valid_check_digit(raw):
        raise GtinError("bad check digit")
    gtin14 = raw.rjust(GTIN14_LENGTH, "0")
    return Gtin(gtin14=gtin14, klass=_classify(gtin14, len(raw)))


def _classify(gtin14: str, input_length: int) -> GtinClass:
    if gtin14[0] == _VARIABLE_MEASURE_INDICATOR:
        return GtinClass.VARIABLE_MEASURE
    if input_length == _EAN8_LENGTH and gtin14[GTIN14_LENGTH - _EAN8_LENGTH] in _RCN8_FIRST_DIGITS:
        return GtinClass.IN_STORE
    ean = gtin14[1:]  # drop the indicator digit
    prefix2, prefix3 = int(ean[:2]), int(ean[:3])
    if prefix2 in _IN_STORE_PREFIXES_2:
        return GtinClass.IN_STORE
    if prefix2 in _COUPON_PREFIXES_2:
        return GtinClass.COUPON
    if prefix3 in _BOOK_PREFIXES_3:
        return GtinClass.BOOK
    return GtinClass.PRODUCT
