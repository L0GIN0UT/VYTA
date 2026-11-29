"""Issuing and verifying e-mailed one-time codes (and the admin-issued fallback code).

Security properties (docs/api/auth.md, docs/architecture.md sections 7 and 8):
- A code is 6 digits from `secrets.randbelow`; only HMAC-SHA256(pepper, purpose|email|code) is
  stored. Verification locks the single active (purpose, e-mail) row FOR UPDATE and compares in
  constant time; it never looks a code up by its hash.
- Wrong guesses are counted atomically and the counter is COMMITTED before the error is
  raised, so a client cannot get free guesses by making the request fail. The row is revoked at
  `max_attempts`.
- Issuing revokes the previous active code in the same transaction and respects the resend
  cooldown and the per-address daily cap. A racing issuer hits the partial unique index; that
  is reported as "cooldown", never as a 500. An active admin-issued code (`created_by` set) is
  never replaced by a public request: it counts as a cooldown until it expires.
- The daily cap and the wrong-guess lock are scoped per (purpose, address): signed-in password
  change cannot be locked by public guessing against the forgot-password code. Only WRONG
  guesses count towards the lock.
- Callers own the transaction around `issue` and `consume` (they must also hold the user locks
  of `app.services.sessions`); `check` commits by itself and must run with no locks held.
"""

import hashlib
import hmac
import secrets
import uuid
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta

import structlog
from sqlalchemy import ColumnElement, func, select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import Settings
from app.core.errors import EmailCodeInvalid
from app.core.ids import uuid7
from app.models import EmailCode

log = structlog.get_logger()

CODE_DIGITS = 6
CODE_SPACE = 10**CODE_DIGITS
DAY = timedelta(hours=24)
# Process-local fallback so a dev instance without EMAIL_CODE_PEPPER still never uses an empty
# HMAC key (prod requires a real pepper, see Settings).
_PROCESS_PEPPER = secrets.token_bytes(32)


@dataclass(frozen=True)
class Issued:
    code: str
    expires_at: datetime


@dataclass(frozen=True)
class Cooldown:
    retry_after_s: int


@dataclass(frozen=True)
class Capped:
    retry_after_s: int


IssueResult = Issued | Cooldown | Capped


@dataclass(frozen=True)
class VerifiedCode:
    id: uuid.UUID
    purpose: str
    email: str
    user_id: uuid.UUID | None
    invite_id: uuid.UUID | None


def canonical_email(email: str) -> str:
    return email.strip().lower()


def generate_code() -> str:
    return f"{secrets.randbelow(CODE_SPACE):0{CODE_DIGITS}d}"


class EmailCodeService:
    def __init__(
        self, session: AsyncSession, settings: Settings, clock: Callable[[], datetime]
    ) -> None:
        self._session = session
        self._settings = settings
        self._clock = clock
        configured = settings.EMAIL_CODE_PEPPER.get_secret_value()
        self._pepper = configured.encode() if configured else _PROCESS_PEPPER

    # ---- hashing ---------------------------------------------------------------------------

    def _hash(self, purpose: str, email: str, code: str) -> str:
        message = b"\x00".join(part.encode() for part in (purpose, canonical_email(email), code))
        return hmac.new(self._pepper, message, hashlib.sha256).hexdigest()

    def burn(self) -> None:
        """Do the work of a verification for an address that has no code (timing equalizer)."""
        digest = self._hash("burn", "burn@invalid", generate_code())
        hmac.compare_digest(digest, digest[::-1])

    # ---- issue -----------------------------------------------------------------------------

    async def issue(
        self,
        *,
        purpose: str,
        email: str,
        user_id: uuid.UUID | None = None,
        invite_id: uuid.UUID | None = None,
        created_by: uuid.UUID | None = None,
        ttl: timedelta | None = None,
        admin: bool = False,
    ) -> IssueResult:
        """Create a fresh code, revoking the previous active one. Does not commit.

        `admin=True` (fallback codes) skips the resend cooldown and the daily cap: the admin
        endpoint has its own per-admin limit and is used precisely when mail is not working.
        """
        s = self._settings
        now = self._clock()
        address = canonical_email(email)

        if not admin and await self._issued_today(purpose, address, now) >= s.EMAIL_CODE_DAILY_CAP:
            return Capped(int(DAY.total_seconds()))

        active = (
            await self._session.execute(
                select(EmailCode)
                .where(*self._active(purpose, address, now=None))
                .with_for_update()
                .execution_options(populate_existing=True)
            )
        ).scalar_one_or_none()
        if active is not None:
            if not admin:
                if active.created_by is not None and active.expires_at > now:
                    # An admin-issued fallback code is not replaced by a public request.
                    return Cooldown(int((active.expires_at - now).total_seconds()) + 1)
                wait = active.created_at + timedelta(seconds=s.EMAIL_CODE_RESEND_COOLDOWN_S) - now
                if wait > timedelta(0):
                    return Cooldown(int(wait.total_seconds()) + 1)
            active.revoked_at = now
            await self._session.flush()

        code = generate_code()
        expires_at = now + (ttl or timedelta(minutes=s.EMAIL_CODE_TTL_MIN))
        row = EmailCode(
            id=uuid7(),
            purpose=purpose,
            email=address,
            user_id=user_id,
            invite_id=invite_id,
            created_by=created_by,
            code_hash=self._hash(purpose, address, code),
            max_attempts=s.EMAIL_CODE_MAX_ATTEMPTS,
            created_at=now,
            expires_at=expires_at,
        )
        try:
            # SAVEPOINT: a lost race (partial unique index) must not roll back the caller's locks.
            async with self._session.begin_nested():
                self._session.add(row)
                await self._session.flush()
        except IntegrityError:
            return Cooldown(s.EMAIL_CODE_RESEND_COOLDOWN_S or 1)
        return Issued(code, expires_at)

    async def reserve_notice(self, *, purpose: str, email: str) -> bool:
        """Count an "account already exists" mail towards the address's daily cap.

        Stores an already-revoked marker row (no usable code) and runs the same queries and
        commit shape as `issue`. Returns False when the cap is reached. Caller commits.
        """
        now = self._clock()
        address = canonical_email(email)
        if await self._issued_today(purpose, address, now) >= self._settings.EMAIL_CODE_DAILY_CAP:
            return False
        await self._session.execute(
            select(EmailCode.id).where(*self._active(purpose, address, now=None)).with_for_update()
        )
        marker = self._hash("notice", address, generate_code())
        self._session.add(
            EmailCode(
                id=uuid7(),
                purpose=purpose,
                email=address,
                code_hash=marker,
                max_attempts=self._settings.EMAIL_CODE_MAX_ATTEMPTS,
                created_at=now,
                expires_at=now + timedelta(seconds=1),
                revoked_at=now,
            )
        )
        await self._session.flush()
        return True

    async def dummy_issue(self, *, purpose: str, email: str) -> None:
        """Run the read queries of `issue` for an address that gets no code (timing shape)."""
        now = self._clock()
        address = canonical_email(email)
        await self._issued_today(purpose, address, now)
        await self._session.execute(
            select(EmailCode.id).where(*self._active(purpose, address, now=None)).with_for_update()
        )
        self.burn()

    async def _issued_today(self, purpose: str, address: str, now: datetime) -> int:
        return int(
            (
                await self._session.execute(
                    select(func.count())
                    .select_from(EmailCode)
                    .where(
                        EmailCode.purpose == purpose,
                        EmailCode.email == address,
                        EmailCode.created_at > now - DAY,
                    )
                )
            ).scalar_one()
        )

    # ---- verify ----------------------------------------------------------------------------

    async def check(
        self, *, purpose: str, email: str, code: str, user_id: uuid.UUID | None = None
    ) -> VerifiedCode:
        """Verify a guess. Commits its own transaction (the attempt is counted even on failure).

        Raises EmailCodeInvalid for every kind of failure. On success the code is NOT consumed:
        the caller consumes it in the transaction that acts on it (`consume`), which is atomic,
        so a code can complete at most one action.
        """
        now = self._clock()
        address = canonical_email(email)

        if await self._is_locked_out(purpose, address, now):
            self.burn()
            await self._session.rollback()
            raise EmailCodeInvalid

        row = (
            await self._session.execute(
                select(EmailCode)
                .where(*self._active(purpose, address, now=now))
                .with_for_update()
                .execution_options(populate_existing=True)
            )
        ).scalar_one_or_none()
        if row is None or (user_id is not None and row.user_id != user_id):
            self.burn()
            await self._session.rollback()
            raise EmailCodeInvalid

        counted = (
            await self._session.execute(
                update(EmailCode)
                .where(EmailCode.id == row.id, EmailCode.attempts < EmailCode.max_attempts)
                .values(attempts=EmailCode.attempts + 1)
                .returning(EmailCode.attempts, EmailCode.max_attempts)
                .execution_options(synchronize_session=False)
            )
        ).one_or_none()
        if counted is None:
            await self._revoke(row.id, now)
            await self._session.commit()
            raise EmailCodeInvalid

        matches = hmac.compare_digest(self._hash(row.purpose, address, code), row.code_hash)
        if not matches:
            await self._session.execute(
                update(EmailCode)
                .where(EmailCode.id == row.id)
                .values(failed_attempts=EmailCode.failed_attempts + 1, last_failed_at=now)
                .execution_options(synchronize_session=False)
            )
            if counted.attempts >= counted.max_attempts:
                await self._revoke(row.id, now)
                log.info("email_code_exhausted", purpose=purpose)
            await self._session.commit()
            raise EmailCodeInvalid
        verified = VerifiedCode(
            id=row.id,
            purpose=row.purpose,
            email=address,
            user_id=row.user_id,
            invite_id=row.invite_id,
        )
        await self._session.commit()
        return verified

    async def consume(self, code_id: uuid.UUID) -> bool:
        """Atomically mark a verified code used; False if it was used/revoked/expired meanwhile.

        Does not commit: it belongs to the transaction that performs the action.
        """
        now = self._clock()
        consumed = (
            await self._session.execute(
                update(EmailCode)
                .where(
                    EmailCode.id == code_id,
                    EmailCode.consumed_at.is_(None),
                    EmailCode.revoked_at.is_(None),
                    EmailCode.expires_at > now,
                )
                .values(consumed_at=now)
                .returning(EmailCode.id)
                .execution_options(synchronize_session=False)
            )
        ).scalar_one_or_none()
        return consumed is not None

    async def revoke_active_for_user(self, user_id: uuid.UUID) -> None:
        """Invalidate every outstanding code of the user (after a password change)."""
        await self._session.execute(
            update(EmailCode)
            .where(
                EmailCode.user_id == user_id,
                EmailCode.consumed_at.is_(None),
                EmailCode.revoked_at.is_(None),
            )
            .values(revoked_at=self._clock())
            .execution_options(synchronize_session=False)
        )

    # ---- helpers ---------------------------------------------------------------------------

    @staticmethod
    def _active(purpose: str, address: str, *, now: datetime | None) -> list[ColumnElement[bool]]:
        conditions: list[ColumnElement[bool]] = [
            EmailCode.purpose == purpose,
            EmailCode.email == address,
            EmailCode.consumed_at.is_(None),
            EmailCode.revoked_at.is_(None),
        ]
        if now is not None:
            conditions.append(EmailCode.expires_at > now)
        return conditions

    async def _revoke(self, code_id: uuid.UUID, now: datetime) -> None:
        await self._session.execute(
            update(EmailCode)
            .where(EmailCode.id == code_id, EmailCode.consumed_at.is_(None))
            .values(revoked_at=now)
            .execution_options(synchronize_session=False)
        )

    async def _is_locked_out(self, purpose: str, address: str, now: datetime) -> bool:
        """Too many WRONG guesses over the last 24 h for this purpose and address: refuse for a
        while.

        Answered with the same error as any other failure, so the lock reveals nothing.
        """
        s = self._settings
        total, last = (
            await self._session.execute(
                select(
                    func.coalesce(func.sum(EmailCode.failed_attempts), 0),
                    func.max(EmailCode.last_failed_at),
                ).where(
                    EmailCode.purpose == purpose,
                    EmailCode.email == address,
                    EmailCode.created_at > now - DAY,
                )
            )
        ).one()
        if int(total) < s.EMAIL_CODE_FAIL_CAP or last is None:
            return False
        return bool(last > now - timedelta(seconds=s.EMAIL_CODE_FAIL_LOCK_S))
