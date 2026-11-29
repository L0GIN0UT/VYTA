"""Bulk session (refresh token) operations that must follow the lock order of
docs/architecture.md section 8: refresh_tokens rows (ORDER BY id) before anything else of the user.
"""

import uuid
from datetime import datetime

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import RefreshToken


async def lock_user_tokens(session: AsyncSession, user_id: uuid.UUID) -> None:
    """Row-lock all refresh tokens of the user in id order (no deadlock with a refresh)."""
    await session.execute(
        select(RefreshToken.id)
        .where(RefreshToken.user_id == user_id)
        .order_by(RefreshToken.id)
        .with_for_update()
    )


async def revoke_all_sessions(session: AsyncSession, user_id: uuid.UUID, now: datetime) -> int:
    """Revoke all live refresh tokens of the user; returns how many were revoked.

    Already revoked tokens keep their original `revoked_at`. The caller commits. Access tokens
    stay valid until expiry unless the user is also disabled (`current_user` checks status).
    """
    await lock_user_tokens(session, user_id)
    result = await session.execute(
        update(RefreshToken)
        .where(RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None))
        .values(revoked_at=now)
    )
    return int(result.rowcount)  # type: ignore[attr-defined]
