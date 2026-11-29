"""Extension point: features that store user data outside the rows the cascade removes.

A participant returns the storage keys (files) owned by the user while the deletion transaction
holds its locks; the keys are queued in `pending_file_deletions` in the same transaction, so a
crash after commit cannot orphan a file. Slice 4.7 registers the photo store here.
"""

import uuid
from collections.abc import Sequence
from typing import Protocol

from sqlalchemy.ext.asyncio import AsyncSession


class AccountDeletionParticipant(Protocol):
    async def storage_keys(self, session: AsyncSession, user_id: uuid.UUID) -> Sequence[str]: ...


PARTICIPANTS: list[AccountDeletionParticipant] = []


def register_participant(participant: AccountDeletionParticipant) -> None:
    PARTICIPANTS.append(participant)
