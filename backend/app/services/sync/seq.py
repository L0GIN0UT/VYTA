"""Per-user change counter (`server_seq`).

Every write that must be visible to `pull` takes its sequence number from `allocate_seq` and
nowhere else, inside the same transaction as the row write. The counter row is locked for the
whole transaction, so concurrent writers of one user are serialized and commit in sequence order:
a reader can never observe seq N+1 while N is still uncommitted (no gaps behind the cursor).
Keep such transactions short and free of network calls.
"""

import uuid

from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import UserGone
from app.db.errors import FOREIGN_KEY_VIOLATION, sqlstate_of
from app.models import UserSyncState


async def lock_sync_state(session: AsyncSession, user_id: uuid.UUID) -> None:
    """Serialize this transaction behind other writers of `user_id` (creates the counter row).

    Raises UserGone when the account no longer exists (deleted while this request waited): the
    counter row's foreign key fails, or the row vanished with the user after the lock wait.
    """
    try:
        await session.execute(
            insert(UserSyncState).values(user_id=user_id, last_seq=0).on_conflict_do_nothing()
        )
    except IntegrityError as exc:
        if sqlstate_of(exc) == FOREIGN_KEY_VIOLATION:
            raise UserGone from exc
        raise
    locked = await session.scalar(
        select(UserSyncState.user_id).where(UserSyncState.user_id == user_id).with_for_update()
    )
    if locked is None:  # the row was deleted (with its user) while we waited for the lock
        raise UserGone


async def allocate_seq(session: AsyncSession, user_id: uuid.UUID) -> int:
    """Next sequence number for `user_id`; holds the counter row lock until commit."""
    stmt = (
        insert(UserSyncState)
        .values(user_id=user_id, last_seq=1)
        .on_conflict_do_update(
            index_elements=[UserSyncState.user_id],
            set_={"last_seq": UserSyncState.last_seq + 1},
        )
        .returning(UserSyncState.last_seq)
    )
    seq: int = (await session.execute(stmt)).scalar_one()
    return seq


async def current_seq(session: AsyncSession, user_id: uuid.UUID) -> int:
    value = await session.scalar(
        select(UserSyncState.last_seq).where(UserSyncState.user_id == user_id)
    )
    return value or 0
