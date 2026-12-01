#!/usr/bin/env bash
# Shared helpers of the backup scripts (sourced, not executed).
# shellcheck shell=bash
# shellcheck disable=SC2034  # variables are used by the scripts that source this file

# Dumps contain every user's data: owner-only files and directories.
umask 077

BACKUP_DIR="${BACKUP_DIR:-/backups}"
# status.json lives in its own small volume, the only one the maintenance service can read.
STATUS_DIR="${STATUS_DIR:-/status}"
LEDGER_DIR="${LEDGER_DIR:-/ledger}"
RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-14}"
# The newest backups are never removed by retention, however old (a stalled cron must not
# leave the host without any backup).
KEEP_MIN="${BACKUP_KEEP_MIN:-3}"
STATE_DIR="$BACKUP_DIR/.state"
# Tables whose rows must be readable after a restore (and whose counts are compared).
CORE_TABLES=(users refresh_tokens invites foods food_units favorites recipes recipe_items
  diary_entries diary_days water_entries meal_slots user_profiles goal_plans weight_entries user_sync_state
  sync_ops server_state)
TIMESTAMP_PATTERN='^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$'

if [ -z "${PGPASSWORD:-}" ] && [ -n "${BACKUP_DB_PASSWORD_FILE:-}" ]; then
  PGPASSWORD="$(cat "$BACKUP_DB_PASSWORD_FILE")"
  export PGPASSWORD
fi

now() { date -u +%Y-%m-%dT%H:%M:%SZ; }

# Structured line; messages are fixed strings (no user data, no secrets).
log() { printf '{"time":"%s","service":"backup","msg":"%s"}\n' "$(now)" "$*"; }

child_pid=""

# run_bg <command...>: run in the background and wait, so a TERM trap fires immediately
# (bash defers traps while a foreground command runs) and can stop the child.
run_bg() {
  "$@" &
  child_pid=$!
  local rc=0
  wait "$child_pid" || rc=$?
  child_pid=""
  return "$rc"
}

terminate_child() {
  if [ -n "$child_pid" ]; then kill "$child_pid" 2>/dev/null || true; fi
}

prepare_dirs() {
  mkdir -p "$BACKUP_DIR" "$STATE_DIR" "$STATUS_DIR"
  chmod 700 "$BACKUP_DIR" "$STATE_DIR"
}

# Complete backups (dump + checksum) oldest first; the checksum is written last.
complete_dumps() {
  local sum
  for sum in "$BACKUP_DIR"/vyta-*.sha256; do
    [ -e "$sum" ] || continue
    if [ -e "${sum%.sha256}.dump" ]; then printf '%s\n' "${sum%.sha256}.dump"; fi
  done
  return 0
}

newest_dump() { complete_dumps | tail -n 1; }

# Creation time of the oldest complete backup (from its .meta), or empty when unknown. The
# ledger of account deletions must keep every line newer than this.
oldest_set_at() {
  local oldest meta value
  oldest=$(complete_dumps | head -n 1)
  [ -n "$oldest" ] || return 0
  meta="${oldest%.dump}.meta"
  [ -f "$meta" ] || return 0
  value=$(sed -n 's/^created_at=//p' "$meta")
  if [[ "$value" =~ $TIMESTAMP_PATTERN ]]; then printf '%s' "$value"; fi
  return 0
}

# record <name> <ok|error|running> <started> <finished> [error-stage]
# Writes status.json (read by the maintenance job into job_runs).
record() {
  local name=$1 status=$2 started=$3 finished=$4 error=${5:-}
  prepare_dirs
  if [ "$status" = ok ]; then printf '%s' "$finished" >"$STATE_DIR/$name.last_success"; fi
  local last_success=null error_json=null
  if [ -f "$STATE_DIR/$name.last_success" ]; then
    last_success="\"$(cat "$STATE_DIR/$name.last_success")\""
  fi
  if [ -n "$error" ]; then error_json="\"$error\""; fi
  printf '{"status":"%s","started_at":"%s","finished_at":"%s","last_success_at":%s,"error":%s}' \
    "$status" "$started" "$finished" "$last_success" "$error_json" >"$STATE_DIR/$name.json.tmp"
  mv "$STATE_DIR/$name.json.tmp" "$STATE_DIR/$name.json"
  local backup=null verify=null oldest oldest_json=null
  if [ -f "$STATE_DIR/backup.json" ]; then backup=$(cat "$STATE_DIR/backup.json"); fi
  if [ -f "$STATE_DIR/restore_verify.json" ]; then verify=$(cat "$STATE_DIR/restore_verify.json"); fi
  oldest=$(oldest_set_at)
  if [ -n "$oldest" ]; then oldest_json="\"$oldest\""; fi
  printf '{"backup":%s,"restore_verify":%s,"oldest_set_at":%s}\n' \
    "$backup" "$verify" "$oldest_json" >"$STATUS_DIR/status.json.tmp"
  # World-readable on purpose: the maintenance service (another uid) reads it; it holds no data.
  chmod 644 "$STATUS_DIR/status.json.tmp"
  mv "$STATUS_DIR/status.json.tmp" "$STATUS_DIR/status.json"
}

# Seconds since the last success of <name>; huge when there was none or the file is damaged
# (then the job simply runs again).
age_s() {
  local file="$STATE_DIR/$1.last_success" value at
  if [ ! -f "$file" ]; then echo 999999999; return 0; fi
  value=$(cat "$file")
  if [[ ! "$value" =~ $TIMESTAMP_PATTERN ]] || ! at=$(date -u -d "$value" +%s 2>/dev/null); then
    echo 999999999
    return 0
  fi
  echo $(($(date -u +%s) - at))
}
