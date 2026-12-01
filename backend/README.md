# VYTA backend

FastAPI + SQLAlchemy 2 (async) + asyncpg + Alembic. Python 3.12, managed with [uv](https://docs.astral.sh/uv/).

## Run locally (uv)

Needs a PostgreSQL 17 reachable via `DATABASE_URL` (default
`postgresql+asyncpg://vyta:vyta@localhost:5432/vyta`; see `app/core/config.py`).

```sh
cd backend
uv sync
uv run alembic upgrade head
uv run uvicorn app.main:create_app --factory --reload
```

- `GET /health` - process is alive (no DB).
- `GET /ready` - DB reachable and Alembic at head; 503 with a reason otherwise.

## Auth configuration

| Env var | Default | Notes |
|---|---|---|
| `JWT_SECRET` | required | HS256 key, min 32 chars. `python -c "import secrets; print(secrets.token_urlsafe(48))"` |
| `JWT_ACCESS_TTL_S` | `900` | access token lifetime |
| `REFRESH_TTL_DAYS` | `30` | refresh token lifetime |
| `REFRESH_REUSE_GRACE_S` | `30` | replay of a just-rotated refresh token inside this window is refused without revoking the family |
| `ARGON2_MAX_CONCURRENCY` | `3` | max parallel Argon2 operations |
| `LOGIN_IP_RATE_LIMIT` / `LOGIN_IP_RATE_WINDOW_S` | `30` / `900` | per IP, checked first |
| `LOGIN_RATE_LIMIT` / `LOGIN_RATE_WINDOW_S` | `10` / `900` | per IP + e-mail |
| `REGISTER_RATE_LIMIT` / `REGISTER_RATE_WINDOW_S` | `5` / `3600` | per IP |
| `TRUST_PROXY_HEADERS` | `false` | trust `CF-Connecting-IP` for the IP (only behind cloudflared) |

API contract: `docs/api/auth.md`. Rate limiting is in-memory (per process).

## E-mail codes and mail

Registration, forgot-password and password change use e-mailed 6-digit codes.

| Env var | Default | Notes |
|---|---|---|
| `EMAIL_CODE_PEPPER` | empty | HMAC key for codes; required (>= 32 chars, different from `JWT_SECRET`) when `ENV=prod`, and whenever `MAIL_ENABLED=true`. Rotating it invalidates outstanding codes. Empty in dev: a per-process key and a startup warning |
| `MAIL_ENABLED` | `false` | `false` = log-only sink (metadata, never the code); `true` = SMTP |
| `MAIL_FROM` | `VYTA <no-reply@localhost>` | sender address |
| `SMTP_HOST` / `SMTP_PORT` | empty / `587` | required in prod |
| `SMTP_USERNAME` / `SMTP_PASSWORD` | empty | secrets: env only |
| `SMTP_TLS_MODE` | `starttls` | `starttls` or `implicit`; certificates are always verified. `none` (plain SMTP for Mailpit) is accepted only with `ENV=dev` |
| `SMTP_TIMEOUT_S` | `10` | per message |
| `EMAIL_CODE_TTL_MIN` / `EMAIL_CODE_MAX_ATTEMPTS` / `EMAIL_CODE_RESEND_COOLDOWN_S` | `15` / `5` / `60` | code lifetime, wrong guesses per code, resend pause |
| `EMAIL_CODE_DAILY_CAP` | `10` | codes per address and purpose per 24 h |
| `EMAIL_CODE_FAIL_CAP` / `EMAIL_CODE_FAIL_LOCK_S` | `20` / `3600` | wrong guesses per address and purpose per 24 h, then verification is refused for this long |
| `EMAIL_TOKEN_TTL_MIN` | `10` | registration / reset token lifetime |
| `CODE_START_IP_RATE_LIMIT` / `CODE_START_EMAIL_RATE_LIMIT` / `CODE_START_RATE_WINDOW_S` | `10` / `5` / `3600` | forgot per IP; silent per-address bucket for start and forgot (register start also uses `REGISTER_RATE_LIMIT`) |
| `CODE_VERIFY_IP_RATE_LIMIT` / `CODE_VERIFY_EMAIL_RATE_LIMIT` / `CODE_VERIFY_RATE_WINDOW_S` | `30` / `10` / `900` | verify and token redemption |
| `ME_PASSWORD_RATE_LIMIT` / `ME_PASSWORD_RATE_WINDOW_S` | `5` / `900` | `/v1/me/password/*`, per user, separate buckets for start and complete |
| `PASSWORD_RESET_RATE_LIMIT` / `PASSWORD_RESET_RATE_WINDOW_S` / `PASSWORD_RESET_TTL_H` | `5` / `3600` / `24` | admin fallback code: per admin, and its lifetime |

### Viewing mail in development

```sh
cd infra
docker compose --profile dev up -d mailpit
# backend env (infra/.env): ENV=dev MAIL_ENABLED=true EMAIL_CODE_PEPPER=<32+ chars>
#   SMTP_HOST=mailpit SMTP_PORT=1025 SMTP_TLS_MODE=none
```

Mailpit's web UI is on http://127.0.0.1:8025 (loopback only). Without Mailpit set
`MAIL_ENABLED=false`: the log sink shows that a mail was produced but never its content; use the
admin fallback (`POST /v1/admin/users/{id}/password-reset`) to get a code in that mode.

## Catalog and Open Food Facts configuration

| Env var | Default | Notes |
|---|---|---|
| `OFF_ENABLED` | `true` | `false`: never call Open Food Facts (unknown codes are just not found) |
| `OFF_BASE_URL` | `https://world.openfoodfacts.org` | must be https when `ENV=prod` |
| `OFF_USER_AGENT` | empty | `VYTA/<version> (<contact>)`; required when `ENV=prod` and OFF is enabled; the contact comes from the environment, never from code |
| `OFF_CONNECT_TIMEOUT_S` / `OFF_TOTAL_TIMEOUT_S` | `2` / `5` | |
| `OFF_MAX_RESPONSE_BYTES` | `1048576` | larger responses count as a failure |
| `OFF_GLOBAL_RATE_LIMIT` / `OFF_GLOBAL_RATE_WINDOW_S` | `60` / `60` | all users together; OFF's own limits were not re-verified |
| `OFF_CIRCUIT_FAILURES` / `OFF_CIRCUIT_OPEN_S` | `5` / `60` | circuit breaker (one trial request after the pause) |
| `OFF_USER_RATE_LIMIT` / `OFF_USER_RATE_WINDOW_S` / `OFF_USER_DAILY_LIMIT` | `10` / `60` / `200` | per user, counts only lookups that reach OFF |
| `CATALOG_NOT_FOUND_TTL_H` / `CATALOG_REFRESH_DAYS` | `168` / `30` | negative cache and refresh age |
| `CATALOG_IDS_MAX` | `100` | ids per `GET /v1/foods?ids=` |
| `CATALOG_BARCODE_RATE_LIMIT` / `CATALOG_IDS_RATE_LIMIT` / `CATALOG_SEARCH_RATE_LIMIT` | `60` / `30` / `60` per `*_WINDOW_S` (60) | per user |

API contract: `docs/api/catalog.md`. Tests never call the real service (`httpx.MockTransport`).

### First administrator

```sh
cd backend
uv run python -m app.cli create-admin --email you@example.com   # prompts for the password
VYTA_ADMIN_PASSWORD=... uv run python -m app.cli create-admin --email you@example.com
# in Docker: docker compose exec backend python -m app.cli create-admin --email you@example.com
```

Then log in, and create invites via `POST /v1/admin/invites`.

### Seeding the catalog

Generic foods ("Базовые продукты", USDA SR Legacy), Russian store products (Open Food Facts) and OFF medians of Russian staples absent from USDA (творог, кефир, бородинский хлеб; ODbL); see `docs/ops/catalog-seed.md`. All three commands are idempotent.

```sh
uv run python -m app.cli import-generic --source usda --file FoodData_Central_sr_legacy_food_csv_2018-04.zip
uv run python -m app.cli import-off --file en.openfoodfacts.org.products.csv.gz --dry-run   # count only
uv run python -m app.cli import-staples --file en.openfoodfacts.org.products.csv.gz --dry-run   # medians only
```

## Run with Docker Compose

```sh
cd infra
cp .env.example .env        # then set ENV, POSTGRES_PASSWORD and JWT_SECRET (ENV is required)
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build
curl localhost:8000/ready
docker compose -f docker-compose.yml -f docker-compose.dev.yml down -v
```

The backend container runs `alembic upgrade head` before starting uvicorn. The dev override
additionally publishes Postgres on `127.0.0.1:5432`.

## Tests and checks

```sh
cd backend
uv run ruff check . && uv run ruff format --check . && uv run mypy && uv run pytest -q
```

DB tests use `TEST_DATABASE_URL` if set (for example
`postgresql://user:pass@localhost:5432/test`; the database is wiped between tests). Otherwise a
throwaway Postgres is started with testcontainers, which requires a running Docker engine; if
neither is available the DB tests are skipped with a reason.

## Migrations

```sh
uv run alembic revision --autogenerate -m "describe change"   # then review by hand
uv run alembic upgrade head
```
