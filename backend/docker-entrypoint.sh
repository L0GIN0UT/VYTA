#!/bin/sh
set -eu

alembic upgrade head
# No access log: request lines carry full paths and queries (barcodes, search text); the app logs
# what it needs itself (structured, with a request id, without user data next to codes).
exec uvicorn app.main:create_app --factory --host 0.0.0.0 --port 8000 --no-access-log "$@"
