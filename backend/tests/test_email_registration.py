"""E-mail code registration."""

import asyncio
from typing import Any

import httpx
from fastapi import FastAPI
from sqlalchemy import text

from app.models import User
from tests.conftest import MutableClock
from tests.email_support import WRONG, custom_app, start, wrong_for
from tests.helpers import (
    PASSWORD,
    bearer,
    count_rows,
    fetch_scalar,
    make_invite,
    make_user,
    register,
    registered,
)
from tests.mail_support import FakeMailSender


async def test_register_flow_end_to_end(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    started = await start(api, invite, "  New@Example.com ")
    assert started.status_code == 202
    assert started.json() == {}
    mail = FakeMailSender.mailbox().to("new@example.com")[0]
    assert mail.subject == "Код подтверждения VYTA"
    assert mail.html is not None

    code = FakeMailSender.mailbox().last_code("new@example.com")
    verified = await api.post(
        "/v1/auth/register/verify", json={"email": "new@example.com", "code": code}
    )
    assert verified.status_code == 200
    assert verified.json()["expires_in_s"] == 600
    # the invite is NOT consumed by verification, only by completion
    assert await fetch_scalar(api_app, "SELECT count(*) FROM invites WHERE used_by IS NULL") == 1
    done = await api.post(
        "/v1/auth/register/complete",
        json={"registration_token": verified.json()["registration_token"], "password": PASSWORD},
    )
    assert done.status_code == 201
    assert done.json()["user"]["email"] == "new@example.com"
    assert (await api.get("/v1/me", headers=bearer(done.json()))).status_code == 200
    assert await fetch_scalar(api_app, "SELECT count(*) FROM invites WHERE used_by IS NULL") == 0


async def test_register_start_is_identical_for_existing_new_and_cooldown(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    await registered(api, api_app, clock, admin, "taken@example.com")
    invite = await make_invite(api_app, clock, admin)
    mailbox = FakeMailSender.mailbox()
    mailbox.sent.clear()

    fresh = await start(api, invite, "fresh@example.com")
    again = await start(api, invite, "fresh@example.com")  # inside the 60 s cooldown
    taken = await start(api, invite, "TAKEN@example.com")
    responses = [fresh, again, taken]
    assert {r.status_code for r in responses} == {202}
    assert {r.text for r in responses} == {"{}"}
    assert {r.headers["content-type"] for r in responses} == {"application/json"}
    # only the first request produced a code; the taken address got the "exists" mail instead
    assert len(mailbox.to("fresh@example.com")) == 1
    exists = mailbox.to("taken@example.com")
    assert [m.purpose for m in exists] == ["account_exists"]
    assert "Ваш код" not in exists[0].body
    assert await count_rows(api_app, "users") == 2  # admin + taken


async def test_register_start_invalid_invite_is_400(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    resp = await start(api, "ABCD-EFGH-JKMN", "x@example.com")
    assert resp.status_code == 400
    assert resp.json()["code"] == "invite_invalid"
    assert FakeMailSender.mailbox().sent == []


async def test_register_verify_wrong_code_is_uniform_and_attempt_is_persisted(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "a@example.com")
    code = FakeMailSender.mailbox().last_code("a@example.com")
    bad = wrong_for(code)

    wrong = await api.post("/v1/auth/register/verify", json={"email": "a@example.com", "code": bad})
    unknown = await api.post(
        "/v1/auth/register/verify", json={"email": "nobody@example.com", "code": bad}
    )
    assert wrong.status_code == unknown.status_code == 400
    assert wrong.json() == unknown.json()
    assert wrong.json()["code"] == "code_invalid"
    # the failed guess was committed even though the request failed
    assert await fetch_scalar(api_app, "SELECT attempts FROM email_codes") == 1


async def test_code_dies_after_max_attempts_even_for_the_right_code(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "b@example.com")
    code = FakeMailSender.mailbox().last_code("b@example.com")
    bad = wrong_for(code)
    for _ in range(5):
        r = await api.post("/v1/auth/register/verify", json={"email": "b@example.com", "code": bad})
        assert r.status_code == 400
    right = await api.post(
        "/v1/auth/register/verify", json={"email": "b@example.com", "code": code}
    )
    assert right.status_code == 400
    assert await fetch_scalar(api_app, "SELECT revoked_at IS NOT NULL FROM email_codes") is True


async def test_per_address_daily_failure_lock(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    """20 wrong guesses over several codes lock verification, same uniform error."""
    for _ in range(4):
        invite = await make_invite(api_app, clock, admin)
        await start(api, invite, "lock@example.com")
        code = FakeMailSender.mailbox().last_code("lock@example.com")
        for _ in range(5):
            await api.post(
                "/v1/auth/register/verify",
                json={"email": "lock@example.com", "code": wrong_for(code)},
            )
        clock.advance(seconds=61)
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "lock@example.com")
    code = FakeMailSender.mailbox().last_code("lock@example.com")
    locked = await api.post(
        "/v1/auth/register/verify", json={"email": "lock@example.com", "code": code}
    )
    assert locked.status_code == 400
    clock.advance(hours=1, minutes=1)
    # a fresh code after the lock window works
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "lock@example.com")
    code = FakeMailSender.mailbox().last_code("lock@example.com")
    ok = await api.post(
        "/v1/auth/register/verify", json={"email": "lock@example.com", "code": code}
    )
    assert ok.status_code == 200


async def test_daily_cap_on_codes_per_address(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    for i in range(12):
        assert (await start(api, invite, "cap@example.com")).status_code == 202
        clock.advance(minutes=2)
        if i % 4 == 3:
            clock.advance(minutes=60)  # keep the in-memory per-address bucket from interfering
    assert len(FakeMailSender.mailbox().to("cap@example.com")) == 10


async def test_resend_after_cooldown_revokes_previous_code(
    api: httpx.AsyncClient,
    api_app: FastAPI,
    clock: MutableClock,
    admin: User,
    fixed_codes: list[str],
) -> None:
    fixed_codes.extend(["111111", "222222"])
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "r@example.com")
    first = FakeMailSender.mailbox().last_code("r@example.com")
    clock.advance(seconds=61)
    await start(api, invite, "r@example.com")
    second = FakeMailSender.mailbox().last_code("r@example.com")
    assert first != second
    old = await api.post("/v1/auth/register/verify", json={"email": "r@example.com", "code": first})
    assert old.status_code == 400
    ok = await api.post("/v1/auth/register/verify", json={"email": "r@example.com", "code": second})
    assert ok.status_code == 200


async def test_concurrent_start_never_500_and_one_active_code(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    transport = httpx.ASGITransport(app=api_app)

    async def one() -> int:
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
            return (await start(c, invite, "race@example.com")).status_code

    statuses = await asyncio.gather(*(one() for _ in range(6)))
    assert set(statuses) == {202}
    active = await fetch_scalar(
        api_app, "SELECT count(*) FROM email_codes WHERE consumed_at IS NULL AND revoked_at IS NULL"
    )
    assert active == 1
    assert len(FakeMailSender.mailbox().to("race@example.com")) == 1


async def test_registration_token_is_single_use(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "s@example.com")
    code = FakeMailSender.mailbox().last_code("s@example.com")
    token = (
        await api.post("/v1/auth/register/verify", json={"email": "s@example.com", "code": code})
    ).json()["registration_token"]
    body: dict[str, Any] = {"registration_token": token, "password": PASSWORD}
    r1, r2 = await asyncio.gather(
        api.post("/v1/auth/register/complete", json=body),
        api.post("/v1/auth/register/complete", json=body),
    )
    assert sorted([r1.status_code, r2.status_code]) == [201, 400]
    loser = r1 if r1.status_code == 400 else r2
    assert loser.json()["code"] == "registration_token_invalid"
    again = await api.post("/v1/auth/register/complete", json=body)
    assert again.json()["code"] == "registration_token_invalid"


async def test_registration_token_expires(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "e@example.com")
    code = FakeMailSender.mailbox().last_code("e@example.com")
    token = (
        await api.post("/v1/auth/register/verify", json={"email": "e@example.com", "code": code})
    ).json()["registration_token"]
    clock.advance(minutes=11)
    resp = await api.post(
        "/v1/auth/register/complete", json={"registration_token": token, "password": PASSWORD}
    )
    assert resp.json()["code"] == "registration_token_invalid"


async def test_weak_password_does_not_burn_the_token(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "w@example.com")
    code = FakeMailSender.mailbox().last_code("w@example.com")
    token = (
        await api.post("/v1/auth/register/verify", json={"email": "w@example.com", "code": code})
    ).json()["registration_token"]
    weak = await api.post(
        "/v1/auth/register/complete", json={"registration_token": token, "password": "short"}
    )
    assert weak.status_code == 422
    assert weak.json()["code"] == "weak_password"
    ok = await api.post(
        "/v1/auth/register/complete", json={"registration_token": token, "password": PASSWORD}
    )
    assert ok.status_code == 201


async def test_invite_is_bound_and_revalidated(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "i@example.com")
    code = FakeMailSender.mailbox().last_code("i@example.com")
    # the invite is revoked after the code was mailed: verification must refuse
    async with api_app.state.engine.begin() as conn:
        await conn.execute(text("UPDATE invites SET revoked_at = now()"))
    resp = await api.post("/v1/auth/register/verify", json={"email": "i@example.com", "code": code})
    assert resp.status_code == 400
    assert resp.json()["code"] == "code_invalid"


async def test_invite_used_by_someone_else_between_verify_and_complete(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    tokens = []
    for email in ("p@example.com", "q@example.com"):
        await start(api, invite, email)
        code = FakeMailSender.mailbox().last_code(email)
        tokens.append(
            (
                await api.post("/v1/auth/register/verify", json={"email": email, "code": code})
            ).json()["registration_token"]
        )
    first = await api.post(
        "/v1/auth/register/complete", json={"registration_token": tokens[0], "password": PASSWORD}
    )
    second = await api.post(
        "/v1/auth/register/complete", json={"registration_token": tokens[1], "password": PASSWORD}
    )
    assert first.status_code == 201
    assert second.status_code == 400
    assert await count_rows(api_app, "users") == 2


async def test_register_helper_reports_invalid_invite(api: httpx.AsyncClient) -> None:
    assert (await register(api, "nope", "z@example.com")).status_code == 400


async def test_old_one_step_register_is_gone(api: httpx.AsyncClient) -> None:
    resp = await api.post(
        "/v1/auth/register",
        json={"invite_code": "x", "email": "a@example.com", "password": PASSWORD},
    )
    assert resp.status_code in (404, 405)


async def test_verify_and_complete_responses_are_not_cacheable(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "nc@example.com")
    code = FakeMailSender.mailbox().last_code("nc@example.com")
    verified = await api.post(
        "/v1/auth/register/verify", json={"email": "nc@example.com", "code": code}
    )
    assert verified.headers["cache-control"] == "no-store"
    done = await api.post(
        "/v1/auth/register/complete",
        json={"registration_token": verified.json()["registration_token"], "password": PASSWORD},
    )
    assert done.headers["cache-control"] == "no-store"


async def test_code_expires_after_ttl(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "ex@example.com")
    code = FakeMailSender.mailbox().last_code("ex@example.com")
    clock.advance(minutes=16)
    resp = await api.post(
        "/v1/auth/register/verify", json={"email": "ex@example.com", "code": code}
    )
    assert resp.status_code == 400
    assert resp.json()["code"] == "code_invalid"


async def test_successful_verify_does_not_count_towards_the_failure_lock(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "ok@example.com")
    code = FakeMailSender.mailbox().last_code("ok@example.com")
    ok = await api.post("/v1/auth/register/verify", json={"email": "ok@example.com", "code": code})
    assert ok.status_code == 200
    assert await fetch_scalar(api_app, "SELECT attempts FROM email_codes") == 1
    assert await fetch_scalar(api_app, "SELECT failed_attempts FROM email_codes") == 0
    assert await fetch_scalar(api_app, "SELECT last_failed_at FROM email_codes") is None


async def test_parallel_wrong_guesses_never_exceed_max_attempts(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    transport = httpx.ASGITransport(app=api_app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        await start(c, invite, "par@example.com")
        code = FakeMailSender.mailbox().last_code("par@example.com")
        bad = wrong_for(code)
        results = await asyncio.gather(
            *(
                c.post("/v1/auth/register/verify", json={"email": "par@example.com", "code": bad})
                for _ in range(12)
            )
        )
    assert {r.status_code for r in results} == {400}
    assert await fetch_scalar(api_app, "SELECT attempts FROM email_codes") == 5
    assert await fetch_scalar(api_app, "SELECT failed_attempts FROM email_codes") == 5


async def test_verify_racing_a_resend_never_500s(
    api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    transport = httpx.ASGITransport(app=api_app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as c:
        await start(c, invite, "rr@example.com")
        code = FakeMailSender.mailbox().last_code("rr@example.com")
        clock.advance(seconds=61)
        results = await asyncio.gather(
            c.post("/v1/auth/register/verify", json={"email": "rr@example.com", "code": code}),
            start(c, invite, "rr@example.com"),
            c.post("/v1/auth/register/verify", json={"email": "rr@example.com", "code": code}),
            start(c, invite, "rr@example.com"),
        )
    assert all(r.status_code < 500 for r in results)


async def test_email_registered_between_verify_and_complete(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "bt@example.com")
    code = FakeMailSender.mailbox().last_code("bt@example.com")
    token = (
        await api.post("/v1/auth/register/verify", json={"email": "bt@example.com", "code": code})
    ).json()["registration_token"]
    await make_user(api_app, "bt@example.com")  # somebody else registers the address meanwhile
    resp = await api.post(
        "/v1/auth/register/complete", json={"registration_token": token, "password": PASSWORD}
    )
    assert resp.status_code == 400
    assert resp.json()["code"] == "registration_token_invalid"
    assert await count_rows(api_app, "users") == 2  # admin + the other registrant
    assert await fetch_scalar(api_app, "SELECT count(*) FROM invites WHERE used_by IS NULL") == 1


async def test_account_exists_mails_count_towards_the_daily_cap(
    clean_db: str, clock: MutableClock
) -> None:
    async with custom_app(clean_db, clock, EMAIL_CODE_DAILY_CAP=2) as (app, c):
        from app.models import UserRole

        admin = await make_user(app, "adm@example.com", role=UserRole.ADMIN)
        await make_user(app, "taken@example.com")
        invite = await make_invite(app, clock, admin)
        for _ in range(4):
            assert (await start(c, invite, "taken@example.com")).status_code == 202
            clock.advance(minutes=2)
        mails = FakeMailSender.mailbox().to("taken@example.com")
        assert [m.purpose for m in mails] == ["account_exists", "account_exists"]


async def test_bad_invite_does_not_spend_the_address_bucket(
    clean_db: str, clock: MutableClock
) -> None:
    async with custom_app(clean_db, clock, CODE_START_EMAIL_RATE_LIMIT=1) as (app, c):
        from app.models import UserRole

        admin = await make_user(app, "adm@example.com", role=UserRole.ADMIN)
        invite = await make_invite(app, clock, admin)
        for _ in range(3):
            assert (await start(c, "ABCD-EFGH-JKMN", "bk@example.com")).status_code == 400
        assert (await start(c, invite, "bk@example.com")).status_code == 202
        assert len(FakeMailSender.mailbox().to("bk@example.com")) == 1
        # the address bucket (1 per window) is now spent: still 202, nothing sent
        clock.advance(seconds=61)
        assert (await start(c, invite, "bk@example.com")).status_code == 202
        assert len(FakeMailSender.mailbox().to("bk@example.com")) == 1


async def test_register_verify_and_token_redeem_are_rate_limited(
    clean_db: str,
) -> None:
    async with custom_app(
        clean_db, CODE_VERIFY_IP_RATE_LIMIT=3, CODE_VERIFY_EMAIL_RATE_LIMIT=2
    ) as (_, c):
        body = {"email": "rl@example.com", "code": WRONG}
        # per IP + address first (2), then the IP bucket (3 in total)
        assert (await c.post("/v1/auth/register/verify", json=body)).status_code == 400
        assert (await c.post("/v1/auth/register/verify", json=body)).status_code == 400
        blocked = await c.post("/v1/auth/register/verify", json=body)
        assert blocked.status_code == 429
        assert int(blocked.headers["retry-after"]) >= 1
        # the IP bucket (3) is spent by now, whatever the address
        other = {"email": "other@example.com", "code": WRONG}
        assert (await c.post("/v1/auth/register/verify", json=other)).status_code == 429

    async with custom_app(clean_db, CODE_VERIFY_IP_RATE_LIMIT=2) as (_, c):
        token = {"registration_token": "x" * 40, "password": PASSWORD}
        for _ in range(2):
            assert (await c.post("/v1/auth/register/complete", json=token)).status_code == 400
        assert (await c.post("/v1/auth/register/complete", json=token)).status_code == 429


async def test_verify_does_not_block_on_a_resend_holding_the_invite_key_share(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    """`start` holds the invite FOR KEY SHARE while it issues; verify (FOR NO KEY UPDATE) must
    not wait for it."""
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "ks@example.com")
    code = FakeMailSender.mailbox().last_code("ks@example.com")
    async with api_app.state.engine.connect() as holder:
        await holder.execute(text("SELECT id FROM invites FOR KEY SHARE"))
        resp = await asyncio.wait_for(
            api.post("/v1/auth/register/verify", json={"email": "ks@example.com", "code": code}),
            timeout=5,
        )
        await holder.rollback()
    assert resp.status_code == 200


async def test_verify_waiting_on_a_resend_ends_with_code_invalid(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    """A resend holds the code row (revoking it); a verify started meanwhile waits for it and
    then fails cleanly with code_invalid, not a 500."""
    invite = await make_invite(api_app, clock, admin)
    await start(api, invite, "wr@example.com")
    code = FakeMailSender.mailbox().last_code("wr@example.com")
    async with api_app.state.engine.connect() as resend:
        await resend.execute(
            text("UPDATE email_codes SET revoked_at = now() WHERE email = 'wr@example.com'")
        )
        pending = asyncio.create_task(
            api.post("/v1/auth/register/verify", json={"email": "wr@example.com", "code": code})
        )
        await asyncio.sleep(0.3)
        assert not pending.done()  # blocked on the row lock held by the resend
        await resend.commit()
        resp = await asyncio.wait_for(pending, timeout=10)
    assert resp.status_code == 400
    assert resp.json()["code"] == "code_invalid"
