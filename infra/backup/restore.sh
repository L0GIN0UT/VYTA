#!/usr/bin/env bash
# Restores the production database from a verified backup into a FRESH database, prepares it
# (migrations, sync epoch, deletion replay, session revoke) and only then swaps it in. The
# previous database is kept as <db>_pre_restore_<stamp> for rollback; nothing is destroyed.
# Run on the host from infra/:   backup/restore.sh /backups/vyta-<stamp>.dump --yes
# Steps, failure states and resume instructions: docs/ops/backup-restore.md.
set -Eeuo pipefail

dump="${1:-}"
confirm="${2:-}"
if [[ ! "$dump" =~ ^/backups/vyta-[0-9]{8}T[0-9]{6}Z\.dump$ ]] || [ "$confirm" != "--yes" ]; then
  echo "usage: backup/restore.sh /backups/vyta-<YYYYMMDDTHHMMSSZ>.dump --yes" >&2
  exit 2
fi
compose=(docker compose -f docker-compose.yml)
stem="${dump%.dump}"
stamp=$(date -u +%Y%m%dT%H%M%SZ)
step="0/8 preparing"
swapped=0

on_failure() {
  echo >&2
  echo "FAILED at step $step." >&2
  if [ "$swapped" = 1 ]; then
    echo "The new database is already in place; start the services: docker compose up -d backend maintenance backup" >&2
  else
    echo "The live database was NOT changed. The application and backup services are stopped." >&2
    echo "Fix the cause and re-run this script (it recreates the fresh database), or abandon the" >&2
    echo "restore with: docker compose up -d backend maintenance backup" >&2
  fi
}
trap on_failure ERR

db_user="$("${compose[@]}" exec -T postgres printenv POSTGRES_USER)"
db="$("${compose[@]}" exec -T postgres printenv POSTGRES_DB)"
fresh="${db}_restore"
previous="${db}_pre_restore_${stamp}"
admin_psql() {
  "${compose[@]}" exec -T postgres psql -v ON_ERROR_STOP=1 -U "$db_user" -d postgres -At "$@"
}
run_backend() { "${compose[@]}" run --rm --no-deps "${env_args[@]}" --entrypoint "$1" backend "${@:2}"; }

step="1/8 verifying the backup"
echo "$step"
"${compose[@]}" run --rm --no-deps -T --entrypoint bash backup -c \
  "cd /backups && sha256sum --check --status '$(basename "$stem").sha256'"

step="2/8 stopping the application and the backup service"
echo "$step"
"${compose[@]}" stop backend maintenance backup

step="3/8 restoring into the fresh database $fresh"
echo "$step"
admin_psql -c "DROP DATABASE IF EXISTS \"$fresh\"" -c "CREATE DATABASE \"$fresh\""
"${compose[@]}" run --rm --no-deps -T --entrypoint cat backup "$dump" |
  "${compose[@]}" exec -T postgres pg_restore --no-owner --no-privileges --exit-on-error \
    -U "$db_user" -d "$fresh"

# The helper commands below act on the fresh database, not on the live one.
base_url="$("${compose[@]}" run --rm --no-deps -T --entrypoint printenv backend DATABASE_URL | tr -d '\r')"
# The URL holds the DB password: pass it through the environment, never as an argument.
export DATABASE_URL="${base_url%/*}/$fresh"
env_args=(-e DATABASE_URL)

step="4/8 migrating the restored copy to the current schema"
echo "$step"
run_backend alembic upgrade head

step="5/8 bumping the sync epoch (clients re-pull from scratch)"
echo "$step"
run_backend python -m app.cli bump-sync-epoch

step="6/8 re-applying account deletions made after the backup"
echo "$step"
run_backend python -m app.cli reapply-deletions --ledger /var/lib/vyta/ledger/ledger.jsonl

step="7/8 revoking all sessions (everyone logs in again)"
echo "$step"
run_backend python -m app.cli revoke-all-sessions

step="8/8 swapping the databases and starting the application"
echo "$step"
# Only this script should be connected (the application services are stopped); a stray
# connection can make the rename fail, so terminate and retry a few times.
for attempt in 1 2 3; do
  admin_psql -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('$db', '$fresh') AND pid <> pg_backend_pid()" >/dev/null
  if admin_psql -c "BEGIN; ALTER DATABASE \"$db\" RENAME TO \"$previous\"; ALTER DATABASE \"$fresh\" RENAME TO \"$db\"; COMMIT;"; then
    swapped=1
    break
  fi
  echo "rename attempt $attempt failed, retrying" >&2
  sleep 2
done
[ "$swapped" = 1 ]
unset DATABASE_URL
"${compose[@]}" up -d backend maintenance backup

echo "Done. The previous database is kept as $previous."
echo "Check: curl -fsS http://127.0.0.1:8000/ready"
echo "Rollback (also re-applies deletions and revokes sessions): backup/rollback-restore.sh $previous --yes"
echo "PRIVACY: it still holds data of accounts deleted since; drop it within 24 hours:"
echo "  docker compose exec postgres psql -U $db_user -d postgres -c 'DROP DATABASE \"$previous\"'"
