"""The one place e-mail addresses are normalized/validated (schemas, CLI, login)."""

import unicodedata

from email_validator import EmailNotValidError, validate_email

MAX_EMAIL_LENGTH = 254


def normalize_email(raw: str, *, strict: bool = False) -> str:
    """Trim, NFC-normalize, lowercase (domain through IDNA normalization when valid).

    strict=True raises ValueError for malformed addresses (registration, CLI).
    strict=False falls back to the trimmed/lowercased text (login: a malformed address must
    simply fail as invalid credentials, not leak a format error).
    """
    cleaned = unicodedata.normalize("NFC", raw.strip()).lower()
    if len(cleaned) > MAX_EMAIL_LENGTH:
        if strict:
            raise ValueError("email is too long")
        return cleaned
    try:
        return validate_email(cleaned, check_deliverability=False).normalized.lower()
    except EmailNotValidError as exc:
        if strict:
            raise ValueError(str(exc)) from exc
        return cleaned
