"""Per-user sequence lock: concurrent pushes never produce gaps or duplicates visible to pull."""

import asyncio
import base64
import itertools
import json
from typing import Any

import httpx
from fastapi import FastAPI
from sqlalchemy import text

from tests.helpers import fetch_all
from tests.sync_support import (
    JSON,
    T0,
    entry,
    entry_op,
    new_id,
    pull,
    push,
    push_ok,
)

Headers = dict[str, str]
PUSHERS = 4
BATCHES = 6
SHARED_ROWS = 5


def cursor_seq(cursor: str) -> int:
    padded = cursor + "=" * (-len(cursor) % 4)
    return int(json.loads(base64.urlsafe_b64decode(padded))["seq"])


async def _push_retrying(api: httpx.AsyncClient, headers: Headers, ops: list[JSON]) -> list[JSON]:
    """The server allows one in-flight push per user (429 sync_busy); clients retry."""
    for _ in range(500):
        resp = await push(api, headers, ops)
        if resp.status_code == 429:
            assert resp.json()["code"] == "sync_busy"
            await asyncio.sleep(0.01)
            continue
        assert resp.status_code == 200, resp.text
        results: list[JSON] = resp.json()["results"]
        return results
    raise AssertionError("push kept getting 429")


async def _pusher(
    api: httpx.AsyncClient, headers: Headers, worker: int, shared: list[JSON]
) -> None:
    for batch in range(BATCHES):
        ops = [entry_op(entry(created_at=T0, updated_at=T0 + batch)) for _ in range(3)]
        # Everyone also edits the same few rows, so version races are exercised.
        ops += [
            entry_op({**row, "grams": float(worker + 1), "updated_at": T0 + batch + 1})
            for row in shared
        ]
        for result in await _push_retrying(api, headers, ops):
            assert result["status"] in {"applied", "stale"}


async def _puller(
    api: httpx.AsyncClient, headers: Headers, stop: asyncio.Event
) -> tuple[dict[str, JSON], list[int]]:
    """Repeated small-page pulls, resuming from the last cursor, until told to stop."""
    latest: dict[str, JSON] = {}
    delivered: list[tuple[str, str, str]] = []
    cursors: list[int] = []
    cursor: str | None = None

    async def drain() -> None:
        nonlocal cursor
        while True:
            resp = await pull(api, headers, cursor, limit=7)
            assert resp.status_code == 200, resp.text
            body = resp.json()
            for change in body["changes"]:
                latest[change["entity_id"]] = change
                delivered.append((change["entity"], change["entity_id"], change["op_id"]))
            cursors.append(cursor_seq(body["next_cursor"]))
            cursor = body["next_cursor"]
            if not body["has_more"]:
                return

    while not stop.is_set():
        await drain()
        await asyncio.sleep(0)
    await drain()
    assert len(delivered) == len(set(delivered)), "a version was delivered twice"
    return latest, cursors


async def test_concurrent_pushers_and_pullers_converge_without_gaps(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    shared = [entry() for _ in range(SHARED_ROWS)]
    await push_ok(api, alice_h, *[entry_op(row) for row in shared])

    stop = asyncio.Event()
    pullers = [asyncio.create_task(_puller(api, alice_h, stop)) for _ in range(2)]
    await asyncio.gather(*[_pusher(api, alice_h, w, shared) for w in range(PUSHERS)])
    stop.set()
    results = await asyncio.gather(*pullers)

    db_rows = await fetch_all(
        api_app, "SELECT id::text, last_op_id::text, server_seq FROM diary_entries"
    )
    seqs = sorted(r[2] for r in db_rows)
    assert len(seqs) == len(set(seqs))  # no duplicate seq
    last_seq = (await fetch_all(api_app, "SELECT last_seq FROM user_sync_state"))[0][0]
    assert last_seq >= max(seqs)

    expected = {r[0]: r[1] for r in db_rows}
    for latest, cursors in results:
        assert {k: v["op_id"] for k, v in latest.items()} == expected  # nothing missed
        assert all(b >= a for a, b in itertools.pairwise(cursors))  # cursor monotone


async def test_pull_during_a_held_push_sees_no_partial_batch_and_no_gap(
    api: httpx.AsyncClient, api_app: FastAPI, alice_h: Headers
) -> None:
    first = entry()
    await push_ok(api, alice_h, entry_op(first))
    [row] = await fetch_all(api_app, "SELECT user_id FROM user_sync_state")
    user_id = row[0]
    held_id = new_id()

    release = asyncio.Event()
    locked = asyncio.Event()

    async def hold_lock() -> None:
        """A writer that has really allocated a seq and inserted a row, but not committed."""
        async with api_app.state.engine.begin() as conn:
            seq = (
                await conn.execute(
                    text(
                        "UPDATE user_sync_state SET last_seq = last_seq + 1 "
                        "WHERE user_id = :u RETURNING last_seq"
                    ),
                    {"u": user_id},
                )
            ).scalar_one()
            await conn.execute(
                text(
                    "INSERT INTO water_entries (user_id, id, date, ml, created_at, updated_at, "
                    "server_seq, last_op_id) VALUES (:u, CAST(:id AS uuid), '2026-03-10', 100, "
                    "1, 1, :s, gen_random_uuid())"
                ),
                {"u": user_id, "id": held_id, "s": seq},
            )
            locked.set()
            await release.wait()

    holder = asyncio.create_task(hold_lock())
    await locked.wait()

    batch = [entry_op(entry()) for _ in range(5)]
    pusher = asyncio.create_task(push(api, alice_h, batch))
    await asyncio.sleep(0.3)
    assert not pusher.done()  # blocked behind the holder's lock, nothing applied yet

    resp = await pull(api, alice_h)  # a read must not block on the writer lock
    assert resp.status_code == 200
    body = resp.json()
    assert [c["entity_id"] for c in body["changes"]] == [first["id"]]  # holder's row is invisible
    cursor = body["next_cursor"]

    release.set()
    await holder
    pushed = await pusher
    assert pushed.status_code == 200

    after = (await pull(api, alice_h, cursor)).json()
    assert [c["entity_id"] for c in after["changes"]] == [held_id] + [o["entity_id"] for o in batch]
    seqs = [r[0] for r in await fetch_all(api_app, "SELECT server_seq FROM water_entries")]
    batch_seqs = [r[0] for r in await fetch_all(api_app, "SELECT server_seq FROM diary_entries")]
    assert seqs == [2]
    assert sorted(batch_seqs) == [1, 3, 4, 5, 6, 7]  # strictly after the holder's seq, no gap


async def test_two_users_push_in_parallel_without_blocking_each_other(
    api: httpx.AsyncClient, alice_h: Headers, bob_h: Headers
) -> None:
    async def work(headers: Headers) -> list[Any]:
        return await push_ok(api, headers, *[entry_op(entry()) for _ in range(10)])

    a, b = await asyncio.gather(work(alice_h), work(bob_h))
    assert len(a) == len(b) == 10
