import asyncio
import time
import uuid
from datetime import UTC, datetime, timedelta
from types import SimpleNamespace

import jwt
import pytest

from app.core import ids, security
from app.core.ids import uuid7
from app.core.ratelimit import InMemoryRateLimiter

SECRET = "s" * 40
NOW = datetime(2026, 1, 1, tzinfo=UTC)


def test_invite_code_roundtrip_and_format() -> None:
    code = security.generate_invite_code()
    assert len(code) == 12
    assert set(code) <= set(security.CROCKFORD_ALPHABET)
    shown = security.format_invite_code(code)
    assert len(shown) == 14
    assert shown.count("-") == 2
    assert security.normalize_invite_code(shown) == code
    assert security.normalize_invite_code(f"  {shown.lower().replace('-', ' ')} ") == code


@pytest.mark.parametrize("bad", ["", "ABCD-EFGH", "ABCD-EFGH-IJKU", "!!!!-!!!!-!!!!", "A" * 13])
def test_invite_code_rejects_malformed(bad: str) -> None:
    assert security.normalize_invite_code(bad) is None


def test_invite_code_crockford_aliases() -> None:
    assert security.normalize_invite_code("oIl0-1111-1111") == "011011111111"


def test_hashes_are_sha256_hex() -> None:
    assert len(security.hash_refresh_token("x")) == 64
    assert security.hash_invite_code("ABC") == security.sha256_hex("ABC")


def test_refresh_token_is_32_bytes_base64url() -> None:
    token = security.generate_refresh_token()
    assert len(token) == 43
    assert token != security.generate_refresh_token()


async def test_password_hash_is_argon2id_and_verifies() -> None:
    hashed = await security.hash_password("a long enough password")
    assert hashed.startswith("$argon2id$")
    assert await security.verify_password(hashed, "a long enough password")
    assert not await security.verify_password(hashed, "something else entirely")
    assert not await security.verify_password("not-a-hash", "x")


def _token(**kwargs: object) -> str:
    base: dict[str, object] = {
        "user_id": uuid.uuid4(),
        "role": "user",
        "session_version": 0,
        "secret": SECRET,
    }
    base.update(kwargs)
    return security.create_access_token(now=NOW, ttl_s=900, **base)  # type: ignore[arg-type]


def test_access_token_valid_then_expired() -> None:
    uid = uuid.uuid4()
    token = _token(user_id=uid)
    claims = security.decode_access_token(token, secret=SECRET, now=NOW + timedelta(seconds=899))
    assert claims.user_id == uid
    with pytest.raises(security.AccessTokenError):
        security.decode_access_token(token, secret=SECRET, now=NOW + timedelta(seconds=900))


def test_access_token_rejects_wrong_secret_alg_none_and_garbage() -> None:
    token = _token()
    with pytest.raises(security.AccessTokenError):
        security.decode_access_token(token, secret="z" * 40, now=NOW)
    forged = jwt.encode(
        {"sub": str(uuid.uuid4()), "exp": 9999999999, "iat": 1, "jti": "x", "role": "admin"},
        key="",
        algorithm="none",
    )
    with pytest.raises(security.AccessTokenError):
        security.decode_access_token(forged, secret=SECRET, now=NOW)
    with pytest.raises(security.AccessTokenError):
        security.decode_access_token("garbage", secret=SECRET, now=NOW)


def test_uuid7_is_versioned_and_unique() -> None:
    a, b = uuid7(), uuid7()
    assert a.version == 7
    assert a != b
    assert a.variant == uuid.RFC_4122


def test_uuid7_is_time_ordered(monkeypatch: pytest.MonkeyPatch) -> None:
    clock_ns = [1_700_000_000_000_000_000]
    monkeypatch.setattr(ids, "time", SimpleNamespace(time_ns=lambda: clock_ns[0]))
    generated = []
    for _ in range(5):
        generated.append(uuid7())
        clock_ns[0] += 1_000_000  # +1 ms
    assert generated == sorted(generated)
    assert generated[0].int >> 80 == 1_700_000_000_000


def test_access_token_requires_audience_and_type() -> None:
    now = NOW
    base: dict[str, object] = {
        "sub": str(uuid.uuid4()),
        "role": "user",
        "sv": 0,
        "iat": int(now.timestamp()),
        "exp": int(now.timestamp()) + 600,
        "jti": "j",
        "aud": "vyta-api",
        "typ": "access",
    }
    security.decode_access_token(
        jwt.encode(base, SECRET, algorithm="HS256"), secret=SECRET, now=now
    )
    for broken in (
        {**base, "aud": "someone-else"},
        {**base, "typ": "refresh"},
        {k: v for k, v in base.items() if k != "aud"},
        {k: v for k, v in base.items() if k != "typ"},
        {k: v for k, v in base.items() if k != "sv"},
    ):
        with pytest.raises(security.AccessTokenError):
            security.decode_access_token(
                jwt.encode(broken, SECRET, algorithm="HS256"), secret=SECRET, now=now
            )


async def test_argon2_concurrency_is_bounded(monkeypatch: pytest.MonkeyPatch) -> None:
    running = 0
    peak = 0

    def slow_hash(_password: str) -> str:
        nonlocal running, peak
        running += 1
        peak = max(peak, running)
        time.sleep(0.05)
        running -= 1
        return "h"

    monkeypatch.setattr(security, "_hash_password_sync", slow_hash)
    security.configure_argon2_concurrency(2)
    try:
        await asyncio.gather(*(security.hash_password("x") for _ in range(8)))
    finally:
        security.configure_argon2_concurrency(3)
    assert peak == 2


async def test_rate_limiter_sliding_window() -> None:
    now = [100.0]
    limiter = InMemoryRateLimiter(clock=lambda: now[0])
    for _ in range(3):
        assert (await limiter.hit("k", limit=3, window_s=60)).allowed
    blocked = await limiter.hit("k", limit=3, window_s=60)
    assert not blocked.allowed
    assert 1 <= blocked.retry_after_s <= 61
    assert (await limiter.hit("other", limit=3, window_s=60)).allowed
    now[0] += 61
    assert (await limiter.hit("k", limit=3, window_s=60)).allowed


async def test_rate_limiter_caps_keys_evicting_least_recently_used() -> None:
    limiter = InMemoryRateLimiter(clock=lambda: 1.0, max_keys=3)
    for key in ("a", "b", "c"):
        await limiter.hit(key, limit=1, window_s=60)
    await limiter.hit("a", limit=1, window_s=60)  # touch a: b is now the oldest
    await limiter.hit("d", limit=1, window_s=60)
    assert len(limiter) == 3
    assert (await limiter.hit("b", limit=1, window_s=60)).allowed  # evicted, starts fresh
    assert not (await limiter.hit("a", limit=1, window_s=60)).allowed  # kept its history


async def test_rate_limiter_sweeps_expired_keys_periodically_not_every_call() -> None:
    now = [0.0]
    limiter = InMemoryRateLimiter(clock=lambda: now[0], sweep_interval_s=60)
    for i in range(5):
        await limiter.hit(f"k{i}", limit=1, window_s=10)
    now[0] = 30  # expired, but the sweep is not due yet
    await limiter.hit("x", limit=1, window_s=10)
    assert len(limiter) == 6
    now[0] = 61  # sweep due: all stale keys go, only y remains
    await limiter.hit("y", limit=1, window_s=10)
    assert len(limiter) == 1
