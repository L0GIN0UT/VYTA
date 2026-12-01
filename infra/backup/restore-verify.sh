#!/usr/bin/env bash
# Proves a backup is restorable: checksum, restore into a throwaway cluster (unix socket only,
# tmpfs), then sanity checks. Usage: restore-verify.sh [dump-file]  (default: newest backup).
# Runs as the unprivileged postgres user (initdb refuses root).
set -Eeuo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

dump="${1:-$(newest_dump)}"
started=$(now)
stage=init
work=""

# psql/pg_restore against the throwaway cluster, never against the live database.
local_psql() { PGHOST="$work" PGUSER=postgres PGPASSWORD="" psql --no-psqlrc -v ON_ERROR_STOP=1 -At "$@"; }

cleanup() {
  if [ -n "$work" ]; then
    pg_ctl -D "$work/data" -m immediate -s stop >/dev/null 2>&1 || true
    rm -rf "$work"
    work=""
  fi
}
on_error() {
  terminate_child
  cleanup
  record restore_verify error "$started" "$(now)" "$stage"
  log "restore verification failed at stage $stage"
}
on_term() {
  stage="terminated_at_$stage"
  trap - ERR
  on_error
  exit 143
}
trap on_error ERR
trap on_term TERM INT
trap cleanup EXIT

prepare_dirs
[ -n "$dump" ] || { stage=no_backup; false; }
record restore_verify running "$started" "$started"

stage=checksum
pushd "$(dirname "$dump")" >/dev/null
sha256sum --check --status "$(basename "${dump%.dump}").sha256"
popd >/dev/null

stage=initdb
work=$(mktemp -d "${VERIFY_TMPDIR:-/verify}/restore.XXXXXX")
initdb -D "$work/data" -U postgres --auth=trust --no-sync >/dev/null
pg_ctl -D "$work/data" -w -s -l "$work/pg.log" \
  -o "-c listen_addresses= -c unix_socket_directories=$work -c fsync=off -c full_page_writes=off -c max_connections=10" \
  start

stage=restore
local_psql -d postgres -c 'CREATE DATABASE verify' >/dev/null
PGHOST="$work" PGUSER=postgres PGPASSWORD="" run_bg pg_restore --exit-on-error \
  --no-owner --no-privileges --dbname=verify "$dump"

meta="${dump%.dump}.meta"

stage=check_schema_version
restored=$(local_psql -d verify -c 'SELECT version_num FROM alembic_version')
[ -f "$meta" ]
expected=$(sed -n 's/^alembic_version=//p' "$meta")
[ "$restored" = "$expected" ]

stage=check_row_counts
# The counts in .meta were taken in the same snapshot as the dump: they must match exactly.
for table in "${CORE_TABLES[@]}"; do
  want=$(sed -n "s/^rows\\.$table=//p" "$meta")
  have=$(local_psql -d verify -c "SELECT count(*) FROM $table")
  [ -n "$want" ]
  [ "$have" = "$want" ]
done

stage=check_server_state
[ "$(local_psql -d verify -c 'SELECT count(*) FROM server_state')" = 1 ]

stage=check_sync_invariant
# A user's counter must never be behind a row that was handed out with a higher server_seq.
violations=$(local_psql -d verify -c "
  SELECT count(*) FROM (
    SELECT user_id, max(server_seq) AS top FROM (
      SELECT user_id, server_seq FROM diary_entries
      UNION ALL SELECT user_id, server_seq FROM diary_days
      UNION ALL SELECT user_id, server_seq FROM water_entries
      UNION ALL SELECT user_id, server_seq FROM weight_entries
      UNION ALL SELECT user_id, server_seq FROM meal_slots
      UNION ALL SELECT user_id, server_seq FROM favorites
      UNION ALL SELECT user_id, server_seq FROM recipes
      UNION ALL SELECT user_id, server_seq FROM recipe_items
      UNION ALL SELECT created_by, server_seq FROM foods WHERE created_by IS NOT NULL AND server_seq IS NOT NULL
      UNION ALL SELECT owner_id, server_seq FROM food_units WHERE owner_id IS NOT NULL AND server_seq IS NOT NULL
    ) rows GROUP BY user_id
  ) seen LEFT JOIN user_sync_state s ON s.user_id = seen.user_id
  WHERE s.last_seq IS NULL OR s.last_seq < seen.top")
[ "$violations" = 0 ]

stage=finished
cleanup
record restore_verify ok "$started" "$(now)"
log "restore verification ok"
