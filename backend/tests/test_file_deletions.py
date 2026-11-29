import pytest
from fastapi import FastAPI
from sqlalchemy.exc import IntegrityError

from app.services.file_deletions import enqueue_file_deletion
from tests.helpers import count_rows


async def test_enqueue_is_idempotent_per_storage_key(api_app: FastAPI) -> None:
    async with api_app.state.sessionmaker() as session:
        await enqueue_file_deletion(session, "photos/a.jpg", "account_deleted")
        await enqueue_file_deletion(session, "photos/a.jpg", "account_deleted")
        await enqueue_file_deletion(session, "photos/b.jpg", "account_deleted")
        await session.commit()
    assert await count_rows(api_app, "pending_file_deletions") == 2


async def test_enqueue_rejects_empty_reason(api_app: FastAPI) -> None:
    async with api_app.state.sessionmaker() as session:
        with pytest.raises(IntegrityError):
            await enqueue_file_deletion(session, "photos/c.jpg", "")
