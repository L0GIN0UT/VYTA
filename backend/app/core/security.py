"""Password hashing, JWT access tokens, opaque tokens and invite codes. No I/O, no DB."""

import asyncio
import base64
import hashlib
import re
import secrets
import uuid
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from functools import lru_cache
from typing import Any

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError

# ---- passwords (Argon2id) -------------------------------------------------------------------

# argon2-cffi defaults follow RFC 9106 "low memory" profile: Argon2id, t=3, m=64 MiB, p=4.
_hasher = PasswordHasher()


def _hash_password_sync(password: str) -> str:
    return _hasher.hash(password)


def _verify_password_sync(password_hash: str, password: str) -> bool:
    try:
        return _hasher.verify(password_hash, password)
    except (VerificationError, InvalidHashError):
        return False


_DEFAULT_ARGON2_CONCURRENCY = 3
_argon2_limit = _DEFAULT_ARGON2_CONCURRENCY
_semaphore: asyncio.Semaphore | None = None
_semaphore_loop: asyncio.AbstractEventLoop | None = None


def configure_argon2_concurrency(limit: int) -> None:
    """Cap parallel Argon2 operations (each needs ~64 MiB and a thread)."""
    global _argon2_limit, _semaphore
    _argon2_limit = limit
    _semaphore = None


def _argon2_semaphore() -> asyncio.Semaphore:
    # One semaphore per running loop (asyncio primitives are loop-bound; tests/CLI use several).
    global _semaphore, _semaphore_loop
    loop = asyncio.get_running_loop()
    if _semaphore is None or _semaphore_loop is not loop:
        _semaphore = asyncio.Semaphore(_argon2_limit)
        _semaphore_loop = loop
    return _semaphore


async def hash_password(password: str) -> str:
    # CPU/memory heavy: off the event loop, and globally bounded.
    async with _argon2_semaphore():
        return await asyncio.to_thread(_hash_password_sync, password)


async def verify_password(password_hash: str, password: str) -> bool:
    async with _argon2_semaphore():
        return await asyncio.to_thread(_verify_password_sync, password_hash, password)


def password_needs_rehash(password_hash: str) -> bool:
    return _hasher.check_needs_rehash(password_hash)


@lru_cache
def dummy_password_hash() -> str:
    return _hash_password_sync(secrets.token_urlsafe(16))


async def verify_against_dummy(password: str) -> None:
    """Burn the same work as a real verify when the account does not exist (timing equalizer)."""
    dummy = await asyncio.to_thread(dummy_password_hash)
    await verify_password(dummy, password)


# ---- opaque tokens ----------------------------------------------------------------------------


def generate_refresh_token() -> str:
    """32 random bytes, base64url (43 chars), per docs/api/auth.md."""
    return secrets.token_urlsafe(32)


# Upper bound for opaque tokens accepted from clients (ours are 43 chars); schemas and services
# share it so over-long input is rejected before any hashing.
TOKEN_MAX_LENGTH = 128


def sha256_hex(value: str) -> str:
    return hashlib.sha256(value.encode()).hexdigest()


def hash_refresh_token(token: str) -> str:
    return sha256_hex(token)


# ---- invite codes -----------------------------------------------------------------------------

CROCKFORD_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
INVITE_CODE_LENGTH = 12
_CROCKFORD_ALIASES = str.maketrans({"O": "0", "I": "1", "L": "1"})
_IGNORED = re.compile(r"[\s-]")


def generate_invite_code() -> str:
    """Canonical 12-char code (60 bits of entropy), without separators."""
    return "".join(secrets.choice(CROCKFORD_ALPHABET) for _ in range(INVITE_CODE_LENGTH))


def format_invite_code(code: str) -> str:
    return "-".join(code[i : i + 4] for i in range(0, INVITE_CODE_LENGTH, 4))


def normalize_invite_code(raw: str) -> str | None:
    """Canonical form of user input, or None if it cannot be a valid code."""
    code = _IGNORED.sub("", raw).upper().translate(_CROCKFORD_ALIASES)
    if len(code) != INVITE_CODE_LENGTH or any(c not in CROCKFORD_ALPHABET for c in code):
        return None
    return code


def hash_invite_code(canonical_code: str) -> str:
    return sha256_hex(canonical_code)


# ---- access tokens (JWT HS256) ----------------------------------------------------------------


ACCESS_TOKEN_AUDIENCE = "vyta-api"  # noqa: S105  (JWT aud claim, not a secret)
ACCESS_TOKEN_TYPE = "access"  # noqa: S105  (JWT `typ` claim value, not a secret)


class AccessTokenError(Exception):
    """Token is malformed, badly signed or expired."""


@dataclass(frozen=True)
class AccessClaims:
    user_id: uuid.UUID
    role: str
    session_version: int
    expires_at: datetime


def create_access_token(
    *, user_id: uuid.UUID, role: str, session_version: int, secret: str, now: datetime, ttl_s: int
) -> str:
    payload: dict[str, Any] = {
        "sub": str(user_id),
        "role": role,
        # users.session_version at issue time: a later bump (reset, disable) kills the token.
        "sv": session_version,
        "aud": ACCESS_TOKEN_AUDIENCE,
        "typ": ACCESS_TOKEN_TYPE,
        "iat": int(now.timestamp()),
        "exp": int((now + timedelta(seconds=ttl_s)).timestamp()),
        "jti": uuid.uuid4().hex,
    }
    return jwt.encode(payload, secret, algorithm="HS256")


def decode_access_token(token: str, *, secret: str, now: datetime) -> AccessClaims:
    """Validate signature (HS256 only) and expiry against the injected clock."""
    try:
        payload = jwt.decode(
            token,
            secret,
            algorithms=["HS256"],
            audience=ACCESS_TOKEN_AUDIENCE,
            options={
                "require": ["sub", "exp", "iat", "jti", "aud", "typ", "sv"],
                # exp/iat are checked below against the injectable clock, not wall time.
                "verify_exp": False,
                "verify_iat": False,
            },
        )
        if payload["typ"] != ACCESS_TOKEN_TYPE:
            raise AccessTokenError("wrong token type")
        exp = datetime.fromtimestamp(int(payload["exp"]), UTC)
        user_id = uuid.UUID(payload["sub"])
        role = str(payload["role"])
        session_version = int(payload["sv"])
    except (jwt.PyJWTError, ValueError, KeyError, TypeError) as exc:
        raise AccessTokenError("invalid token") from exc
    if exp <= now:
        raise AccessTokenError("expired token")
    return AccessClaims(user_id=user_id, role=role, session_version=session_version, expires_at=exp)


def b64url_encode(raw: str) -> str:
    return base64.urlsafe_b64encode(raw.encode()).decode().rstrip("=")


def b64url_decode(value: str) -> str:
    padded = value + "=" * (-len(value) % 4)
    return base64.urlsafe_b64decode(padded.encode()).decode()
