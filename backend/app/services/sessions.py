"""Bulk session (refresh token) operations.

Canonical lock order for any transaction touching a user's sessions (docs/architecture.md
section 8): refresh_tokens (ORDER BY id) -> users row -> user_sync_state.

- Token rows are locked in id order; ids are UUIDv7 and only the *order* matters, as long as every
  locker uses the same one (`ORDER BY id`). Never lock a token before this helper in a flow that
  also locks several.
- The users row is locked with FOR NO KEY UPDATE (`lock_user`), not FOR UPDATE: a concurrent
  refresh/login INSERT of a refresh token takes FOR KEY SHARE on the user row and must not
  conflict with a disable/enable/delete flow. Callers call `lock_user_tokens` BEFORE `lock_user`.
- Assumes READ COMMITTED (the default): the UPDATE that follows the locks sees tokens committed
  by a concurrent login while this transaction waited.
"""

import uuid
from datetime import datetime

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import RefreshToken, User


async def lock_user_tokens(session: AsyncSession, user_id: uuid.UUID) -> None:
    """Row-lock all refresh tokens of the user in id order (no deadlock with a refresh)."""
    await session.execute(
        select(RefreshToken.id)
        .where(RefreshToken.user_id == user_id)
        .order_by(RefreshToken.id)
        .with_for_update()
    )


async def lock_user(session: AsyncSession, user_id: uuid.UUID) -> User | None:
    """Lock the user row FOR NO KEY UPDATE and return it fresh (None if it does not exist)."""
    return (
        await session.execute(
            select(User)
            .where(User.id == user_id)
            .with_for_update(key_share=True)
            .execution_options(populate_existing=True)
        )
    ).scalar_one_or_none()


async def revoke_all_sessions(session: AsyncSession, user_id: uuid.UUID, now: datetime) -> int:
    """Revoke all live refresh tokens of the user and bump `users.session_version`.

    Returns how many tokens were revoked. The bump makes a concurrent login that verified the old
    credentials fail its re-check. Already revoked tokens keep their original `revoked_at`. The
    caller commits. Access tokens stay valid until they expire unless the user is also disabled
    (`current_user` checks status).
    """
    await lock_user_tokens(session, user_id)
    await session.execute(
        update(User).where(User.id == user_id).values(session_version=User.session_version + 1)
    )
    result = await session.execute(
        update(RefreshToken)
        .where(RefreshToken.user_id == user_id, RefreshToken.revoked_at.is_(None))
        .values(revoked_at=now)
    )
    return int(result.rowcount)  # type: ignore[attr-defined]
