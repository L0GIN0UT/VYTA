import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Literal

import structlog
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core import security
from app.core.errors import InvalidCursor, NotFound
from app.models import Invite, User

log = structlog.get_logger()


def invite_status(invite: Invite, now: datetime) -> Literal["active", "used", "expired", "revoked"]:
    if invite.used_by is not None:
        return "used"
    if invite.revoked_at is not None:
        return "revoked"
    if invite.expires_at <= now:
        return "expired"
    return "active"


def encode_cursor(invite_id: uuid.UUID) -> str:
    return security.b64url_encode(f"v1:{invite_id}")


def decode_cursor(cursor: str) -> uuid.UUID:
    try:
        version, _, value = security.b64url_decode(cursor).partition(":")
        if version != "v1":
            raise ValueError("unknown cursor version")
        return uuid.UUID(value)
    except ValueError as exc:  # includes UnicodeDecodeError / binascii.Error
        raise InvalidCursor from exc


@dataclass(frozen=True)
class InviteListing:
    invite: Invite
    status: Literal["active", "used", "expired", "revoked"]
    used_by_email: str | None


@dataclass(frozen=True)
class InvitePageResult:
    items: list[InviteListing]
    next_cursor: str | None


class InviteService:
    """Admin-side invite management. Callers must already have checked the admin role."""

    def __init__(self, session: AsyncSession, clock: Callable[[], datetime]) -> None:
        self._session = session
        self._clock = clock

    async def create(
        self, *, admin: User, expires_in_days: int, note: str | None
    ) -> tuple[Invite, str]:
        now = self._clock()
        code = security.generate_invite_code()
        invite = Invite(
            code_hash=security.hash_invite_code(code),
            created_by=admin.id,
            note=(note.strip() or None) if note else None,
            created_at=now,
            expires_at=now + timedelta(days=expires_in_days),
        )
        self._session.add(invite)
        await self._session.commit()
        log.info("invite_created", invite_id=str(invite.id), admin_id=str(admin.id))
        return invite, security.format_invite_code(code)

    async def list_page(self, *, limit: int, cursor: str | None) -> InvitePageResult:
        """Newest first (UUIDv7 ids are creation-ordered), keyset-paginated."""
        now = self._clock()
        stmt = (
            select(Invite, User.email)
            .outerjoin(User, User.id == Invite.used_by)
            .order_by(Invite.id.desc())
            .limit(limit + 1)
        )
        if cursor is not None:
            stmt = stmt.where(Invite.id < decode_cursor(cursor))
        rows = (await self._session.execute(stmt)).all()
        page = rows[:limit]
        items = [InviteListing(inv, invite_status(inv, now), email) for inv, email in page]
        next_cursor = encode_cursor(page[-1][0].id) if len(rows) > limit else None
        return InvitePageResult(items=items, next_cursor=next_cursor)

    async def revoke(self, raw_invite_id: str) -> None:
        try:
            invite_id = uuid.UUID(raw_invite_id)
        except ValueError as exc:
            raise NotFound from exc
        invite = (
            await self._session.execute(
                select(Invite).where(Invite.id == invite_id).with_for_update()
            )
        ).scalar_one_or_none()
        if invite is None:
            raise NotFound
        # Idempotent; a used invite stays "used" (the account already exists).
        if invite.used_by is None and invite.revoked_at is None:
            invite.revoked_at = self._clock()
            await self._session.commit()
            log.info("invite_revoked", invite_id=str(invite.id))
