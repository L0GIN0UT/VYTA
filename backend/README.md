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

## Run with Docker Compose

```sh
cd infra
cp .env.example .env        # then set POSTGRES_PASSWORD and JWT_SECRET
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
