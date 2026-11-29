FROM python:3.12-slim

COPY --from=ghcr.io/astral-sh/uv:latest /uv /usr/local/bin/uv

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    PYTHONUNBUFFERED=1

WORKDIR /app
COPY pyproject.toml uv.lock ./
RUN uv sync --locked --no-dev

COPY worker ./worker
COPY bench ./bench

RUN useradd --system --uid 10001 --no-create-home worker
USER worker

ENV PATH="/app/.venv/bin:$PATH"
CMD ["python", "-m", "worker.main"]
