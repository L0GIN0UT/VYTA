#!/usr/bin/env bash
# Entry point of the `backup` service: hourly check, a backup when the last success is older
# than BACKUP_MAX_AGE_H (24), a restore verification when the last one is older than
# VERIFY_INTERVAL_D (7). A failed run is logged and retried at the next check, never fatal.
# SIGTERM is forwarded to a running backup/verification (which records its failure and removes
# its partial files) and ends the loop.
set -Eeuo pipefail
dir="$(dirname "${BASH_SOURCE[0]}")"
# shellcheck source=lib.sh
source "$dir/lib.sh"

check_interval_s="${BACKUP_CHECK_INTERVAL_S:-3600}"
max_age_s=$((${BACKUP_MAX_AGE_H:-24} * 3600))
verify_interval_s=$((${VERIFY_INTERVAL_D:-7} * 86400))

stop=0
child=""
on_term() {
  stop=1
  if [ -n "$child" ]; then kill -TERM "$child" 2>/dev/null || true; fi
}
trap on_term TERM INT

# run_child <script> [args]: run in the background so the trap can forward the signal.
run_child() {
  "$@" &
  child=$!
  local rc=0
  wait "$child" || rc=$?
  # A TERM interrupts `wait` while the child (which got the forwarded signal) is still
  # cleaning up: wait for it, so the container's grace period is really used.
  while kill -0 "$child" 2>/dev/null; do wait "$child" || rc=$?; done
  child=""
  if [ "$rc" -ne 0 ] && [ "$stop" = 0 ]; then
    log "$(basename "$1") failed, will retry at the next check"
  fi
}

tick() {
  if [ "$(age_s backup)" -ge "$max_age_s" ]; then
    run_child "$dir/backup.sh"
  fi
  if [ "$stop" = 0 ] && [ -n "$(newest_dump)" ] && [ "$(age_s restore_verify)" -ge "$verify_interval_s" ]; then
    run_child "$dir/restore-verify.sh"
  fi
}

if [ -z "${PGPASSWORD:-}" ]; then
  log "BACKUP_DB_PASSWORD is not set (secret missing or empty); refusing to start"
  exit 1
fi
prepare_dirs
log "backup service started"
while [ "$stop" = 0 ]; do
  tick
  [ "$stop" = 0 ] || break
  sleep "$check_interval_s" &
  child=$!
  wait "$child" || true
  child=""
done
log "backup service stopped"
