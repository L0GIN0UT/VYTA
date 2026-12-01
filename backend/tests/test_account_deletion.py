import asyncio
import uuid
from collections.abc import Iterator, Sequence
from pathlib import Path

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.clock import utc_now
from app.models import Base, FoodStatus, User, UserRole
from app.services.account import participants
from app.services.account.deletion import AccountDeleter
from app.services.account.ledger import DeletionLedger, ledger_path, pending_deletions, read_ledger
from app.services.sync.seq import lock_sync_state
from tests.catalog_support import insert_food, user_id_of
from tests.conftest import ADMIN_EMAIL, ADMIN_PASSWORD, MutableClock
from tests.helpers import PASSWORD, count_rows, fetch_all, fetch_scalar, make_invite, make_user
from tests.sync_support import (
    entry,
    entry_op,
    food,
    food_op,
    goal_plan,
    goal_plan_op,
    profile_op,
    push,
    push_ok,
    water,
    weight_op,
)

Headers = dict[str, str]


@pytest.fixture(autouse=True)
def ledger_dir(api_app: FastAPI, tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Path:
    monkeypatch.setattr(api_app.state.settings, "ACCOUNT_DELETION_LEDGER_DIR", tmp_path)
    return tmp_path


async def delete(
    api: httpx.AsyncClient, headers: Headers, password: str = PASSWORD
) -> httpx.Response:
    return await api.post("/v1/me/delete", json={"password": password}, headers=headers)


async def user_tables_counts(app: FastAPI, user_id: uuid.UUID) -> dict[str, int]:
    """Rows referencing the user in every table with a FK to users.id."""
    counts: dict[str, int] = {}
    for table in Base.metadata.tables.values():
        for fk in table.foreign_keys:
            if fk.column.table.name == "users":
                sql = f'SELECT count(*) FROM "{table.name}" WHERE "{fk.parent.name}" = :u'  # noqa: S608
                async with app.state.engine.connect() as conn:
                    n = (await conn.execute(text(sql), {"u": user_id})).scalar_one()
                counts[f"{table.name}.{fk.parent.name}"] = int(n)
    return counts


async def populate(
    api: httpx.AsyncClient, app: FastAPI, clock: MutableClock, headers: Headers
) -> uuid.UUID:
    alice = await user_id_of(app, "alice@example.com")
    f = food(name="Мой хлеб")
    await push_ok(
        api,
        headers,
        food_op(f),
        profile_op(),
        goal_plan_op(goal_plan()),
        weight_op(),
        entry_op(entry(food_id=f["id"])),
        {
            "op_id": str(uuid.uuid4()),
            "entity": "water_entry",
            "entity_id": (w := water())["id"],
            "op_type": "upsert",
            "payload": w,
        },
    )
    approved = await insert_food(app, name="Одобренное", owner=alice, status=FoodStatus.APPROVED)
    async with app.state.engine.begin() as conn:
        await conn.execute(
            text(
                "INSERT INTO food_units (id, food_id, owner_id, name, grams, updated_at) "
                "VALUES (:id, :f, :o, 'шт', 10, 1)"
            ),
            {"id": uuid.uuid4(), "f": approved, "o": alice},
        )
        await conn.execute(
            text(
                "INSERT INTO email_codes "
                "(id, purpose, email, user_id, code_hash, expires_at, created_at) "
                "VALUES (:id, 'password_reset', 'alice@example.com', :u, :h, "
                "now() + interval '1 hour', now())"
            ),
            {"id": uuid.uuid4(), "u": alice, "h": "a" * 64},
        )
    await make_invite(app, clock, await _user(app, alice))
    return approved


async def _user(app: FastAPI, user_id: uuid.UUID) -> User:
    async with app.state.sessionmaker() as session:
        user = await session.get(User, user_id)
    assert user is not None
    return user


async def test_wrong_password_deletes_nothing(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, ledger_dir: Path
) -> None:
    resp = await delete(api, alice_h, "wrong password!!")
    assert resp.status_code == 403
    assert resp.json()["code"] == "invalid_password"
    assert await count_rows(api_app, "users") == 1
    assert not ledger_path(ledger_dir).exists()
    assert (await api.get("/v1/me", headers=alice_h)).status_code == 200


async def test_requires_auth_and_rejects_extra_fields(
    api: httpx.AsyncClient, alice_h: Headers
) -> None:
    assert (await api.post("/v1/me/delete", json={"password": "x"})).status_code == 401
    resp = await api.post(
        "/v1/me/delete", json={"password": PASSWORD, "user_id": str(uuid.uuid4())}, headers=alice_h
    )
    assert resp.status_code == 422


async def test_deletion_removes_everything_and_anonymises_approved_foods(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    clock: MutableClock,
    alice_h: Headers,
    bob_h: Headers,
    ledger_dir: Path,
) -> None:
    approved = await populate(api, api_app, clock, alice_h)
    bob_food = food(name="Боб")
    await push_ok(api, bob_h, food_op(bob_food))
    alice = await user_id_of(api_app, "alice@example.com")
    before = await user_tables_counts(api_app, alice)
    assert before["foods.created_by"] == 2 and before["email_codes.user_id"] == 1
    assert before["user_profiles.user_id"] == 1 and before["goal_plans.user_id"] == 1
    assert before["weight_entries.user_id"] == 1

    resp = await delete(api, alice_h)
    assert resp.status_code == 204

    after = await user_tables_counts(api_app, alice)
    assert all(n == 0 for n in after.values()), after
    row = (
        await fetch_all(
            api_app,
            f"SELECT created_by, status FROM foods WHERE id = '{approved}'",  # noqa: S608
        )
    )[0]
    assert row.created_by is None and row.status == "approved"
    units = await fetch_scalar(
        api_app,
        f"SELECT count(*) FROM food_units WHERE food_id = '{approved}' AND owner_id IS NULL",  # noqa: S608
    )
    assert units == 1
    assert await count_rows(api_app, "foods") == 2  # approved (anonymised) + bob's
    assert (await api.get("/v1/me", headers=alice_h)).status_code == 401
    login = await api.post(
        "/v1/auth/login", json={"email": "alice@example.com", "password": PASSWORD}
    )
    assert login.status_code == 401
    bob_export = await api.get("/v1/me/export", headers=bob_h)
    assert bob_bob_ok(bob_export, bob_food["id"])
    entries = read_ledger(ledger_path(ledger_dir))
    assert [e.user_id for e in entries] == [alice] and entries[0].event == "requested"
    assert "alice@example.com" not in ledger_path(ledger_dir).read_text()
    # The e-mail can be registered again.
    await make_user(api_app, "alice@example.com")


def bob_bob_ok(resp: httpx.Response, food_id: str) -> bool:
    return resp.status_code == 200 and food_id in resp.text


async def test_last_admin_cannot_delete_but_one_of_two_can(
    api: httpx.AsyncClient, api_app: FastAPI, admin: object, admin_h: Headers
) -> None:
    resp = await delete(api, admin_h, ADMIN_PASSWORD)
    assert resp.status_code == 409
    assert resp.json()["code"] == "last_admin"
    assert await count_rows(api_app, "users") == 1
    await make_user(api_app, "second@example.com", role=UserRole.ADMIN)
    assert (await delete(api, admin_h, ADMIN_PASSWORD)).status_code == 204
    assert ADMIN_EMAIL not in {r.email for r in await fetch_all(api_app, "SELECT email FROM users")}


async def test_lock_timeout_gives_503_and_nothing_is_deleted_or_ledgered(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    alice_h: Headers,
    ledger_dir: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(api_app.state.settings, "SYNC_LOCK_TIMEOUT_MS", 300)
    alice = await user_id_of(api_app, "alice@example.com")
    async with api_app.state.sessionmaker() as holder:
        await lock_sync_state(holder, alice)  # a push in flight
        resp = await delete(api, alice_h)
        assert resp.status_code == 503
        assert resp.json()["code"] == "temporarily_unavailable"
        assert "retry-after" in resp.headers
        await holder.rollback()
    assert await count_rows(api_app, "users") == 1
    assert not ledger_path(ledger_dir).exists()
    assert (await delete(api, alice_h)).status_code == 204


async def test_delete_racing_a_push_never_orphans_or_500s(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    alice = await user_id_of(api_app, "alice@example.com")
    ops = [entry_op(entry()) for _ in range(50)]
    push_resp, delete_resp = await asyncio.gather(push(api, alice_h, ops), delete(api, alice_h))
    assert push_resp.status_code in (200, 401, 429, 503), push_resp.text
    assert delete_resp.status_code in (204, 503)
    if delete_resp.status_code == 204:
        assert all(n == 0 for n in (await user_tables_counts(api_app, alice)).values())


async def test_delete_is_rate_limited(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(api_app.state.settings, "ACCOUNT_DELETE_RATE_LIMIT", 2)
    assert (await delete(api, alice_h, "wrong password!!")).status_code == 403
    assert (await delete(api, alice_h, "wrong password!!")).status_code == 403
    limited = await delete(api, alice_h, "wrong password!!")
    assert limited.status_code == 429


class _Photos:
    async def storage_keys(self, session: AsyncSession, user_id: uuid.UUID) -> Sequence[str]:
        return [f"photos/{user_id}/a.jpg", f"photos/{user_id}/b.jpg"]


@pytest.fixture
def photo_participant() -> Iterator[None]:
    participants.register_participant(_Photos())
    yield
    participants.PARTICIPANTS.clear()


async def test_participant_files_are_queued_in_the_same_transaction(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, photo_participant: None
) -> None:
    assert (await delete(api, alice_h)).status_code == 204
    assert await count_rows(api_app, "pending_file_deletions") == 2
    reasons = await fetch_all(api_app, "SELECT DISTINCT reason FROM pending_file_deletions")
    assert [r.reason for r in reasons] == ["account_deleted"]


async def test_pending_deletions_from_ledger_events() -> None:
    a, b = uuid.uuid4(), uuid.uuid4()
    from datetime import UTC, datetime

    from app.services.account.ledger import LedgerEntry

    now = datetime.now(UTC)
    entries = [
        LedgerEntry("requested", a, now),
        LedgerEntry("requested", b, now),
        LedgerEntry("cancelled", b, now),
    ]
    assert pending_deletions(entries) == [a]


async def test_two_admins_deleting_concurrently_never_leave_zero_admins(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    headers: list[Headers] = []
    for email in ("a1@example.com", "a2@example.com"):
        await make_user(api_app, email, role=UserRole.ADMIN)
        login = await api.post("/v1/auth/login", json={"email": email, "password": PASSWORD})
        headers.append({"Authorization": f"Bearer {login.json()['access_token']}"})
    first, second = await asyncio.gather(delete(api, headers[0]), delete(api, headers[1]))
    assert {first.status_code, second.status_code} <= {204, 409, 503}
    assert 204 in (first.status_code, second.status_code) or 503 in (
        first.status_code,
        second.status_code,
    )
    assert await fetch_scalar(api_app, "SELECT count(*) FROM users WHERE role = 'admin'") >= 1


class _Gate:
    """Participant that parks the deletion transaction (locks held) until released."""

    def __init__(self) -> None:
        self.reached = asyncio.Event()
        self.release = asyncio.Event()

    async def storage_keys(self, session: AsyncSession, user_id: uuid.UUID) -> Sequence[str]:
        self.reached.set()
        await self.release.wait()
        return []


@pytest.fixture
def gate() -> Iterator[_Gate]:
    g = _Gate()
    participants.register_participant(g)
    yield g
    participants.PARTICIPANTS.clear()


async def test_push_waiting_behind_a_deletion_gets_401_not_a_server_error(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, gate: _Gate
) -> None:
    deleting = asyncio.create_task(delete(api, alice_h))
    await asyncio.wait_for(gate.reached.wait(), 10)
    pushing = asyncio.create_task(push(api, alice_h, [entry_op(entry())]))
    await asyncio.sleep(0.5)  # the push is now queued on the counter lock
    gate.release.set()
    assert (await deleting).status_code == 204
    resp = await pushing
    assert resp.status_code == 401, resp.text
    assert resp.json()["code"] == "token_invalid"
    assert await count_rows(api_app, "diary_entries") == 0


async def test_double_tapped_delete_is_204_twice(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, gate: _Gate, ledger_dir: Path
) -> None:
    first = asyncio.create_task(delete(api, alice_h))
    await asyncio.wait_for(gate.reached.wait(), 10)
    second = asyncio.create_task(delete(api, alice_h))
    await asyncio.sleep(0.5)
    gate.release.set()
    assert (await first).status_code == 204
    assert (await second).status_code == 204
    assert await count_rows(api_app, "users") == 0
    assert len(read_ledger(ledger_path(ledger_dir))) == 1


def _deleter(app: FastAPI, ledger_dir: Path) -> AccountDeleter:
    return AccountDeleter(
        app.state.sessionmaker,
        lock_timeout_ms=2000,
        retry_after_s=1,
        ledger=DeletionLedger(ledger_dir),
        now=utc_now,
    )


async def test_failed_commit_cancels_the_ledger_line_when_the_user_survived(
    api_app: FastAPI, ledger_dir: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    user = await make_user(api_app, "survivor@example.com")

    async def broken_commit(self: AsyncSession) -> None:
        raise OSError("connection lost before the server saw COMMIT")

    monkeypatch.setattr(AsyncSession, "commit", broken_commit)
    with pytest.raises(OSError, match="connection lost"):
        await _deleter(api_app, ledger_dir).delete(user.id)
    monkeypatch.undo()
    assert [e.event for e in read_ledger(ledger_path(ledger_dir))] == ["requested", "cancelled"]
    assert await count_rows(api_app, "users") == 1


async def test_failed_commit_keeps_the_ledger_line_when_the_commit_actually_landed(
    api_app: FastAPI, ledger_dir: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    user = await make_user(api_app, "gone@example.com")
    real_commit = AsyncSession.commit

    async def commit_then_lose_the_answer(self: AsyncSession) -> None:
        await real_commit(self)
        raise OSError("connection lost after COMMIT")

    monkeypatch.setattr(AsyncSession, "commit", commit_then_lose_the_answer)
    with pytest.raises(OSError, match="after COMMIT"):
        await _deleter(api_app, ledger_dir).delete(user.id)
    monkeypatch.undo()
    assert [e.event for e in read_ledger(ledger_path(ledger_dir))] == ["requested"]
    assert await count_rows(api_app, "users") == 0


async def test_registration_codes_of_the_email_are_erased_too(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text(
                "INSERT INTO email_codes (id, purpose, email, code_hash, expires_at, created_at) "
                "VALUES (:i, 'register', 'alice@example.com', :h, now() + interval '1 hour', now())"
            ),
            {"i": uuid.uuid4(), "h": "b" * 64},
        )
    assert (await delete(api, alice_h)).status_code == 204
    assert await count_rows(api_app, "email_codes") == 0


async def test_email_tokens_of_the_account_and_its_email_are_erased(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    alice = await user_id_of(api_app, "alice@example.com")
    async with api_app.state.engine.begin() as conn:
        await conn.execute(
            text(
                "INSERT INTO email_tokens "
                "(id, kind, token_hash, email, user_id, created_at, expires_at) "
                "VALUES (:i, 'password_reset', :h, 'alice@example.com', :u, now(), "
                "now() + interval '1 hour')"
            ),
            {"i": uuid.uuid4(), "h": "c" * 64, "u": alice},
        )
    assert (await delete(api, alice_h)).status_code == 204
    assert await count_rows(api_app, "email_tokens") == 0


async def test_delete_rate_limit_is_also_per_ip(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    alice_h: Headers,
    bob_h: Headers,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(api_app.state.settings, "ACCOUNT_DELETE_RATE_LIMIT", 2)
    assert (await delete(api, alice_h, "wrong password!!")).status_code == 403
    assert (await delete(api, bob_h, "wrong password!!")).status_code == 403
    # Bob is at 1 of 2 for himself but the shared IP already used its 2.
    assert (await delete(api, bob_h, "wrong password!!")).status_code == 429


async def test_file_cleanup_failure_after_commit_still_answers_204(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    alice_h: Headers,
    photo_participant: None,
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(api_app.state.settings, "FILE_STORAGE_DIR", tmp_path)

    async def failing(*_: object, **__: object) -> int:
        raise OSError("disk gone")

    monkeypatch.setattr("app.api.v1.me_account.delete_files_now", failing)
    assert (await delete(api, alice_h)).status_code == 204
    assert await count_rows(api_app, "users") == 0
    assert await count_rows(api_app, "pending_file_deletions") == 2
