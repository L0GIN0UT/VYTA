"""Operator CLI.

    python -m app.cli create-admin --email you@example.com
    python -m app.cli bump-sync-epoch
    python -m app.cli reapply-deletions --ledger /var/lib/vyta/ledger/ledger.jsonl
    python -m app.cli revoke-all-sessions
    python -m app.cli import-generic --source usda --file FoodData_Central_sr_legacy_food_csv.zip
    python -m app.cli import-off --file en.openfoodfacts.org.products.csv.gz [--dry-run]
    python -m app.cli import-staples --file en.openfoodfacts.org.products.csv.gz [--dry-run]

The three before the imports are the post-restore steps (docs/ops/backup-restore.md); the imports
seed the shared catalog (docs/ops/catalog-seed.md).
"""

import argparse
import asyncio
import getpass
import os
import sys
from collections.abc import Awaitable, Callable, Sequence
from pathlib import Path

from sqlalchemy import update
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.core.clock import utc_now
from app.core.config import get_database_settings
from app.core.emails import normalize_email
from app.core.errors import DomainError
from app.db.session import create_engine, create_sessionmaker
from app.models import RefreshToken, User, UserRole
from app.services.account.reapply import reapply_deletions
from app.services.auth import create_user
from app.services.catalog_seed.mapping import DEFAULT_MAPPING, MappingError
from app.services.catalog_seed.off_dump import OffDumpError
from app.services.catalog_seed.runner import (
    format_generic,
    format_off,
    format_staples,
    run_generic,
    run_off,
    run_staples,
)
from app.services.catalog_seed.usda import UsdaFormatError
from app.services.sync.epoch import bump_sync_epoch

PASSWORD_ENV = "VYTA_ADMIN_PASSWORD"  # noqa: S105  (env var name, not a secret)

Work = Callable[[async_sessionmaker[AsyncSession]], Awaitable[None]]


def _read_password() -> str:
    from_env = os.environ.get(PASSWORD_ENV)
    if from_env:
        return from_env
    first = getpass.getpass("Password: ")
    if first != getpass.getpass("Repeat password: "):
        raise SystemExit("Passwords do not match")
    return first


async def _with_sessionmaker(work: Work) -> None:
    engine = create_engine(get_database_settings().DATABASE_URL)
    try:
        await work(create_sessionmaker(engine))
    finally:
        await engine.dispose()


async def _create_admin(email: str, password: str) -> None:
    async def work(sessionmaker: async_sessionmaker[AsyncSession]) -> None:
        async with sessionmaker() as session:
            await create_user(session, email=email, password=password, role=UserRole.ADMIN)

    await _with_sessionmaker(work)


async def _bump_epoch() -> int:
    epochs: list[int] = []

    async def work(sessionmaker: async_sessionmaker[AsyncSession]) -> None:
        async with sessionmaker() as session:
            epochs.append(await bump_sync_epoch(session))
            await session.commit()

    await _with_sessionmaker(work)
    return epochs[0]


async def _revoke_everything() -> int:
    """Revoke every live session of every user and invalidate outstanding access tokens."""
    counts: list[int] = []

    async def work(sessionmaker: async_sessionmaker[AsyncSession]) -> None:
        async with sessionmaker() as session, session.begin():
            await session.execute(update(User).values(session_version=User.session_version + 1))
            result = await session.execute(
                update(RefreshToken)
                .where(RefreshToken.revoked_at.is_(None))
                .values(revoked_at=utc_now())
            )
            counts.append(int(result.rowcount))  # type: ignore[attr-defined]

    await _with_sessionmaker(work)
    return counts[0]


async def _reapply(ledger: Path) -> tuple[int, int]:
    out: list[tuple[int, int]] = []

    async def work(sessionmaker: async_sessionmaker[AsyncSession]) -> None:
        result = await reapply_deletions(sessionmaker, ledger, utc_now)
        out.append((result.requested, result.deleted))

    await _with_sessionmaker(work)
    return out[0]


async def _import_generic(files: list[Path], mapping: Path, *, prune: bool) -> str:
    out: list[str] = []

    async def work(sessionmaker: async_sessionmaker[AsyncSession]) -> None:
        out.append(format_generic(await run_generic(sessionmaker, files, mapping, prune=prune)))

    await _with_sessionmaker(work)
    return out[0]


async def _import_off(file: Path, *, dry_run: bool) -> str:
    if dry_run:
        return format_off(await run_off(None, file), dry_run=True)
    out: list[str] = []

    async def work(sessionmaker: async_sessionmaker[AsyncSession]) -> None:
        out.append(format_off(await run_off(sessionmaker, file), dry_run=False))

    await _with_sessionmaker(work)
    return out[0]


async def _import_staples(file: Path, *, dry_run: bool, prune: bool) -> str:
    if dry_run:
        return format_staples(await run_staples(None, file), dry_run=True)
    out: list[str] = []

    async def work(sessionmaker: async_sessionmaker[AsyncSession]) -> None:
        out.append(
            format_staples(await run_staples(sessionmaker, file, prune=prune), dry_run=False)
        )

    await _with_sessionmaker(work)
    return out[0]


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="python -m app.cli")
    sub = parser.add_subparsers(dest="command", required=True)
    create = sub.add_parser("create-admin", help="create an administrator account")
    create.add_argument("--email", required=True)
    sub.add_parser("bump-sync-epoch", help="make every client re-pull from scratch")
    reapply = sub.add_parser("reapply-deletions", help="replay the account deletion ledger")
    reapply.add_argument("--ledger", type=Path, required=True)
    sub.add_parser("revoke-all-sessions", help="log every user out")
    generic = sub.add_parser("import-generic", help="import the curated generic foods")
    generic.add_argument("--source", choices=["usda"], default="usda")
    generic.add_argument(
        "--file", type=Path, action="append", required=True, help="dataset .zip or directory"
    )
    generic.add_argument("--mapping", type=Path, default=DEFAULT_MAPPING)
    generic.add_argument(
        "--prune", action="store_true", help="hide imported foods that left the mapping"
    )
    staples = sub.add_parser(
        "import-staples", help="medians of Russian staples (творог, кефир, ...) from an OFF export"
    )
    staples.add_argument("--file", type=Path, required=True)
    staples.add_argument("--dry-run", action="store_true", help="only print the medians")
    staples.add_argument("--prune", action="store_true", help="hide staples no longer produced")
    off = sub.add_parser("import-off", help="import Russian products from an OFF export")
    off.add_argument("--file", type=Path, required=True, help=".csv/.csv.gz/.jsonl/.jsonl.gz")
    off.add_argument("--dry-run", action="store_true", help="only count qualifying products")
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    args = _build_parser().parse_args(argv)
    try:
        return _run(args)
    except DomainError as exc:
        print(f"Error: {exc.title} ({exc.code})", file=sys.stderr)
        return 1
    except (MappingError, UsdaFormatError, OffDumpError, OSError) as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1


def _run(args: argparse.Namespace) -> int:
    if args.command == "import-generic":
        print(asyncio.run(_import_generic(args.file, args.mapping, prune=args.prune)))
        return 0
    if args.command == "import-staples":
        print(asyncio.run(_import_staples(args.file, dry_run=args.dry_run, prune=args.prune)))
        return 0
    if args.command == "import-off":
        print(asyncio.run(_import_off(args.file, dry_run=args.dry_run)))
        return 0
    if args.command == "bump-sync-epoch":
        print(f"Sync epoch is now {asyncio.run(_bump_epoch())}")
        return 0
    if args.command == "revoke-all-sessions":
        print(f"Revoked {asyncio.run(_revoke_everything())} sessions")
        return 0
    if args.command == "reapply-deletions":
        requested, deleted = asyncio.run(_reapply(args.ledger))
        print(f"Ledger: {requested} deletions requested, {deleted} accounts deleted")
        return 0
    try:
        email = normalize_email(args.email, strict=True)
    except ValueError as exc:
        print(f"Invalid email: {exc}", file=sys.stderr)
        return 2
    asyncio.run(_create_admin(email, _read_password()))
    print(f"Admin created: {email}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
