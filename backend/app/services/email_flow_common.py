"""Small helpers shared by the registration and password e-mail flows."""

import uuid
from collections.abc import Awaitable, Callable
from datetime import datetime

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.models import Invite
from app.services.email_codes import Issued, IssueResult
from app.services.mail import MailMessage
from app.services.mail_templates import render_code_mail

# Called once a request is known to be worth answering (invite valid / address given): the
# silent per-address throttle lives behind it. Returns False when the bucket is spent.
AddressGate = Callable[[], Awaitable[bool]]


def invite_usable(invite: Invite, now: datetime) -> bool:
    return invite.used_by is None and invite.revoked_at is None and invite.expires_at > now


async def lock_invite(
    session: AsyncSession, invite_id: uuid.UUID, *, key_share_only: bool = False
) -> Invite | None:
    """Row-lock an invite. Lock order everywhere: invites -> email_codes / email_tokens.

    FOR NO KEY UPDATE (the default) is enough to serialize completions and does not conflict
    with the FOR KEY SHARE that inserting a code/token row takes on the invite; `start` takes
    the weaker FOR KEY SHARE since it only needs the invite to stay valid while it issues.
    """
    return (
        await session.execute(
            select(Invite)
            .where(Invite.id == invite_id)
            .with_for_update(read=key_share_only, key_share=True)
            .execution_options(populate_existing=True)
        )
    ).scalar_one_or_none()


def code_mail(
    result: IssueResult, *, purpose: str, to: str, settings: Settings
) -> MailMessage | None:
    """The mail for a freshly issued code, or None when nothing was issued."""
    if not isinstance(result, Issued):
        return None
    return render_code_mail(
        purpose=purpose, to=to, code=result.code, ttl_minutes=settings.EMAIL_CODE_TTL_MIN
    )
