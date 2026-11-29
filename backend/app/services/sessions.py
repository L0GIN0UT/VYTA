"""Bulk session (refresh token) operations and the user lock helpers.

Canonical lock order for a transaction touching a user's sessions (docs/architecture.md
section 8): refresh_tokens (ORDER BY id) -> user_sync_state -> users row.

- Token rows are locked in id order; ids are UUIDv7 and only the *order* matters, as long as every
  locker uses the same one (`ORDER BY id`). The refresh/logout path locks the whole family that
  way before reading the presented token.
- Disable/enable/password reset/password change lock the users row with FOR NO KEY UPDATE.
  `lock_user` is ALWAYS preceded by `lock_user_tokens`: these flows must use the single entry
  point `lock_user_for_credential_change` and never call `lock_user` on its own. A
  concurrent refresh/login INSERT of a token (FOR KEY SHARE on the user) must not conflict.
  They never need user_sync_state.
- Account DELETE is different: DELETE takes FOR UPDATE on the user row, which DOES conflict with
  the KEY SHARE taken by a token insert and by a sync push (rows referencing the user). A sync
  push holds the user_sync_state lock and then takes that KEY SHARE, so deletion must first take
  tokens, then the user_sync_state lock (`lock_user_for_deletion`) and only then delete the user.
  A deadlock (40P01) is still possible in theory; the deletion transaction retries it.
- Assumes READ COMMITTED (the default): the UPDATE that follows the locks sees tokens committed
  by a concurrent login while this transaction waited.
"""

import uuid
from datetime import datetime

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import RefreshToken, User
from app.services.sync.seq import lock_sync_state


async def lock_user_tokens(session: AsyncSession, user_id: uuid.UUID) -> None:
    """Row-lock all refresh tokens of the user in id order (no deadlock with a refresh)."""
    await session.execute(
        select(RefreshToken.id)
        .where(RefreshToken.user_id == user_id)
        .order_by(RefreshToken.id)
        .with_for_update()
    )


async def lock_user(session: AsyncSession, user_id: uuid.UUID) -> User | None:
    """Lock the user row FOR NO KEY UPDATE and return it fresh (None if it does not exist).

    Low level: callers must already hold `lock_user_tokens`; use
    `lock_user_for_credential_change` instead of calling this directly.
    """
    return (
        await session.execute(
            select(User)
            .where(User.id == user_id)
            .with_for_update(key_share=True)
            .execution_options(populate_existing=True)
        )
    ).scalar_one_or_none()


async def lock_user_for_credential_change(session: AsyncSession, user_id: uuid.UUID) -> User | None:
    """Entry point for disable/enable/password reset/password change.

    Takes the locks in canonical order (refresh_tokens by id, then the user row FOR NO KEY
    UPDATE) and returns the fresh user (None if it does not exist). Follow with
    `revoke_all_sessions` in the same transaction.
    """
    await lock_user_tokens(session, user_id)
    return await lock_user(session, user_id)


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


async def lock_user_for_deletion(session: AsyncSession, user_id: uuid.UUID) -> User | None:
    """Take the locks of an account DELETE in canonical order; returns the locked user row.

    refresh_tokens (by id) -> user_sync_state (FOR UPDATE) -> users (FOR UPDATE). The caller
    deletes the user in the same transaction and retries on 40P01.
    """
    await lock_user_tokens(session, user_id)
    await lock_sync_state(session, user_id)
    return (
        await session.execute(
            select(User)
            .where(User.id == user_id)
            .with_for_update()
            .execution_options(populate_existing=True)
        )
    ).scalar_one_or_none()
