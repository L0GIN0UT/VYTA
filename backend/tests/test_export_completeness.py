"""Guards against a new per-user table silently missing from export (and from deletion)."""

from app.models import Base
from app.services.export.sections import EXPORTED_TABLES, NOT_EXPORTED_TABLES, SECTIONS


def user_referencing_tables() -> set[str]:
    found: set[str] = set()
    for table in Base.metadata.tables.values():
        for fk in table.foreign_keys:
            if fk.column.table.name == "users":
                found.add(table.name)
    return found


def test_every_table_referencing_users_is_exported_or_explicitly_excluded() -> None:
    covered = set(EXPORTED_TABLES) | set(NOT_EXPORTED_TABLES)
    missing = user_referencing_tables() - covered
    assert not missing, f"add an ExportSection or an exclusion reason for: {sorted(missing)}"


def test_export_tables_and_exclusions_do_not_overlap_and_exist() -> None:
    assert not set(EXPORTED_TABLES) & set(NOT_EXPORTED_TABLES)
    assert (set(EXPORTED_TABLES) | set(NOT_EXPORTED_TABLES)) <= set(Base.metadata.tables)


def test_every_section_is_backed_by_a_declared_table() -> None:
    assert {s.name for s in SECTIONS} == set(EXPORTED_TABLES.values())
