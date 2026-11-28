# ml-worker

Photo -> components + estimated grams, via a **self-hosted** OpenAI-compatible VLM server
(vLLM, llama.cpp server, Ollama). Calories are never produced by the model; they are
computed from the food database. Hosted third-party APIs must not be configured.

Status: skeleton. Job claiming against the backend is not implemented.

## Setup

    uv sync

Configuration via environment variables or `.env`: `VLM_BASE_URL`, `VLM_MODEL`,
`VLM_TIMEOUT_S`, `VLM_API_KEY` (optional), `VLM_USE_JSON_SCHEMA`, `MAX_IMAGE_SIDE_PX`,
`PROMPT_VERSION`.

## Manual run against a local server

    uv run python -m worker.main --once --image path/to/dish.jpg

## Checks

    uv run ruff check . && uv run ruff format --check . && uv run mypy worker bench && uv run pytest -q

Layout: `worker/` (config, client, schemas, parsing, image, prompts), `bench/` (benchmark
harness, see `bench/README.md`), `tests/`.
