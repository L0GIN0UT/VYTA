"""Renders the transactional e-mails from app/templates/email (design source of truth)."""

import html
import re
from collections.abc import Mapping
from functools import lru_cache
from pathlib import Path
from typing import Literal

from app.services.mail import MailMessage

TEMPLATE_DIR = Path(__file__).resolve().parent.parent / "templates" / "email"
_PLACEHOLDER = re.compile(r"\{\{(\w+)\}\}")

MailKind = Literal["register", "reset", "change"]

SUBJECT_CODE = "Код подтверждения VYTA"
SUBJECT_ACCOUNT_EXISTS = "У вас уже есть аккаунт VYTA"

_IGNORE_DEFAULT = "Если это были не вы — просто проигнорируйте письмо. Ничего не изменится."
_IGNORE_CHANGE = (
    "Если пароль меняли не вы, значит кто-то знает ваш пароль. Откройте VYTA и восстановите "
    "пароль через «Забыли пароль?»."
)
_PURPOSE_TEXTS: dict[MailKind, tuple[str, str, str]] = {
    # kind: (title, text, ignore_text)
    "register": (
        "Подтвердите почту",
        "Вы создаёте аккаунт в VYTA. Введите этот код в приложении, чтобы подтвердить почту.",
        _IGNORE_DEFAULT,
    ),
    "reset": (
        "Восстановление пароля",
        "Мы получили запрос на восстановление пароля. "
        "Введите этот код в приложении, чтобы задать новый.",
        _IGNORE_DEFAULT,
    ),
    "change": (
        "Смена пароля",
        "Вы меняете пароль в VYTA. Введите этот код в приложении, чтобы подтвердить смену.",
        _IGNORE_CHANGE,
    ),
}
_KIND_BY_PURPOSE: dict[str, MailKind] = {
    "register": "register",
    "password_reset": "reset",
    "password_change": "change",
}
_MINUTE_FORMS = ("минуту", "минуты", "минут")
_FEW_MAX = 4
_TEENS = range(11, 15)


def _ttl_text(minutes: int) -> str:
    """Russian plural: 1 минуту, 2-4 минуты, 5+ минут (11-14 are 'минут')."""
    if minutes % 100 in _TEENS:
        form = _MINUTE_FORMS[2]
    elif minutes % 10 == 1:
        form = _MINUTE_FORMS[0]
    elif 2 <= minutes % 10 <= _FEW_MAX:
        form = _MINUTE_FORMS[1]
    else:
        form = _MINUTE_FORMS[2]
    return f"{minutes} {form}"


@lru_cache
def _template(name: str) -> str:
    return (TEMPLATE_DIR / name).read_text(encoding="utf-8")


def _render(template: str, values: Mapping[str, str], *, escape: bool) -> str:
    """Single-pass `{{name}}` substitution: values are never re-scanned for placeholders, and
    HTML output escapes every value. An unknown placeholder is a programming error (KeyError)."""

    def substitute(match: re.Match[str]) -> str:
        value = values[match.group(1)]
        return html.escape(value, quote=True) if escape else value

    return _PLACEHOLDER.sub(substitute, template)


def render_code_mail(*, purpose: str, to: str, code: str, ttl_minutes: int) -> MailMessage:
    title, text, ignore = _PURPOSE_TEXTS[_KIND_BY_PURPOSE[purpose]]
    values = {
        "code": code,
        "purpose_title": title,
        "purpose_text": text,
        "ttl_text": _ttl_text(ttl_minutes),
        "ignore_text": ignore,
    }
    return MailMessage(
        purpose=purpose,
        to=to,
        subject=SUBJECT_CODE,
        body=_render(_template("code.txt"), values, escape=False),
        html=_render(_template("code.html"), values, escape=True),
    )


def render_account_exists_mail(*, to: str) -> MailMessage:
    return MailMessage(
        purpose="account_exists",
        to=to,
        subject=SUBJECT_ACCOUNT_EXISTS,
        body=_render(_template("account_exists.txt"), {}, escape=False),
        html=_render(_template("account_exists.html"), {}, escape=True),
    )
