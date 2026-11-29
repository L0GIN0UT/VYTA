#!/usr/bin/env bash
# Creates the read-only role used by the `backup` service. Runs once on a fresh data directory
# (docker-entrypoint-initdb.d); for an existing database run it by hand, it is idempotent:
#   docker compose exec postgres bash /docker-entrypoint-initdb.d/10-backup-role.sh
set -euo pipefail

if [ -n "${BACKUP_DB_PASSWORD_FILE:-}" ]; then
  BACKUP_DB_PASSWORD="$(cat "$BACKUP_DB_PASSWORD_FILE")"
fi
: "${BACKUP_DB_PASSWORD:?set BACKUP_DB_PASSWORD in infra/.env}"

psql -v ON_ERROR_STOP=1 -v pw="$BACKUP_DB_PASSWORD" \
  --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'SQL'
SELECT format('CREATE ROLE vyta_backup LOGIN PASSWORD %L', :'pw')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'vyta_backup') \gexec
SELECT format('ALTER ROLE vyta_backup PASSWORD %L', :'pw') \gexec
-- Read-only on every table and sequence (including future ones); nothing else.
GRANT pg_read_all_data TO vyta_backup;
ALTER ROLE vyta_backup SET default_transaction_read_only = on;
SQL
