"""Outgoing mail: the sender interface, the dev log-only sink and the fire-and-forget dispatch.

Rules every implementation must follow:
- Never log or persist the message body or any code. Log metadata only: purpose, masked
  recipient (see app/core/emails.py), and a message id. This applies to the dev log-only sink
  too: a development log must not become a source of valid codes.
- SMTP: TLS (STARTTLS or implicit, per SMTP_TLS_MODE), certificates always verified; plain
  SMTP exists only for the dev Mailpit container and is rejected outside ENV=dev.
- Sending is best-effort and must not reveal to the caller whether the address exists: the
  routes hand `dispatch` to a background task that runs after the response.
"""

import uuid
from dataclasses import dataclass
from typing import Protocol

import structlog

log = structlog.get_logger()


class MailSendError(Exception):
    """The message could not be handed to the mail server (reason is never user data)."""


@dataclass(frozen=True)
class MailMessage:
    purpose: str
    to: str
    subject: str
    body: str
    html: str | None = None

    def __repr__(self) -> str:
        # The body carries the code: keep it out of tracebacks and debug output.
        return f"MailMessage(purpose={self.purpose!r})"


class MailSender(Protocol):
    async def send(self, message: MailMessage) -> str:
        """Send the message; returns an opaque message id suitable for logging."""
        ...


class LogMailSender:
    """Development sink (MAIL_ENABLED=false): records that a mail would be sent, nothing else.

    Use Mailpit (infra compose, dev profile) to actually look at the messages.
    """

    async def send(self, message: MailMessage) -> str:
        message_id = f"<{uuid.uuid4().hex}@log.invalid>"
        log.info("mail_not_sent_log_sink", purpose=message.purpose, message_id=message_id)
        return message_id


async def dispatch(sender: MailSender, message: MailMessage) -> None:
    """Send in the background: failures are logged (metadata only), never raised to a request."""
    try:
        message_id = await sender.send(message)
    except MailSendError as exc:
        log.warning("mail_send_failed", purpose=message.purpose, reason=str(exc))
        return
    except Exception:  # background task boundary: nothing may escape and kill the worker loop
        log.exception("mail_dispatch_crashed", purpose=message.purpose)
        return
    log.info("mail_sent", purpose=message.purpose, message_id=message_id)
