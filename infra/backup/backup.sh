#!/usr/bin/env bash
# One verified backup: pg_dump -> full archive read -> checksum -> atomic publish -> retention.
# A backup exists only once its .sha256 file does (it is renamed into place last).
# The dump and the row counts in .meta come from ONE exported snapshot, so a restore check can
# compare them exactly even while the application keeps writing.
set -Eeuo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

started=$(now)
stage=init
stamp=$(date -u +%Y%m%dT%H%M%SZ)
base="$BACKUP_DIR/vyta-$stamp"
psql_pid=""
snapshot=""
line=""

on_error() {
  terminate_child
  if [ -n "$psql_pid" ]; then kill "$psql_pid" 2>/dev/null || true; fi
  rm -f "$base".*.partial
  record backup error "$started" "$(now)" "$stage"
  log "backup failed at stage $stage"
}
on_term() {
  stage="terminated_at_$stage"
  trap - ERR
  on_error
  exit 143
}
trap on_error ERR
trap on_term TERM INT

prepare_dirs
record backup running "$started" "$started"

stage=snapshot
# One long-lived psql holds the snapshot open while pg_dump and the counts read from it.
coproc PSQL { psql --no-psqlrc -At -q -v ON_ERROR_STOP=1; }
# Copy right away: bash clears the coproc variables when the process exits.
# shellcheck disable=SC2153  # PSQL_PID is set by the coproc above
psql_pid=$PSQL_PID
psql_in=${PSQL[1]}
psql_out=${PSQL[0]}
psql_send() { printf '%s\n' "$1" >&"$psql_in"; }
# A hung psql must not hang the backup forever.
psql_read() { read -r -t 60 "$1" <&"$psql_out"; }
psql_send "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;"
psql_send "SELECT pg_export_snapshot();"
psql_read snapshot

stage=dump
run_bg pg_dump --format=custom --compress=6 --no-owner --no-privileges --snapshot="$snapshot" \
  --file="$base.dump.partial"

stage=meta
{
  echo "created_at=$started"
  psql_send "SELECT 'alembic_version=' || version_num FROM alembic_version;"
  psql_read line
  echo "$line"
  for table in "${CORE_TABLES[@]}"; do
    psql_send "SELECT 'rows.$table=' || count(*) FROM $table;"
    psql_read line
    echo "$line"
  done
} >"$base.meta.partial"
psql_send "COMMIT;"
psql_send '\q'
wait "$psql_pid"
psql_pid=""
snapshot=""
line=""

stage=verify_archive
# Reads and decompresses every data block (a table of contents alone would miss truncation).
run_bg pg_restore --file=/dev/null "$base.dump.partial"

stage=checksum
sync "$base.dump.partial"
digest=$(sha256sum "$base.dump.partial" | cut -d' ' -f1)
printf '%s  %s\n' "$digest" "vyta-$stamp.dump" >"$base.sha256.partial"

stage=ledger
if [ -f "$LEDGER_DIR/ledger.jsonl" ]; then
  cp "$LEDGER_DIR/ledger.jsonl" "$base.ledger.partial"
  mv "$base.ledger.partial" "$base.ledger.jsonl"
fi

stage=publish
mv "$base.dump.partial" "$base.dump"
mv "$base.meta.partial" "$base.meta"
mv "$base.sha256.partial" "$base.sha256"

stage=retention
mapfile -t sets < <(complete_dumps)
removable=$((${#sets[@]} - KEEP_MIN))
for ((i = 0; i < removable; i++)); do
  dump=${sets[i]}
  if [ -n "$(find "$dump" -mtime "+$RETENTION_DAYS" -print)" ]; then
    stem=${dump%.dump}
    # Checksum first: a half-removed set must not look like a complete backup.
    rm -f "$stem.sha256" "$stem.dump" "$stem.meta" "$stem.ledger.jsonl"
    log "removed backup past retention"
  fi
done
find "$BACKUP_DIR" -maxdepth 1 -name 'vyta-*.partial' -mtime +1 -delete

record backup ok "$started" "$(now)"
log "backup ok"
