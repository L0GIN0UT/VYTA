#!/usr/bin/env bash
# Puts the database that restore.sh set aside (<db>_pre_restore_<stamp>) back in service. The
# bad restored database is kept as <db>_failed_<stamp> (drop it when no longer needed). Because
# the old database is older than the epoch bump, deletions and session revokes made since, those
# post-restore steps are run again on it.
# Run on the host from infra/:   backup/rollback-restore.sh <db>_pre_restore_<stamp> --yes
set -Eeuo pipefail

previous="${1:-}"
confirm="${2:-}"
if [[ ! "$previous" =~ ^[A-Za-z0-9_]+_pre_restore_[0-9]{8}T[0-9]{6}Z$ ]] || [ "$confirm" != "--yes" ]; then
  echo "usage: backup/rollback-restore.sh <db>_pre_restore_<YYYYMMDDTHHMMSSZ> --yes" >&2
  exit 2
fi
compose=(docker compose -f docker-compose.yml)
stamp=$(date -u +%Y%m%dT%H%M%SZ)
step="0/5 preparing"
trap 'echo "FAILED at step $step. See docs/ops/backup-restore.md." >&2' ERR

db_user="$("${compose[@]}" exec -T postgres printenv POSTGRES_USER)"
db="$("${compose[@]}" exec -T postgres printenv POSTGRES_DB)"
if [[ "$previous" != "${db}_pre_restore_"* ]]; then
  echo "$previous does not belong to database $db" >&2
  exit 2
fi
failed="${db}_failed_${stamp}"
admin_psql() {
  "${compose[@]}" exec -T postgres psql -v ON_ERROR_STOP=1 -U "$db_user" -d postgres -At "$@"
}
run_backend() { "${compose[@]}" run --rm --no-deps --entrypoint "$1" backend "${@:2}"; }

step="1/5 stopping the application and the backup service"
echo "$step"
"${compose[@]}" stop backend maintenance backup

step="2/5 swapping the databases back"
echo "$step"
admin_psql -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('$db', '$previous') AND pid <> pg_backend_pid()" >/dev/null
admin_psql -c "BEGIN; ALTER DATABASE \"$db\" RENAME TO \"$failed\"; ALTER DATABASE \"$previous\" RENAME TO \"$db\"; COMMIT;"

step="3/5 bumping the sync epoch (clients that synced with the restored copy re-pull)"
echo "$step"
run_backend python -m app.cli bump-sync-epoch

step="4/5 re-applying account deletions and revoking all sessions"
echo "$step"
run_backend python -m app.cli reapply-deletions --ledger /var/lib/vyta/ledger/ledger.jsonl
run_backend python -m app.cli revoke-all-sessions

step="5/5 starting the application"
echo "$step"
"${compose[@]}" up -d backend maintenance backup
echo "Done. The restored database that was rolled back is kept as $failed; drop it when no longer needed."
