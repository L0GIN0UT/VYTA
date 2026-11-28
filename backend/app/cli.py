"""Operator CLI: `python -m app.cli create-admin --email you@example.com`."""

import argparse
import asyncio
import getpass
import os
import sys
from collections.abc import Sequence

from app.core.config import get_database_settings
from app.core.emails import normalize_email
from app.core.errors import DomainError
from app.db.session import create_engine, create_sessionmaker
from app.models import UserRole
from app.services.auth import create_user

PASSWORD_ENV = "VYTA_ADMIN_PASSWORD"  # noqa: S105  (env var name, not a secret)


def _read_password() -> str:
    from_env = os.environ.get(PASSWORD_ENV)
    if from_env:
        return from_env
    first = getpass.getpass("Password: ")
    if first != getpass.getpass("Repeat password: "):
        raise SystemExit("Passwords do not match")
    return first


async def _create_admin(email: str, password: str) -> None:
    engine = create_engine(get_database_settings().DATABASE_URL)
    try:
        async with create_sessionmaker(engine)() as session:
            await create_user(session, email=email, password=password, role=UserRole.ADMIN)
    finally:
        await engine.dispose()


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m app.cli")
    sub = parser.add_subparsers(dest="command", required=True)
    create = sub.add_parser("create-admin", help="create an administrator account")
    create.add_argument("--email", required=True)
    args = parser.parse_args(argv)

    try:
        email = normalize_email(args.email, strict=True)
    except ValueError as exc:
        print(f"Invalid email: {exc}", file=sys.stderr)
        return 2
    password = _read_password()
    try:
        asyncio.run(_create_admin(email, password))
    except DomainError as exc:
        print(f"Error: {exc.title} ({exc.code})", file=sys.stderr)
        return 1
    print(f"Admin created: {email}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
