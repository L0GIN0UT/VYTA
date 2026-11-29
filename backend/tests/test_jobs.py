import asyncio
import json
import uuid
from datetime import UTC, datetime, timedelta
from pathlib import Path

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy import text
from sqlalchemy.ext.asyncio import create_async_engine
from sqlalchemy.pool import NullPool

from app.core.config import Settings
from app.jobs import definitions
from app.jobs.definitions import JOBS, Job, JobContext
from app.jobs.runner import JobRunner
from app.services import file_deletions
from app.services.account.ledger import DeletionLedger, ledger_path, read_ledger
from app.services.backup_status import sync_backup_status
from app.services.file_deletions import backoff_after, enqueue_file_deletion
from tests.helpers import count_rows, fetch_all, fetch_scalar, make_user

NOW = datetime(2026, 6, 1, 12, 0, tzinfo=UTC)
JOB = {job.name: job for job in JOBS}


class Clock:
    def __init__(self) -> None:
        self.now = NOW

    def __call__(self) -> datetime:
        return self.now


def make_runner(
    app: FastAPI, clock: Clock, jobs: tuple[Job, ...] = JOBS, store: object | None = None
) -> JobRunner:
    settings: Settings = app.state.settings
    return JobRunner(
        app.state.engine,
        app.state.sessionmaker,
        settings,
        jobs,
        clock=clock,
        file_store=store,  # type: ignore[arg-type]
    )


async def sql(app: FastAPI, statement: str, **params: object) -> None:
    async with app.state.engine.begin() as conn:
        await conn.execute(text(statement), params)


async def add_op(app: FastAPI, user_id: uuid.UUID, received_at: datetime) -> None:
    await sql(
        app,
        "INSERT INTO sync_ops"
        " (user_id, op_id, entity, entity_id, request_hash, result, received_at)"
        " VALUES (:u, :o, 'food', 'x', decode(repeat('00', 32), 'hex'), '{}', :r)",
        u=user_id,
        o=uuid.uuid4(),
        r=received_at,
    )


async def test_purge_sync_ops_deletes_only_rows_past_the_cutoff_in_batches(
    api_app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(definitions, "BATCH_SIZE", 2)
    user = await make_user(api_app, "a@example.com")
    cutoff = NOW - timedelta(days=api_app.state.settings.SYNC_OPS_RETENTION_DAYS)
    for offset in (-5, -4, -3, -2, -1):
        await add_op(api_app, user.id, cutoff + timedelta(seconds=offset))
    await add_op(api_app, user.id, cutoff)  # boundary: kept
    await add_op(api_app, user.id, cutoff + timedelta(seconds=1))
    outcome = (await make_runner(api_app, Clock(), (JOB["purge_sync_ops"],)).run_due())[0]
    assert outcome.ok and outcome.rows == 5
    assert await count_rows(api_app, "sync_ops") == 2


async def test_barcode_cleanup_keeps_found_rows_and_fresh_negatives(api_app: FastAPI) -> None:
    old = NOW - timedelta(days=31)
    fresh = NOW - timedelta(days=29)
    rows = [
        ("2000000000011", "not_found", old),
        ("2000000000028", "needs_review", old),
        ("2000000000035", "found", old),
        ("2000000000042", "not_found", fresh),
    ]
    for gtin, outcome, fetched in rows:
        await sql(
            api_app,
            "INSERT INTO barcode_lookups (gtin14, outcome, fetched_at, next_attempt_at, attempts)"
            " VALUES (:g, CAST(:o AS lookup_outcome), :f, :f, 0)",
            g=gtin.rjust(14, "0"),
            o=outcome,
            f=fetched,
        )
    await make_runner(api_app, Clock(), (JOB["barcode_lookups_cleanup"],)).run_due()
    left = {r.gtin14[-13:] for r in await fetch_all(api_app, "SELECT gtin14 FROM barcode_lookups")}
    assert left == {"2000000000035", "2000000000042"}


async def add_token(
    app: FastAPI, user_id: uuid.UUID, expires: datetime, revoked: bool = False
) -> None:
    await sql(
        app,
        "INSERT INTO refresh_tokens (id, user_id, token_hash, family_id, created_at, expires_at,"
        " revoked_at) VALUES (:i, :u, :h, :f, :c, :e, :r)",
        i=uuid.uuid4(),
        u=user_id,
        h=uuid.uuid4().hex * 2,
        f=uuid.uuid4(),
        c=expires - timedelta(days=30),
        e=expires,
        r=expires - timedelta(days=1) if revoked else None,
    )


async def test_refresh_token_cleanup_removes_only_expired_beyond_grace(api_app: FastAPI) -> None:
    user = await make_user(api_app, "t@example.com")
    grace = timedelta(days=api_app.state.settings.REFRESH_TOKEN_PURGE_GRACE_DAYS)
    await add_token(api_app, user.id, NOW - grace - timedelta(seconds=1))  # deleted
    await add_token(api_app, user.id, NOW - grace + timedelta(seconds=1))  # within grace
    await add_token(api_app, user.id, NOW + timedelta(days=5), revoked=True)  # reuse detection
    await add_token(api_app, user.id, NOW + timedelta(days=5))
    await make_runner(api_app, Clock(), (JOB["refresh_tokens_cleanup"],)).run_due()
    assert await count_rows(api_app, "refresh_tokens") == 3


async def test_email_codes_cleanup(api_app: FastAPI) -> None:
    for expires in (NOW - timedelta(days=8), NOW - timedelta(days=6)):
        await sql(
            api_app,
            "INSERT INTO email_codes (id, purpose, email, code_hash, created_at, expires_at)"
            " VALUES (:i, 'register', :e, :h, :c, :x)",
            i=uuid.uuid4(),
            e=f"{uuid.uuid4().hex[:8]}@example.com",
            h="a" * 64,
            c=expires,
            x=expires + timedelta(minutes=15),
        )
    await make_runner(api_app, Clock(), (JOB["email_codes_cleanup"],)).run_due()
    assert await count_rows(api_app, "email_codes") == 1


async def test_email_tokens_cleanup_removes_tokens_expired_over_a_day_ago(
    api_app: FastAPI,
) -> None:
    user = await make_user(api_app, "tok@example.com")
    for expires in (NOW - timedelta(days=2), NOW - timedelta(hours=12), NOW + timedelta(hours=1)):
        await sql(
            api_app,
            "INSERT INTO email_tokens"
            " (id, kind, token_hash, email, user_id, created_at, expires_at)"
            " VALUES (:i, 'password_reset', :h, 'tok@example.com', :u, :c, :x)",
            i=uuid.uuid4(),
            h=uuid.uuid4().hex * 2,
            u=user.id,
            c=expires - timedelta(minutes=10),
            x=expires,
        )
    await make_runner(api_app, Clock(), (JOB["email_tokens_cleanup"],)).run_due()
    assert await count_rows(api_app, "email_tokens") == 2


async def test_bookkeeping_schedule_and_error_recording(api_app: FastAPI) -> None:
    clock = Clock()
    calls: list[int] = []
    fail = {"on": True}

    async def flaky(ctx: JobContext) -> int:
        calls.append(1)
        if fail["on"]:
            raise RuntimeError("secret user@example.com detail")
        return 7

    job = Job("flaky", timedelta(days=1), flaky)
    runner = make_runner(api_app, clock, (job,))
    first = (await runner.run_due())[0]
    assert not first.ok
    row = (await fetch_all(api_app, "SELECT * FROM job_runs WHERE name = 'flaky'"))[0]
    assert row.last_status == "error" and row.last_error == "RuntimeError"
    assert "secret" not in row.last_error
    assert row.last_success_at is None

    assert await runner.run_due() == []  # not due yet (error retry is 15 minutes)
    clock.now += timedelta(minutes=16)
    fail["on"] = False
    assert (await runner.run_due())[0].rows == 7
    row = (await fetch_all(api_app, "SELECT * FROM job_runs WHERE name = 'flaky'"))[0]
    assert row.last_status == "ok" and row.last_rows == 7 and row.last_error is None
    assert row.last_success_at == clock.now

    clock.now += timedelta(hours=23)
    assert await runner.run_due() == []
    clock.now += timedelta(hours=2)
    assert len(await runner.run_due()) == 1
    assert len(calls) == 3


async def test_only_one_runner_executes_a_job_at_a_time(api_app: FastAPI) -> None:
    started = asyncio.Event()
    release = asyncio.Event()
    runs: list[int] = []

    async def slow(ctx: JobContext) -> int:
        runs.append(1)
        started.set()
        await release.wait()
        return 1

    job = Job("slow", timedelta(days=1), slow)
    first = asyncio.create_task(make_runner(api_app, Clock(), (job,)).run_due())
    await asyncio.wait_for(started.wait(), 10)
    second = await make_runner(api_app, Clock(), (job,)).run_due()
    release.set()
    assert second == []
    assert len(await first) == 1
    assert len(runs) == 1
    # The lock is released afterwards: a forced run works again.
    assert await make_runner(api_app, Clock(), (job,)).run_job(job, force=True) is not None


async def test_stop_request_is_honoured_between_batches(
    api_app: FastAPI, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(definitions, "BATCH_SIZE", 2)
    user = await make_user(api_app, "s@example.com")
    for i in range(5):
        await add_op(api_app, user.id, NOW - timedelta(days=200 + i))
    answers = iter([False, True])  # the stop request arrives after the first batch
    ctx = JobContext(
        api_app.state.sessionmaker,
        api_app.state.settings,
        NOW,
        lambda: next(answers, True),
        None,
    )
    assert await definitions.purge_sync_ops(ctx) == 2
    assert await count_rows(api_app, "sync_ops") == 3


class FakeStore:
    def __init__(self) -> None:
        self.deleted: list[str] = []
        self.fail: set[str] = set()

    async def delete(self, storage_key: str) -> None:
        if storage_key in self.fail:
            raise PermissionError(storage_key)
        self.deleted.append(storage_key)


async def test_file_drain_deletes_retries_with_backoff(api_app: FastAPI) -> None:
    clock = Clock()
    store = FakeStore()
    store.fail.add("photos/bad.jpg")
    async with api_app.state.sessionmaker() as session:
        for key in ("photos/a.jpg", "photos/bad.jpg"):
            await enqueue_file_deletion(session, key, "account_deleted")
        await session.commit()
    await sql(api_app, "UPDATE pending_file_deletions SET next_attempt_at = :n", n=NOW)
    runner = make_runner(api_app, clock, (JOB["file_deletions_drain"],), store)
    assert (await runner.run_due())[0].rows == 1
    assert store.deleted == ["photos/a.jpg"]
    row = (await fetch_all(api_app, "SELECT * FROM pending_file_deletions"))[0]
    assert row.attempts == 1 and row.last_error == "PermissionError"
    assert row.next_attempt_at == NOW + backoff_after(1)
    assert "photos" not in row.last_error

    store.fail.clear()
    clock.now += timedelta(minutes=11)  # drain interval passed, backoff (1 min) too
    assert (await runner.run_due())[0].rows == 1
    assert await count_rows(api_app, "pending_file_deletions") == 0


def test_backoff_doubles_and_caps() -> None:
    assert backoff_after(1) == timedelta(minutes=1)
    assert backoff_after(3) == timedelta(minutes=4)
    assert backoff_after(50) == timedelta(hours=6)


async def test_ledger_prune_never_drops_lines_newer_than_the_oldest_backup(
    api_app: FastAPI, tmp_path: Path
) -> None:
    settings = api_app.state.settings
    settings.ACCOUNT_DELETION_LEDGER_DIR = tmp_path
    status = tmp_path / "status.json"
    settings.BACKUP_STATUS_FILE = status
    ledger = DeletionLedger(tmp_path)
    keep_days = settings.BACKUP_RETENTION_DAYS + definitions.LEDGER_SLACK_DAYS
    past_retention = NOW - timedelta(days=keep_days, seconds=1)
    oldest_backup = NOW - timedelta(days=keep_days + 10)
    old, protected, recent = uuid.uuid4(), uuid.uuid4(), uuid.uuid4()
    await ledger.append("requested", old, oldest_backup - timedelta(days=1))
    await ledger.append("requested", protected, past_retention)  # newer than the oldest backup
    await ledger.append("requested", recent, NOW)
    runner = make_runner(api_app, Clock(), (JOB["deletion_ledger_prune"],))

    # Unknown oldest backup (no status file): fail closed, nothing is pruned.
    assert (await runner.run_due())[0].rows == 0
    status.write_text(json.dumps({"oldest_set_at": oldest_backup.strftime("%Y-%m-%dT%H:%M:%SZ")}))
    await sql(api_app, "DELETE FROM job_runs")
    out = (await runner.run_due())[0]
    assert out.rows == 1
    assert [e.user_id for e in read_ledger(ledger_path(tmp_path))] == [protected, recent]
    await ledger.append("requested", old, NOW)  # appending still works after a prune
    assert len(read_ledger(ledger_path(tmp_path))) == 3


async def test_all_jobs_have_unique_names_and_run_on_an_empty_database(api_app: FastAPI) -> None:
    assert len({job.name for job in JOBS}) == len(JOBS)
    outcomes = await make_runner(api_app, Clock()).run_due()
    assert [o.name for o in outcomes] == [job.name for job in JOBS]
    assert all(o.ok for o in outcomes)
    assert await fetch_scalar(api_app, "SELECT count(*) FROM job_runs") == len(JOBS)


async def test_maintenance_endpoint_is_admin_only(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: dict[str, str], alice_h: dict[str, str]
) -> None:
    await make_runner(api_app, Clock(), (JOB["email_codes_cleanup"],)).run_due()
    assert (await api.get("/v1/admin/maintenance")).status_code == 401
    assert (await api.get("/v1/admin/maintenance", headers=alice_h)).status_code == 403
    body = (await api.get("/v1/admin/maintenance", headers=admin_h)).json()
    assert [j["name"] for j in body["jobs"]] == ["email_codes_cleanup"]
    assert body["jobs"][0]["status"] == "ok"
    assert body["pending_file_deletions"] == 0
    assert body["pre_restore_databases"] == []


async def test_maintenance_lists_databases_left_by_a_restore(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: dict[str, str]
) -> None:
    name = await fetch_scalar(
        api_app, "SELECT current_database() || '_pre_restore_20260101T000000Z'"
    )
    engine = create_async_engine(
        api_app.state.settings.DATABASE_URL, poolclass=NullPool, isolation_level="AUTOCOMMIT"
    )
    try:
        async with engine.connect() as conn:
            await conn.execute(text(f'CREATE DATABASE "{name}"'))
        body = (await api.get("/v1/admin/maintenance", headers=admin_h)).json()
        assert body["pre_restore_databases"] == [name]
    finally:
        async with engine.connect() as conn:
            await conn.execute(text(f'DROP DATABASE IF EXISTS "{name}"'))
        await engine.dispose()


async def test_backup_status_file_is_mirrored_into_job_runs(
    api_app: FastAPI, tmp_path: Path
) -> None:
    status = tmp_path / "status.json"
    status.write_text(
        json.dumps(
            {
                "backup": {
                    "status": "ok",
                    "started_at": "2026-06-01T02:00:00Z",
                    "finished_at": "2026-06-01T02:01:00Z",
                    "last_success_at": "2026-06-01T02:01:00Z",
                },
                "restore_verify": {"status": "error", "error": "checksum"},
            }
        )
    )
    api_app.state.settings.BACKUP_STATUS_FILE = status
    outcome = (await make_runner(api_app, Clock(), (JOB["backup_status_sync"],)).run_due())[0]
    assert outcome.rows == 2
    rows = {r.name: r for r in await fetch_all(api_app, "SELECT * FROM job_runs")}
    assert rows["backup"].last_status == "ok" and rows["backup"].last_success_at is not None
    assert rows["restore_verify"].last_error == "checksum"
    status.write_text("{torn")
    assert await sync_backup_status(api_app.state.sessionmaker, status) == 0
    assert await sync_backup_status(api_app.state.sessionmaker, tmp_path / "missing") == 0


async def test_files_that_keep_failing_become_dead_and_are_listed_separately(
    api: httpx.AsyncClient, api_app: FastAPI, admin_h: dict[str, str]
) -> None:
    clock = Clock()
    store = FakeStore()
    store.fail.add("photos/stuck.jpg")
    async with api_app.state.sessionmaker() as session:
        await enqueue_file_deletion(session, "photos/stuck.jpg", "account_deleted")
        await session.commit()
    await sql(api_app, "UPDATE pending_file_deletions SET next_attempt_at = :n", n=NOW)
    runner = make_runner(api_app, clock, (JOB["file_deletions_drain"],), store)
    for _ in range(file_deletions.MAX_ATTEMPTS + 3):
        clock.now += timedelta(days=1)
        await runner.run_due()
    row = (await fetch_all(api_app, "SELECT attempts FROM pending_file_deletions"))[0]
    assert row.attempts == file_deletions.MAX_ATTEMPTS  # no retries beyond the limit
    body = (await api.get("/v1/admin/maintenance", headers=admin_h)).json()
    assert body["dead_file_deletions"] == 1 and body["pending_file_deletions"] == 0


async def test_drain_stops_between_batches(api_app: FastAPI) -> None:
    store = FakeStore()
    async with api_app.state.sessionmaker() as session:
        for i in range(5):
            await enqueue_file_deletion(session, f"photos/{i}.jpg", "account_deleted")
        await session.commit()
    await sql(api_app, "UPDATE pending_file_deletions SET next_attempt_at = :n", n=NOW)
    answers = iter([False, True])
    removed = await file_deletions.drain_file_deletions(
        api_app.state.sessionmaker, store, NOW, batch_size=2, stopping=lambda: next(answers, True)
    )
    assert removed == 2


async def test_local_file_store_rejects_empty_and_escaping_keys(tmp_path: Path) -> None:
    store = file_deletions.LocalFileStore(tmp_path)
    (tmp_path / "a.jpg").write_bytes(b"x")
    for bad in ("", ".", "../outside.jpg"):
        with pytest.raises(OSError):
            await store.delete(bad)
    await store.delete("a.jpg")
    assert not (tmp_path / "a.jpg").exists()
    await store.delete("a.jpg")  # already gone: success


async def test_reapply_warns_when_it_removes_the_last_active_admin(
    api_app: FastAPI, tmp_path: Path, capsys: pytest.CaptureFixture[str]
) -> None:
    from app.core.clock import utc_now
    from app.models import UserRole
    from app.services.account.reapply import reapply_deletions

    boss = await make_user(api_app, "boss@example.com", role=UserRole.ADMIN)
    await DeletionLedger(tmp_path).append("requested", boss.id, NOW)
    result = await reapply_deletions(api_app.state.sessionmaker, ledger_path(tmp_path), utc_now)
    assert result.deleted == 1
    assert "reapply_removes_last_admin" in capsys.readouterr().out


def test_job_settings_need_no_auth_secrets(monkeypatch: pytest.MonkeyPatch) -> None:
    from app.core.config import JobSettings

    monkeypatch.delenv("JWT_SECRET", raising=False)
    settings = JobSettings(_env_file=None)  # type: ignore[call-arg]
    assert settings.BACKUP_RETENTION_DAYS == 14
