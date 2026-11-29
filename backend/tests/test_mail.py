"""Templates, mail dispatch and logging hygiene."""

from typing import Any

import httpx
import pytest
from fastapi import FastAPI
from structlog.testing import capture_logs

from app.models import User
from app.services.mail_templates import render_account_exists_mail, render_code_mail
from tests.conftest import MutableClock, make_settings
from tests.email_support import WRONG, forgot, start
from tests.helpers import (
    PASSWORD,
    make_invite,
    make_user,
)
from tests.mail_support import FakeMailSender


async def test_codes_and_tokens_never_reach_the_logs(
    api: httpx.AsyncClient, api_app: FastAPI, clock: MutableClock, admin: User
) -> None:
    invite = await make_invite(api_app, clock, admin)
    with capture_logs() as logs:
        await start(api, invite, "log@example.com")
        code = FakeMailSender.mailbox().last_code("log@example.com")
        verified = await api.post(
            "/v1/auth/register/verify", json={"email": "log@example.com", "code": code}
        )
        token = verified.json()["registration_token"]
        await api.post(
            "/v1/auth/register/complete", json={"registration_token": token, "password": PASSWORD}
        )
        await api.post("/v1/auth/register/verify", json={"email": "log@example.com", "code": WRONG})
    dump = repr(logs)
    assert f" {code}" not in dump and f"'{code}'" not in dump
    assert token not in dump
    assert PASSWORD not in dump


async def test_log_sink_logs_metadata_only() -> None:
    from app.services.mail import LogMailSender

    message = render_code_mail(
        purpose="register", to="who@example.com", code="482913", ttl_minutes=15
    )
    with capture_logs() as logs:
        await LogMailSender().send(message)
    assert "482913" not in repr(logs)
    assert "who@example.com" not in repr(logs)
    assert "482913" not in repr(message)


async def test_mail_failure_does_not_fail_the_request(
    api: httpx.AsyncClient, api_app: FastAPI
) -> None:
    await make_user(api_app, "mf@example.com")
    FakeMailSender.mailbox().fail = True
    with capture_logs() as logs:
        resp = await forgot(api, "mf@example.com")
    assert resp.status_code == 202
    assert any(e["event"] == "mail_send_failed" for e in logs)


def test_templates_render_all_purposes_with_plural_ttl() -> None:
    for purpose, title in (
        ("register", "Подтвердите почту"),
        ("password_reset", "Восстановление пароля"),
        ("password_change", "Смена пароля"),
    ):
        mail = render_code_mail(purpose=purpose, to="a@example.com", code="123456", ttl_minutes=15)
        assert "123456" in mail.body
        assert title in mail.body
        assert "15 минут" in mail.body
        assert mail.html is not None and "{{" not in mail.html and "{{" not in mail.body
    one = render_code_mail(purpose="register", to="a@example.com", code="1", ttl_minutes=1)
    assert "1 минуту" in one.body
    two = render_code_mail(purpose="register", to="a@example.com", code="1", ttl_minutes=22)
    assert "22 минуты" in two.body


def test_template_values_are_escaped_and_not_rescanned() -> None:
    from app.services import mail_templates

    values = {
        "code": "<script>alert(1)</script>",
        "purpose_title": "{{code}}",
        "purpose_text": '"><img src=x>',
        "ttl_text": "&",
        "ignore_text": "x",
    }
    rendered = mail_templates._render(mail_templates._template("code.html"), values, escape=True)
    assert "<script>alert(1)</script>" not in rendered
    assert "&lt;script&gt;" in rendered
    assert '"><img src=x>' not in rendered
    assert "{{code}}" in rendered  # a value is never re-scanned for placeholders
    text = mail_templates._render(mail_templates._template("code.txt"), values, escape=False)
    assert "<script>" in text  # plain text is not HTML-escaped


def test_account_exists_mail_has_no_code_block() -> None:
    mail = render_account_exists_mail(to="a@example.com")
    assert mail.subject == "У вас уже есть аккаунт VYTA"
    assert "Ваш код" not in mail.body
    assert mail.html is not None and "{{" not in mail.html


def test_unknown_placeholder_is_an_error() -> None:
    from app.services import mail_templates

    with pytest.raises(KeyError):
        mail_templates._render("{{nope}}", {}, escape=True)


def test_plain_smtp_only_allowed_in_dev() -> None:
    from pydantic import ValidationError

    assert make_settings("x", ENV="dev", SMTP_TLS_MODE="none").SMTP_TLS_MODE == "none"
    for env in ("test", "prod"):
        with pytest.raises(ValidationError):
            make_settings("x", ENV=env, SMTP_TLS_MODE="none")


# ---- SMTP sender and dispatch --------------------------------------------------------------------


def _smtp_settings(**overrides: object) -> Any:
    return make_settings("x", MAIL_FROM="VYTA <no-reply@vyta.test>", **overrides)


async def test_smtp_sender_uses_verified_tls(monkeypatch: pytest.MonkeyPatch) -> None:
    import aiosmtplib

    from app.services.mail_smtp import SmtpMailSender

    captured: dict[str, Any] = {}

    async def fake_send(message: Any, **kwargs: Any) -> None:
        captured.update(kwargs)
        captured["message"] = message

    monkeypatch.setattr(aiosmtplib, "send", fake_send)
    mail = render_code_mail(purpose="register", to="a@example.com", code="123456", ttl_minutes=15)
    message_id = await SmtpMailSender(_smtp_settings(SMTP_TLS_MODE="starttls")).send(mail)
    assert message_id.startswith("<")
    assert captured["validate_certs"] is True
    assert captured["start_tls"] is True and captured["use_tls"] is False
    assert captured["message"].is_multipart()
    assert captured["message"]["To"] == "a@example.com"

    await SmtpMailSender(_smtp_settings(SMTP_TLS_MODE="implicit")).send(mail)
    assert captured["use_tls"] is True and captured["start_tls"] is False


async def test_smtp_sender_maps_failures_to_mail_send_error(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    import aiosmtplib

    from app.services.mail import MailMessage, MailSendError
    from app.services.mail_smtp import SmtpMailSender

    sender = SmtpMailSender(_smtp_settings())
    mail = render_code_mail(purpose="register", to="a@example.com", code="123456", ttl_minutes=15)

    async def refuse(*_: Any, **__: Any) -> None:
        raise aiosmtplib.SMTPConnectError("server said 550 a@example.com")

    monkeypatch.setattr(aiosmtplib, "send", refuse)
    with pytest.raises(MailSendError) as caught:
        await sender.send(mail)
    assert "a@example.com" not in str(caught.value)  # only the exception class survives

    async def broken_pipe(*_: Any, **__: Any) -> None:
        raise OSError("boom")

    monkeypatch.setattr(aiosmtplib, "send", broken_pipe)
    with pytest.raises(MailSendError):
        await sender.send(mail)

    # a recipient with a newline cannot be built into a message: wrapped, not leaked as ValueError
    evil = MailMessage(
        purpose="register", to="a@example.com\nBcc: x@example.com", subject="s", body="b"
    )
    with pytest.raises(MailSendError):
        await sender.send(evil)


async def test_smtp_sender_against_a_refused_endpoint() -> None:
    from app.services.mail import MailSendError
    from app.services.mail_smtp import SmtpMailSender

    sender = SmtpMailSender(_smtp_settings(SMTP_HOST="127.0.0.1", SMTP_PORT=1, SMTP_TIMEOUT_S=2))
    mail = render_code_mail(purpose="register", to="a@example.com", code="123456", ttl_minutes=15)
    with pytest.raises(MailSendError):
        await sender.send(mail)


async def test_dispatch_swallows_and_logs_crashes_without_the_body() -> None:
    from app.services.mail import MailMessage, MailSendError, dispatch

    class Crashing:
        async def send(self, message: MailMessage) -> str:
            raise RuntimeError(message.body)

    class Refusing:
        async def send(self, message: MailMessage) -> str:
            raise MailSendError("SMTPConnectError")

    mail = render_code_mail(purpose="register", to="a@example.com", code="482913", ttl_minutes=15)
    with capture_logs() as logs:
        await dispatch(Crashing(), mail)
        await dispatch(Refusing(), mail)
    events = [e["event"] for e in logs]
    assert "mail_dispatch_crashed" in events and "mail_send_failed" in events
    assert "482913" not in repr([{k: v for k, v in e.items() if k != "exc_info"} for e in logs])
