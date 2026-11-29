"""SMTP sender (aiosmtplib). TLS is mandatory and certificates are always verified."""

from email.errors import HeaderParseError
from email.message import EmailMessage
from email.utils import formataddr, make_msgid, parseaddr

import aiosmtplib

from app.core.config import Settings
from app.services.mail import MailMessage, MailSendError


class SmtpMailSender:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings

    def _build(self, message: MailMessage) -> EmailMessage:
        name, address = parseaddr(self._settings.MAIL_FROM)
        mail = EmailMessage()
        mail["From"] = formataddr((name, address)) if name else address
        mail["To"] = message.to
        mail["Subject"] = message.subject
        mail["Message-ID"] = make_msgid(domain=address.rpartition("@")[2] or None)
        mail["Auto-Submitted"] = "auto-generated"
        mail.set_content(message.body)
        if message.html is not None:
            mail.add_alternative(message.html, subtype="html")
        return mail

    async def send(self, message: MailMessage) -> str:
        s = self._settings
        try:
            mail = self._build(message)
            await aiosmtplib.send(
                mail,
                hostname=s.SMTP_HOST,
                port=s.SMTP_PORT,
                username=s.SMTP_USERNAME or None,
                password=s.SMTP_PASSWORD.get_secret_value() or None,
                # "none" (plain) is rejected by Settings outside ENV=dev (Mailpit).
                use_tls=s.SMTP_TLS_MODE == "implicit",
                start_tls=s.SMTP_TLS_MODE == "starttls",
                validate_certs=True,
                timeout=s.SMTP_TIMEOUT_S,
            )
        except (aiosmtplib.SMTPException, OSError, ValueError, HeaderParseError) as exc:
            # Only the exception class: server replies may echo the address or credentials.
            raise MailSendError(type(exc).__name__) from exc
        return str(mail["Message-ID"])
