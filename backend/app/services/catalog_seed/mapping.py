"""The reviewed mapping file of generic foods (data/catalog_seed/generic_ru.csv).

One row per food: which source food it comes from, how it is called in Russian, what else users
type for it, and its household measures. Nutrients are NOT in the file: the import reads them from
the source dataset by `source_id`, so the numbers stay traceable to the source.

Columns: source, source_id, name_ru, synonyms (";"-separated), units ("name=grams;..."), where
`name` of a unit is Russian ("ст. л.") and grams is for ONE such unit.
"""

import csv
import math
from dataclasses import dataclass
from pathlib import Path

from app.core.text import is_clean_text
from app.models.food import MAX_EXTERNAL_ID_LENGTH, MAX_SYNONYMS_LENGTH, MAX_UNIT_GRAMS
from app.models.recipe import MAX_NAME_LENGTH

DEFAULT_MAPPING = Path(__file__).resolve().parents[3] / "data" / "catalog_seed" / "generic_ru.csv"
COLUMNS = ("source", "source_id", "name_ru", "synonyms", "units")
LIST_SEPARATOR = ";"  # in the file
STORED_SEPARATOR = "; "  # in foods.synonyms
UNIT_SEPARATOR = "="
MAX_UNITS_PER_FOOD = 8
SOURCE_USDA = "usda"
SOURCES = frozenset({SOURCE_USDA})


class MappingError(ValueError):
    """The mapping file is malformed (reported with the line number)."""


@dataclass(frozen=True)
class SeedUnit:
    name: str
    grams: float


@dataclass(frozen=True)
class SeedRow:
    source: str
    source_id: str
    name_ru: str
    synonyms: tuple[str, ...]
    units: tuple[SeedUnit, ...]

    @property
    def stored_synonyms(self) -> str | None:
        """Exactly what foods.synonyms holds (its length is validated on this string)."""
        return STORED_SEPARATOR.join(self.synonyms) or None

    @property
    def external_id(self) -> str:
        return f"{self.source}:{self.source_id}"


def _parse_units(raw: str, line: int) -> tuple[SeedUnit, ...]:
    units: list[SeedUnit] = []
    for part in filter(None, (p.strip() for p in raw.split(LIST_SEPARATOR))):
        name, sep, grams_text = part.rpartition(UNIT_SEPARATOR)
        try:
            grams = float(grams_text)
        except ValueError:
            grams = math.nan
        name = name.strip()
        if (
            not sep
            or not name
            or not is_clean_text(name)
            or not 0 < grams <= MAX_UNIT_GRAMS
            or len(name) > MAX_NAME_LENGTH
        ):
            raise MappingError(f"line {line}: bad unit {part!r}")
        units.append(SeedUnit(name, grams))
    if len(units) > MAX_UNITS_PER_FOOD or len({u.name for u in units}) != len(units):
        raise MappingError(f"line {line}: too many or duplicate units")
    return tuple(units)


def _parse_row(record: dict[str, str], line: int) -> SeedRow:
    source = record["source"].strip()
    source_id = record["source_id"].strip()
    name = " ".join(record["name_ru"].split())
    synonyms = tuple(s for s in (p.strip() for p in record["synonyms"].split(LIST_SEPARATOR)) if s)
    if source not in SOURCES:
        raise MappingError(f"line {line}: unknown source {source!r}")
    if not source_id.isdigit() or len(f"{source}:{source_id}") > MAX_EXTERNAL_ID_LENGTH:
        raise MappingError(f"line {line}: bad source_id {source_id!r}")
    if not name or len(name) > MAX_NAME_LENGTH:
        raise MappingError(f"line {line}: bad name")
    if not all(is_clean_text(v) for v in (name, *synonyms)):
        raise MappingError(f"line {line}: forbidden characters")
    row = SeedRow(source, source_id, name, synonyms, _parse_units(record["units"], line))
    if len(row.stored_synonyms or "") > MAX_SYNONYMS_LENGTH:
        raise MappingError(f"line {line}: synonyms are too long")
    return row


def load_mapping(path: Path = DEFAULT_MAPPING) -> list[SeedRow]:
    """All rows of the mapping file; any malformed or duplicate row aborts the import."""
    with path.open(encoding="utf-8", newline="") as handle:
        reader = csv.DictReader(handle)
        if tuple(reader.fieldnames or ()) != COLUMNS:
            raise MappingError(f"expected columns {COLUMNS}")
        rows: list[SeedRow] = []
        seen_ids: set[str] = set()
        seen_names: set[str] = set()
        for record in reader:
            row = _parse_row(record, reader.line_num)
            if row.external_id in seen_ids:
                raise MappingError(f"line {reader.line_num}: duplicate {row.external_id}")
            if row.name_ru.casefold() in seen_names:
                raise MappingError(f"line {reader.line_num}: duplicate name {row.name_ru!r}")
            seen_ids.add(row.external_id)
            seen_names.add(row.name_ru.casefold())
            rows.append(row)
    return rows
