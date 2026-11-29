from functools import lru_cache
from pathlib import Path
from typing import Literal

from pydantic import Field, SecretStr, field_validator, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

MIN_PEPPER_LENGTH = 32


class DatabaseSettings(BaseSettings):
    """Only what Alembic and the CLI need; must not require auth secrets."""

    model_config = SettingsConfigDict(env_file=".env", extra="ignore")

    DATABASE_URL: str = "postgresql+asyncpg://vyta:vyta@localhost:5432/vyta"


class JobSettings(DatabaseSettings):
    """What the maintenance service needs. It must not require auth or mail secrets."""

    ENV: Literal["dev", "test", "prod"] = "dev"
    LOG_LEVEL: str = "INFO"

    # Retention (docs/adr/0011-background-jobs-and-backups.md).
    SYNC_OPS_RETENTION_DAYS: int = Field(default=90, gt=0)
    BARCODE_LOOKUP_RETENTION_DAYS: int = Field(default=30, gt=0)
    REFRESH_TOKEN_PURGE_GRACE_DAYS: int = Field(default=1, ge=0)
    BACKUP_RETENTION_DAYS: int = Field(default=14, gt=0)
    # Append-only list of deleted user ids kept outside the database so a restored backup can
    # re-apply deletions; contains ids and timestamps only.
    ACCOUNT_DELETION_LEDGER_DIR: Path = Path("./data/ledger")
    # status.json written by the backup service (read-only mount); the maintenance job mirrors it
    # into job_runs so /v1/admin/maintenance shows backup health.
    BACKUP_STATUS_FILE: Path | None = None
    # Root of locally stored user files (photos, slice 4.7). None: nothing is stored locally yet.
    FILE_STORAGE_DIR: Path | None = None

    @field_validator("BACKUP_STATUS_FILE", "FILE_STORAGE_DIR", mode="before")
    @classmethod
    def _empty_means_unset(cls, value: object) -> object:
        # docker compose passes unset optional paths as empty strings.
        return None if value == "" else value

    @model_validator(mode="after")
    def _require_absolute_ledger_dir_in_prod(self) -> "JobSettings":
        # A relative path would silently land inside the container filesystem and be lost.
        if self.ENV == "prod" and not self.ACCOUNT_DELETION_LEDGER_DIR.is_absolute():
            raise ValueError("ACCOUNT_DELETION_LEDGER_DIR must be an absolute path in prod")
        if (
            self.ENV == "prod"
            and self.FILE_STORAGE_DIR is not None
            and not self.FILE_STORAGE_DIR.is_absolute()
        ):
            raise ValueError("FILE_STORAGE_DIR must be an absolute path in prod")
        return self


class Settings(JobSettings):
    PUBLIC_BASE_URL: str = "http://localhost:8000"

    # Auth. JWT_SECRET has no default on purpose: the app must not start with a guessable key.
    JWT_SECRET: SecretStr = Field(min_length=32)
    JWT_ACCESS_TTL_S: int = Field(default=900, gt=0)
    REFRESH_TTL_DAYS: int = Field(default=30, gt=0)
    # Re-presenting a just-rotated refresh token within this window is treated as a client race
    # (401 token_invalid, family kept). After it, the token is considered stolen.
    REFRESH_REUSE_GRACE_S: int = Field(default=30, ge=0)
    # Max parallel Argon2 hash/verify operations (each uses ~64 MiB).
    ARGON2_MAX_CONCURRENCY: int = Field(default=3, gt=0)
    MAX_REQUEST_BODY_BYTES: int = Field(default=64 * 1024, gt=0)

    # Admin and e-mail codes (docs/api/admin.md, docs/api/auth.md). Admin-issued reset codes
    # are the fallback when e-mail is unavailable.
    PASSWORD_RESET_TTL_H: int = Field(default=24, gt=0)
    PASSWORD_RESET_RATE_LIMIT: int = Field(default=5, gt=0)
    PASSWORD_RESET_RATE_WINDOW_S: int = Field(default=3600, gt=0)
    WORKER_ONLINE_WINDOW_S: int = Field(default=60, gt=0)
    # Per-admin request budget on /v1/admin/*; user disable/enable has its own tighter bucket.
    ADMIN_RATE_LIMIT: int = Field(default=120, gt=0)
    ADMIN_RATE_WINDOW_S: int = Field(default=60, gt=0)
    ADMIN_STATUS_CHANGE_RATE_LIMIT: int = Field(default=20, gt=0)
    # Disable/enable wait this long for row locks before answering 503 (retry later).
    ADMIN_LOCK_TIMEOUT_MS: int = Field(default=5000, gt=0)
    EMAIL_CODE_TTL_MIN: int = Field(default=15, gt=0)
    EMAIL_CODE_MAX_ATTEMPTS: int = Field(default=5, gt=0)
    EMAIL_CODE_RESEND_COOLDOWN_S: int = Field(default=60, ge=0)
    # Server-side secret (env only) mixed into code hashes; required in prod, must differ from
    # JWT_SECRET. Rotating it invalidates every outstanding code (users request a new one);
    # an EMAIL_CODE_PEPPER_PREVIOUS fallback can be added later if that is not acceptable.
    EMAIL_CODE_PEPPER: SecretStr = SecretStr("")

    # Outgoing mail. With MAIL_ENABLED=false (dev default) messages go to a log-only sink.
    MAIL_ENABLED: bool = False
    MAIL_FROM: str = "VYTA <no-reply@localhost>"
    SMTP_HOST: str = ""
    SMTP_PORT: int = Field(default=587, gt=0, le=65535)
    SMTP_USERNAME: str = ""
    SMTP_PASSWORD: SecretStr = SecretStr("")
    # Certificates are always verified. "none" (plain SMTP, for the local Mailpit catcher only)
    # is accepted exclusively when ENV=dev.
    SMTP_TLS_MODE: Literal["starttls", "implicit", "none"] = "starttls"
    SMTP_TIMEOUT_S: float = Field(default=10.0, gt=0)

    # E-mail code flows (docs/api/auth.md). Per-address caps are persisted (email_codes rows);
    # the per-IP / per-user buckets are in-memory like the login limits.
    EMAIL_CODE_DAILY_CAP: int = Field(default=10, gt=0)
    # WRONG guesses (correct ones never count) summed over an address's codes of one purpose in
    # 24 h; reaching the cap locks verification of that purpose and address for
    # EMAIL_CODE_FAIL_LOCK_S after the last wrong guess. The daily cap is per purpose as well.
    EMAIL_CODE_FAIL_CAP: int = Field(default=20, gt=0)
    EMAIL_CODE_FAIL_LOCK_S: int = Field(default=3600, gt=0)
    EMAIL_TOKEN_TTL_MIN: int = Field(default=10, gt=0)
    CODE_START_IP_RATE_LIMIT: int = Field(default=10, gt=0)
    CODE_START_EMAIL_RATE_LIMIT: int = Field(default=5, gt=0)
    CODE_START_RATE_WINDOW_S: int = Field(default=3600, gt=0)
    CODE_VERIFY_IP_RATE_LIMIT: int = Field(default=30, gt=0)
    CODE_VERIFY_EMAIL_RATE_LIMIT: int = Field(default=10, gt=0)
    CODE_VERIFY_RATE_WINDOW_S: int = Field(default=15 * 60, gt=0)
    # Signed-in password change: per user (start asks for the current password -> Argon2).
    ME_PASSWORD_RATE_LIMIT: int = Field(default=5, gt=0)
    ME_PASSWORD_RATE_WINDOW_S: int = Field(default=15 * 60, gt=0)

    DB_POOL_SIZE: int = Field(default=5, gt=0)
    DB_MAX_OVERFLOW: int = Field(default=5, ge=0)
    DB_POOL_TIMEOUT_S: float = Field(default=10.0, gt=0)

    # Rate limits (in-memory, per process; see app/core/ratelimit.py).
    LOGIN_IP_RATE_LIMIT: int = Field(default=30, gt=0)
    LOGIN_IP_RATE_WINDOW_S: int = Field(default=15 * 60, gt=0)
    LOGIN_RATE_LIMIT: int = Field(default=10, gt=0)
    LOGIN_RATE_WINDOW_S: int = Field(default=15 * 60, gt=0)
    REGISTER_RATE_LIMIT: int = Field(default=5, gt=0)
    REGISTER_RATE_WINDOW_S: int = Field(default=3600, gt=0)

    # Sync (docs/architecture.md section 6). Limits are mirrored by the client where noted.
    SYNC_MAX_PUSH_OPS: int = Field(default=100, gt=0)
    SYNC_MAX_OP_PAYLOAD_BYTES: int = Field(default=8192, gt=0)
    SYNC_PUSH_MAX_BODY_BYTES: int = Field(default=262_144, gt=0)
    SYNC_PULL_DEFAULT_LIMIT: int = Field(default=200, gt=0)
    SYNC_PULL_MAX_LIMIT: int = Field(default=500, gt=0)
    # Client clocks further ahead than this are clamped to server time (ADR-0004).
    SYNC_CLOCK_SKEW_TOLERANCE_MS: int = Field(default=5 * 60_000, ge=0)
    # A push holds the user's counter lock for the whole batch: bound waiting and run time so a
    # stuck writer cannot pin pool connections (lock timeout -> 503 retryable).
    SYNC_LOCK_TIMEOUT_MS: int = Field(default=5000, gt=0)
    SYNC_STATEMENT_TIMEOUT_MS: int = Field(default=15_000, gt=0)
    SYNC_RETRY_AFTER_S: int = Field(default=2, gt=0)
    # Rate limits are in-memory and per process (see app/core/ratelimit.py).
    SYNC_PUSH_RATE_LIMIT: int = Field(default=60, gt=0)
    SYNC_PUSH_RATE_WINDOW_S: int = Field(default=60, gt=0)
    SYNC_PULL_RATE_LIMIT: int = Field(default=120, gt=0)
    SYNC_PULL_RATE_WINDOW_S: int = Field(default=60, gt=0)

    # Data lifecycle: export, account deletion, retention, backups.
    EXPORT_RATE_LIMIT: int = Field(default=5, gt=0)
    EXPORT_RATE_WINDOW_S: int = Field(default=3600, gt=0)
    ACCOUNT_DELETE_RATE_LIMIT: int = Field(default=5, gt=0)
    ACCOUNT_DELETE_RATE_WINDOW_S: int = Field(default=900, gt=0)
    EXPORT_STATEMENT_TIMEOUT_MS: int = Field(default=30_000, gt=0)
    # A slow or stalled client must not keep the export snapshot (and its connection) open: the
    # transaction is aborted after this idle time, and the whole stream after the deadline.
    EXPORT_IDLE_TX_TIMEOUT_MS: int = Field(default=60_000, gt=0)
    EXPORT_MAX_DURATION_S: int = Field(default=600, gt=0)

    # Catalog and Open Food Facts (docs/adr/0010-catalog-open-food-facts.md). The server is the
    # only caller of OFF; clients never talk to it. OFF asks for an identifying User-Agent:
    # "VYTA/<version> (<contact>)". The contact comes from the environment, never from code.
    OFF_ENABLED: bool = True
    OFF_BASE_URL: str = "https://world.openfoodfacts.org"
    OFF_USER_AGENT: str = ""
    OFF_CONNECT_TIMEOUT_S: float = Field(default=2.0, gt=0)
    OFF_TOTAL_TIMEOUT_S: float = Field(default=5.0, gt=0)
    OFF_MAX_RESPONSE_BYTES: int = Field(default=1024 * 1024, gt=0)
    # Global (all users) request budget towards OFF. Our recollection of OFF's published read
    # limit is ~100 product requests/minute; it was not re-verified (see ADR-0010), so we stay
    # well below it and the value is configurable.
    OFF_GLOBAL_RATE_LIMIT: int = Field(default=60, gt=0)
    OFF_GLOBAL_RATE_WINDOW_S: int = Field(default=60, gt=0)
    OFF_CIRCUIT_FAILURES: int = Field(default=5, gt=0)
    OFF_CIRCUIT_OPEN_S: int = Field(default=60, gt=0)
    # Per-user budget of lookups that really reach OFF (cache hits are free): a single user
    # cannot spend the global budget by scanning random codes.
    OFF_USER_RATE_LIMIT: int = Field(default=10, gt=0)
    OFF_USER_RATE_WINDOW_S: int = Field(default=60, gt=0)
    OFF_USER_DAILY_LIMIT: int = Field(default=200, gt=0)
    CATALOG_NOT_FOUND_TTL_H: int = Field(default=168, gt=0)
    CATALOG_REFRESH_DAYS: int = Field(default=30, gt=0)
    CATALOG_IDS_MAX: int = Field(default=100, gt=0)
    CATALOG_BARCODE_RATE_LIMIT: int = Field(default=60, gt=0)
    CATALOG_BARCODE_RATE_WINDOW_S: int = Field(default=60, gt=0)
    CATALOG_IDS_RATE_LIMIT: int = Field(default=30, gt=0)
    CATALOG_IDS_RATE_WINDOW_S: int = Field(default=60, gt=0)
    CATALOG_SEARCH_RATE_LIMIT: int = Field(default=60, gt=0)
    CATALOG_SEARCH_RATE_WINDOW_S: int = Field(default=60, gt=0)

    # Only enable behind a trusted reverse proxy (cloudflared) that sets CF-Connecting-IP and is
    # the sole way to reach the app. Otherwise clients could spoof the header to dodge limits.
    TRUST_PROXY_HEADERS: bool = False

    @model_validator(mode="after")
    def _require_off_user_agent_in_prod(self) -> "Settings":
        if self.ENV == "prod" and self.OFF_ENABLED:
            if not self.OFF_USER_AGENT.strip():
                raise ValueError("OFF_USER_AGENT is required in prod when OFF_ENABLED")
            if not self.OFF_BASE_URL.lower().startswith("https://"):
                raise ValueError("OFF_BASE_URL must use https in prod")
        return self

    @model_validator(mode="after")
    def _require_pepper_when_mail_enabled(self) -> "Settings":
        # Codes are only mailed with a stable pepper; without one a restart would silently
        # invalidate every outstanding code.
        if self.MAIL_ENABLED and not self.EMAIL_CODE_PEPPER.get_secret_value():
            raise ValueError("EMAIL_CODE_PEPPER is required when MAIL_ENABLED=true")
        return self

    @model_validator(mode="after")
    def _plain_smtp_only_in_dev(self) -> "Settings":
        if self.SMTP_TLS_MODE == "none" and self.ENV != "dev":
            raise ValueError('SMTP_TLS_MODE="none" is allowed only with ENV=dev')
        return self

    @model_validator(mode="after")
    def _require_mail_secrets_in_prod(self) -> "Settings":
        if self.ENV == "prod":
            if len(self.EMAIL_CODE_PEPPER.get_secret_value()) < MIN_PEPPER_LENGTH:
                raise ValueError(f"EMAIL_CODE_PEPPER must be at least {MIN_PEPPER_LENGTH} chars")
            if self.EMAIL_CODE_PEPPER.get_secret_value() == self.JWT_SECRET.get_secret_value():
                raise ValueError("EMAIL_CODE_PEPPER must differ from JWT_SECRET")
            # The log-only sink would drop codes silently; without mail the fallback is
            # admin-issued codes, which needs no mail setting at all but an explicit decision.
            if not self.MAIL_ENABLED:
                raise ValueError("MAIL_ENABLED must be true in prod")
            if not self.SMTP_HOST.strip():
                raise ValueError("SMTP_HOST is required in prod")
        return self


@lru_cache
def get_database_settings() -> DatabaseSettings:
    return DatabaseSettings()


@lru_cache
def get_settings() -> Settings:
    return Settings()  # JWT_SECRET comes from the environment


@lru_cache
def get_job_settings() -> JobSettings:
    return JobSettings()
