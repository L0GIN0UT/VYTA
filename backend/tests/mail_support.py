"""In-memory mailbox for tests (the app sends mail after the response, via the injected sender)."""

import re
from typing import ClassVar

from app.services.mail import MailMessage, MailSendError

_CODE_LINE = re.compile(r"Ваш код: (\d{6})")


class FakeMailSender:
    # The sender of the most recently created app: lets module-level helpers find the mailbox.
    current: ClassVar["FakeMailSender | None"] = None

    def __init__(self) -> None:
        self.sent: list[MailMessage] = []
        self.fail = False
        FakeMailSender.current = self

    async def send(self, message: MailMessage) -> str:
        if self.fail:
            raise MailSendError("SMTPConnectError")
        self.sent.append(message)
        return f"<{len(self.sent)}@fake.invalid>"

    def to(self, address: str) -> list[MailMessage]:
        return [m for m in self.sent if m.to == address]

    def last_code(self, address: str) -> str:
        """The code of the newest code mail to `address` (fails the test if there is none)."""
        for message in reversed(self.to(address)):
            found = _CODE_LINE.search(message.body)
            if found:
                return found.group(1)
        raise AssertionError(f"no code mail for {address}")

    @classmethod
    def mailbox(cls) -> "FakeMailSender":
        assert cls.current is not None
        return cls.current
