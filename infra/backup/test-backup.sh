#!/usr/bin/env bash
# End-to-end check of the backup scripts against a running compose project that has the
# `postgres` (migrated) and `backup` services up. Used by CI (job infra-backup) and by hand:
#   cd infra && backup/test-backup.sh [compose project name]
# shellcheck disable=SC2016  # remote commands are meant to expand inside the container
set -Eeuo pipefail

project="${1:-vyta}"
compose=(docker compose -p "$project" -f docker-compose.yml)
in_backup() { "${compose[@]}" exec -T backup "$@"; }
admin_sql() {
  "${compose[@]}" exec -T postgres bash -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At' <<<"$1"
}
fail() { echo "FAIL: $*" >&2; exit 1; }
uid=00000000-0000-7000-8000-000000000001

# clone_set <source dump> <new stamp>: copy of a complete set under another name (for the
# negative tests); prints the new dump path.
clone_set() {
  in_backup bash -c '
    src=${1%.dump}; dst=/backups/vyta-$2
    cp "$src.dump" "$dst.dump"
    cp "$src.meta" "$dst.meta"
    sed "s/vyta-[0-9TZ]*\.dump/vyta-$2.dump/" "$src.sha256" > "$dst.sha256"
    echo "$dst.dump"' _ "$1" "$2"
}

echo "seeding"
admin_sql "
DELETE FROM users WHERE id = '$uid';
INSERT INTO users (id, email, password_hash) VALUES ('$uid', 'seed@example.com', 'x');
INSERT INTO user_sync_state (user_id, last_seq) VALUES ('$uid', 3);
INSERT INTO diary_entries (user_id, id, date, meal_slot, grams, status, created_at, updated_at,
                           server_seq, last_op_id)
SELECT '$uid', gen_random_uuid(), '2026-01-01', 'lunch', 100,
       'draft', 1, 1, n, gen_random_uuid()
FROM generate_series(1, 3) AS n;" >/dev/null

echo "backup + verify"
in_backup bash /opt/backup/backup.sh
in_backup bash /opt/backup/restore-verify.sh
status=$(in_backup cat /status/status.json)
grep -q '"backup":{"status":"ok"' <<<"$status" || fail "status.json lacks a successful backup"
grep -q '"restore_verify":{"status":"ok"' <<<"$status" || fail "status.json lacks a successful verify"
grep -q '"oldest_set_at":"20' <<<"$status" || fail "status.json lacks oldest_set_at"
dump=$(in_backup bash -c 'ls -1 /backups/vyta-*.dump | tail -n 1')
in_backup test -f "${dump%.dump}.sha256" || fail "no checksum next to the dump"

echo "backups are owner-only"
modes=$(in_backup bash -c 'stat -c %a /backups "$1" "${1%.dump}.meta"' _ "$dump" | tr '\n' ' ')
[ "$modes" = "700 600 600 " ] || fail "unexpected modes: $modes"

echo "the backup service runs unprivileged"
[ "$(in_backup id -u)" != 0 ] || fail "backup service runs as root"

echo "a .meta row-count mismatch must fail verification"
bad=$(clone_set "$dump" 99980101T000000Z)
in_backup bash -c 'sed -i "s/^rows.users=.*/rows.users=999/" "${1%.dump}.meta"' _ "$bad"
if in_backup bash /opt/backup/restore-verify.sh "$bad"; then fail "a row-count mismatch passed"; fi
in_backup bash -c 'rm -f /backups/vyta-99980101T000000Z.*'

echo "corrupted dump must fail verification"
bad=$(clone_set "$dump" 99990101T000000Z)
in_backup bash -c 'printf garbage >> "$1"' _ "$bad"
if in_backup bash /opt/backup/restore-verify.sh "$bad"; then fail "a corrupted dump passed"; fi
in_backup grep -q '"restore_verify":{"status":"error"' /status/status.json || fail "failure not recorded"
in_backup bash -c 'rm -f /backups/vyta-99990101T000000Z.*'

echo "broken sync invariant must fail verification"
admin_sql "UPDATE user_sync_state SET last_seq = 1 WHERE user_id = '$uid';" >/dev/null
in_backup bash /opt/backup/backup.sh
if in_backup bash /opt/backup/restore-verify.sh; then fail "a broken invariant passed"; fi
admin_sql "UPDATE user_sync_state SET last_seq = 3 WHERE user_id = '$uid';" >/dev/null

echo "retention removes sets past the age limit but always keeps the 3 newest"
in_backup bash -c '
  cd /backups
  for i in 1 2 3 4 5; do
    stem="vyta-2020010${i}T000000Z"
    : > "$stem.dump"; : > "$stem.sha256"; : > "$stem.meta"
  done
  find /backups -maxdepth 1 -name "vyta-*" -exec touch -d 2021-01-01 {} +'
in_backup env BACKUP_KEEP_MIN=3 bash /opt/backup/backup.sh
left=$(in_backup bash -c 'ls -1 /backups/vyta-*.dump | wc -l')
[ "$left" -eq 3 ] || fail "expected the 3 newest backups to remain, found $left"
if in_backup bash -c 'ls /backups/vyta-2020*' >/dev/null 2>&1; then fail "old sets survived"; fi

echo "TERM during a backup stops it cleanly and leaves no partial files"
rc=$(in_backup bash -c 'bash /opt/backup/backup.sh >/dev/null & pid=$!; sleep 0.4; kill -TERM $pid; wait $pid; echo $?' | tail -n 1)
case "$rc" in 0 | 143) ;; *) fail "unexpected exit code $rc after TERM" ;; esac
if in_backup bash -c 'ls /backups/*.partial' >/dev/null 2>&1; then fail "partial files left after TERM"; fi

echo "a damaged last_success marker only makes the job due again"
in_backup bash -c 'printf "not a date" > /backups/.state/backup.last_success'
in_backup bash -c 'source /opt/backup/lib.sh; [ "$(age_s backup)" -ge 999999999 ]' || fail "damaged marker not handled"

echo "OK"
