"""Outgoing mail interface (the SMTP sender and the dev sink arrive with the auth-email slice).

Rules every implementation must follow:
- Never log or persist the message body or any code. Log metadata only: purpose, masked
  recipient (see app/core/emails.py), and a message id. This applies to the dev log-only sink
  too: a development log must not become a source of valid codes.
- SMTP: TLS only (STARTTLS or implicit, per SMTP_TLS_MODE), certificates always verified; there
  is no plain-text mode.
- Sending is best-effort and must not reveal to the caller whether the address exists.
"""

from dataclasses import dataclass
from typing import Protocol


@dataclass(frozen=True)
class MailMessage:
    purpose: str
    to: str
    subject: str
    body: str


class MailSender(Protocol):
    async def send(self, message: MailMessage) -> str:
        """Send the message; returns an opaque message id suitable for logging."""
        ...
