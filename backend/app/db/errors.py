"""SQLSTATE helpers shared by services that react to database contention."""

from sqlalchemy.exc import DBAPIError

DEADLOCK = "40P01"
DEADLOCK_DETECTED = DEADLOCK  # alias used by the account deletion retry loop
LOCK_NOT_AVAILABLE = "55P03"
UNIQUE_VIOLATION = "23505"
FOREIGN_KEY_VIOLATION = "23503"
# deadlock, serialization failure, lock timeout, statement timeout: safe to retry
TRANSIENT_SQLSTATES = frozenset({"40001", DEADLOCK, LOCK_NOT_AVAILABLE, "57014"})


def db_attr(exc: DBAPIError, name: str) -> str | None:
    """Attribute of the driver error (asyncpg keeps the details on the wrapped cause)."""
    for candidate in (exc.orig, getattr(exc.orig, "__cause__", None)):
        value = getattr(candidate, name, None)
        if value:
            return str(value)
    return None


def sqlstate_of(exc: DBAPIError) -> str | None:
    return db_attr(exc, "sqlstate")
