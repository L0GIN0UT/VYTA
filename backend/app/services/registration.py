"""Registration with an invite and an e-mailed code (docs/api/auth.md).

start    invite + e-mail  -> code mailed (or an "account exists" mail); the caller answers 202
verify   e-mail + code    -> single-use registration token bound to the e-mail and the invite
complete token + password -> account created, invite consumed, session issued

The invite is checked before a code is sent and re-validated under its row lock at verify and
at completion; it is consumed only when the account is created. Lock order: invites first,
then email_codes / email_tokens.
"""

from collections.abc import Callable
from datetime import datetime

import structlog
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core import security
from app.core.config import Settings
from app.core.errors import EmailCodeInvalid, InviteInvalid, RegistrationTokenInvalid
from app.models import Invite, User
from app.services.auth import AuthService, IssuedSession, validate_password
from app.services.email_codes import EmailCodeService, canonical_email
from app.services.email_flow_common import AddressGate, code_mail, invite_usable, lock_invite
from app.services.email_tokens import KIND_REGISTRATION, EmailTokenService, TokenGrant
from app.services.mail import MailMessage
from app.services.mail_templates import render_account_exists_mail

log = structlog.get_logger()

MAX_INVITE_INPUT_LENGTH = 64
PURPOSE = "register"


class RegistrationService:
    def __init__(
        self, session: AsyncSession, settings: Settings, clock: Callable[[], datetime]
    ) -> None:
        self._session = session
        self._settings = settings
        self._clock = clock
        self._codes = EmailCodeService(session, settings, clock)
        self._tokens = EmailTokenService(session, settings, clock)
        self._auth = AuthService(session, settings, clock)

    async def start(
        self, *, invite_code: str, email: str, address_gate: AddressGate | None = None
    ) -> MailMessage | None:
        """Returns the mail to send in the background, or None (cooldown, cap, throttled).

        Only an unusable invite is reported to the client (invites are secrets, so that does not
        reveal anything about accounts). Everything about the e-mail address is silent, and the
        three outcomes (new, taken, throttled) run the same shape of queries.
        """
        now = self._clock()
        canonical = (
            security.normalize_invite_code(invite_code)
            if len(invite_code) <= MAX_INVITE_INPUT_LENGTH
            else None
        )
        if canonical is None:
            raise InviteInvalid
        invite_id = (
            await self._session.execute(
                select(Invite.id).where(Invite.code_hash == security.hash_invite_code(canonical))
            )
        ).scalar_one_or_none()
        if invite_id is None:
            raise InviteInvalid
        # Lock (FOR KEY SHARE) and re-validate before issuing, so a revocation cannot slip past.
        invite = await lock_invite(self._session, invite_id, key_share_only=True)
        if invite is None or not invite_usable(invite, now):
            await self._session.rollback()
            raise InviteInvalid

        address = canonical_email(email)
        allowed = True if address_gate is None else await address_gate()
        if not allowed:
            await self._codes.dummy_issue(purpose=PURPOSE, email=address)
            await self._session.commit()
            return None
        if await self._auth.email_taken(address):
            notify = await self._codes.reserve_notice(purpose=PURPOSE, email=address)
            await self._session.commit()
            return render_account_exists_mail(to=address) if notify else None

        result = await self._codes.issue(purpose=PURPOSE, email=address, invite_id=invite_id)
        await self._session.commit()
        return code_mail(result, purpose=PURPOSE, to=address, settings=self._settings)

    async def verify(self, *, email: str, code: str) -> TokenGrant:
        address = canonical_email(email)
        verified = await self._codes.check(purpose=PURPOSE, email=address, code=code)
        if verified.invite_id is None:
            raise EmailCodeInvalid
        invite = await lock_invite(self._session, verified.invite_id)
        if (
            invite is None
            or not invite_usable(invite, self._clock())
            or await self._auth.email_taken(address)
        ):
            await self._session.rollback()
            raise EmailCodeInvalid
        if not await self._codes.consume(verified.id):
            await self._session.rollback()
            raise EmailCodeInvalid
        raw = await self._tokens.mint(
            kind=KIND_REGISTRATION, email=address, invite_id=verified.invite_id
        )
        await self._session.commit()
        return TokenGrant(token=raw, expires_in_s=self._tokens.ttl_s)

    async def complete(self, *, registration_token: str, password: str) -> IssuedSession:
        validate_password(password)
        bound = await self._tokens.peek(registration_token, KIND_REGISTRATION)
        if bound is None or bound.invite_id is None:
            raise RegistrationTokenInvalid
        bound_email, invite_id = bound.email, bound.invite_id
        # End the read transaction: no connection state is held across the Argon2 work.
        await self._session.rollback()
        password_hash = await security.hash_password(password)
        now = self._clock()

        # Invite first (lock order), then the atomic single use of the token.
        invite = await lock_invite(self._session, invite_id)
        if invite is None or not invite_usable(invite, now):
            await self._session.rollback()
            raise RegistrationTokenInvalid
        if not await self._tokens.consume(registration_token, KIND_REGISTRATION):
            await self._session.rollback()
            raise RegistrationTokenInvalid
        user = User(email=bound_email, password_hash=password_hash)
        self._session.add(user)
        try:
            await self._session.flush()
        except IntegrityError as exc:
            await self._session.rollback()
            raise RegistrationTokenInvalid from exc
        invite.used_by = user.id
        invite.used_at = now
        issued = await self._auth.issue_session(user)
        await self._session.commit()
        log.info("user_registered", user_id=str(user.id))
        return issued
