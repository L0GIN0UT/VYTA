"""Re-check of the acting admin inside the write transaction.

`require_admin` reads the user in its own earlier transaction; an admin disabled or demoted in
between must not complete an in-flight action. The row is locked FOR SHARE so a concurrent
disable (which updates it) waits for, or is ordered before, this transaction.
"""

import uuid

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import Forbidden
from app.models import User, UserRole, UserStatus


async def require_active_admin(session: AsyncSession, admin_id: uuid.UUID) -> None:
    found = await session.scalar(
        select(User.id)
        .where(
            User.id == admin_id,
            User.role == UserRole.ADMIN,
            User.status == UserStatus.ACTIVE,
        )
        .with_for_update(read=True)
    )
    if found is None:
        raise Forbidden
