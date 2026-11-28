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

## Run with Docker Compose

```sh
cd infra
cp .env.example .env        # then set POSTGRES_PASSWORD
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d --build
curl localhost:8000/ready
docker compose -f docker-compose.yml -f docker-compose.dev.yml down -v
```

The backend container runs `alembic upgrade head` before starting uvicorn. The dev override
additionally publishes Postgres on `127.0.0.1:5432`.

## Tests and checks

```sh
cd backend
uv run ruff check . && uv run ruff format --check . && uv run mypy app && uv run pytest -q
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
