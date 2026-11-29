"""Queue of stored files to delete after the row that owned them is gone."""

from sqlalchemy.dialects.postgresql import insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import PendingFileDeletion


async def enqueue_file_deletion(session: AsyncSession, storage_key: str, reason: str) -> None:
    """Queue `storage_key` in the caller's transaction.

    ON CONFLICT DO NOTHING: enqueueing the same key twice (retried deletion, overlapping flows)
    is harmless and must not fail the surrounding transaction.
    """
    await session.execute(
        insert(PendingFileDeletion)
        .values(storage_key=storage_key, reason=reason)
        .on_conflict_do_nothing(index_elements=[PendingFileDeletion.storage_key])
    )
