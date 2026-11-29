import asyncio
import uuid
from datetime import UTC, datetime
from pathlib import Path

import httpx
from fastapi import FastAPI

from app.cli import main
from app.services.account.ledger import DeletionLedger, ledger_path
from tests.catalog_support import user_id_of
from tests.helpers import PASSWORD, count_rows, fetch_scalar, make_user
from tests.sync_support import pull

Headers = dict[str, str]


async def test_bump_sync_epoch_resets_cursors(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    cursor = (await pull(api, alice_h)).json()["next_cursor"]
    assert await asyncio.to_thread(main, ["bump-sync-epoch"]) == 0
    assert await fetch_scalar(api_app, "SELECT sync_epoch FROM server_state") > 1
    resp = await pull(api, alice_h, cursor)
    assert resp.status_code == 409 and resp.json()["reason"] == "epoch_changed"


async def test_revoke_all_sessions_logs_everyone_out(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers, bob_h: Headers
) -> None:
    assert await asyncio.to_thread(main, ["revoke-all-sessions"]) == 0
    assert (await api.get("/v1/me", headers=alice_h)).status_code == 401
    assert (await api.get("/v1/me", headers=bob_h)).status_code == 401
    assert (
        await fetch_scalar(api_app, "SELECT count(*) FROM refresh_tokens WHERE revoked_at IS NULL")
        == 0
    )
    login = await api.post(
        "/v1/auth/login", json={"email": "alice@example.com", "password": PASSWORD}
    )
    assert login.status_code == 200


async def test_reapply_deletions_is_idempotent_and_skips_cancelled(
    api_app: FastAPI, tmp_path: Path
) -> None:
    await make_user(api_app, "gone@example.com")
    await make_user(api_app, "kept@example.com")
    await make_user(api_app, "bystander@example.com")
    gone = await user_id_of(api_app, "gone@example.com")
    kept = await user_id_of(api_app, "kept@example.com")
    ledger = DeletionLedger(tmp_path)
    now = datetime.now(UTC)
    await ledger.append("requested", gone, now)
    await ledger.append("requested", kept, now)
    await ledger.append("cancelled", kept, now)
    await ledger.append("requested", uuid.uuid4(), now)  # already absent
    args = ["reapply-deletions", "--ledger", str(ledger_path(tmp_path))]
    assert await asyncio.to_thread(main, args) == 0
    assert await count_rows(api_app, "users") == 2
    assert await asyncio.to_thread(main, args) == 0
    assert await count_rows(api_app, "users") == 2


async def test_reapply_without_ledger_file_is_a_no_op(api_app: FastAPI, tmp_path: Path) -> None:
    await make_user(api_app, "a@example.com")
    assert (
        await asyncio.to_thread(main, ["reapply-deletions", "--ledger", str(tmp_path / "x")]) == 0
    )
    assert await count_rows(api_app, "users") == 1
