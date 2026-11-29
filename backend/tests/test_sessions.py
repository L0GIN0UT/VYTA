from datetime import datetime, timedelta

import pytest
from fastapi import FastAPI
from sqlalchemy import select
from sqlalchemy.exc import DBAPIError

from app.core import security
from app.core.errors import CursorReset
from app.models import RefreshToken, User
from app.services.sessions import lock_user_tokens, revoke_all_sessions
from tests.conftest import MutableClock
from tests.helpers import make_user


def _token(user: User, now: datetime, **kw: object) -> RefreshToken:
    return RefreshToken(
        user_id=user.id,
        token_hash=security.hash_refresh_token(security.generate_refresh_token()),
        family_id=user.id,
        created_at=now,
        expires_at=now + timedelta(days=1),
        **kw,
    )


async def test_revoke_all_sessions_only_touches_that_user(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    other = await make_user(api_app, "other@example.com")
    already = clock.now - timedelta(hours=1)
    async with api_app.state.sessionmaker() as s:
        s.add_all(
            [
                _token(admin, clock.now),
                _token(admin, clock.now),
                _token(admin, clock.now, revoked_at=already),
                _token(other, clock.now),
            ]
        )
        await s.commit()
    async with api_app.state.sessionmaker() as s:
        count = await revoke_all_sessions(s, admin.id, clock.now)
        await s.commit()
    assert count == 2
    async with api_app.state.sessionmaker() as s:
        rows = (await s.scalars(select(RefreshToken))).all()
    assert all(r.revoked_at is None for r in rows if r.user_id == other.id)
    mine = [r.revoked_at for r in rows if r.user_id == admin.id]
    assert None not in mine
    # An earlier revocation timestamp is preserved (the reuse-grace logic relies on it).
    assert already in mine


async def test_lock_user_tokens_holds_row_locks_until_transaction_ends(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    async with api_app.state.sessionmaker() as s:
        s.add(_token(admin, clock.now))
        await s.commit()
    probe = select(RefreshToken.id).where(RefreshToken.user_id == admin.id)
    async with api_app.state.sessionmaker() as holder:
        await lock_user_tokens(holder, admin.id)
        async with api_app.state.sessionmaker() as other:
            with pytest.raises(DBAPIError, match="lock"):
                await other.execute(probe.with_for_update(nowait=True))
        await holder.rollback()
    async with api_app.state.sessionmaker() as other:
        await other.execute(probe.with_for_update(nowait=True))


def test_cursor_reset_carries_optional_reason() -> None:
    assert CursorReset().extra == {}
    assert CursorReset(reason="epoch_changed").extra == {"reason": "epoch_changed"}
