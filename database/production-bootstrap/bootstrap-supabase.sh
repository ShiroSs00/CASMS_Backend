#!/usr/bin/env bash
set -euo pipefail

# One-time, idempotent production database bootstrap for CASMS (Local -> Supabase).
# Safety guarantees:
#   1. NEVER runs if public.casms_production_bootstrap_state already records COMPLETED.
#   2. NEVER overwrites a database that already has public.flyway_schema_history or public."User".
#   3. Decrypts into a temporary directory that is always wiped on EXIT.
#   4. Verifies SHA-256 checksums (encrypted & plaintext) and post-restore row counts.
#   5. Preserves Flyway history on the legacy-migration track (V200), allowing Backend
#      startup to apply V201..V209+ automatically via Flyway without resetting data.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BOOTSTRAP_ID="casms-local-v200-20261208"
EXPECTED_ENC_SHA256="d066a17aafc19cd57187cbc8f23f5285833e4221f1939735aa2370bc89f31123"
EXPECTED_PLAIN_SHA256="94c5d6e2811cebb9acd5c65bb07df5667da39abd8ab0abe6568828eb23b91109"
TMP_DIR=""

cleanup() {
  if [ -n "${TMP_DIR:-}" ] && [ -d "$TMP_DIR" ]; then
    rm -rf "$TMP_DIR"
  fi
}
trap cleanup EXIT

log() {
  printf '[casms-bootstrap] %s\n' "$*"
}

fail() {
  printf '[casms-bootstrap] ERROR: %s\n' "$*" >&2
  exit 1
}

# Parse JDBC URL (jdbc:postgresql://host[:port]/db[?params]) or libpq URL into PG* env vars
parse_db_connection() {
  local raw_url="${SUPABASE_DB_URL:-${DB_URL:-}}"
  if [ -z "$raw_url" ]; then
    fail "Missing DB_URL (or SUPABASE_DB_URL)."
  fi

  local stripped="${raw_url#jdbc:}"
  stripped="${stripped#postgresql://}"
  stripped="${stripped#postgres://}"

  local hostport="${stripped%%/*}"
  local rest="${stripped#*/}"
  local dbname="${rest%%\?*}"
  local query=""
  if [ "$rest" != "$dbname" ]; then
    query="${rest#*\?}"
  fi

  # Strip embedded credentials if present (user:pass@host:port)
  if [[ "$hostport" == *"@"* ]]; then
    local creds="${hostport%@*}"
    hostport="${hostport#*@}"
    if [ -z "${PGUSER:-}" ] && [ -z "${DB_USERNAME:-}" ]; then
      export PGUSER="${creds%%:*}"
    fi
    if [ -z "${PGPASSWORD:-}" ] && [ -z "${DB_PASSWORD:-}" ] && [[ "$creds" == *":"* ]]; then
      export PGPASSWORD="${creds#*:}"
    fi
  fi

  local host="${hostport%%:*}"
  local port="5432"
  if [[ "$hostport" == *":"* ]]; then
    port="${hostport#*:}"
  fi

  export PGHOST="${PGHOST:-$host}"
  export PGPORT="${PGPORT:-$port}"
  export PGDATABASE="${PGDATABASE:-$dbname}"
  export PGUSER="${PGUSER:-${SUPABASE_DB_USERNAME:-${DB_USERNAME:-}}}"
  export PGPASSWORD="${PGPASSWORD:-${SUPABASE_DB_PASSWORD:-${DB_PASSWORD:-}}}"

  if [ -z "${PGSSLMODE:-}" ]; then
    if [[ "$query" == *"sslmode=disable"* ]] || [ "$PGHOST" = "localhost" ] || [ "$PGHOST" = "127.0.0.1" ]; then
      export PGSSLMODE="prefer"
    else
      export PGSSLMODE="require"
    fi
  fi

  [ -n "$PGHOST" ] || fail "Could not resolve PGHOST from DB_URL."
  [ -n "$PGDATABASE" ] || fail "Could not resolve PGDATABASE from DB_URL."
  [ -n "$PGUSER" ] || fail "Missing DB_USERNAME / PGUSER."
  [ -n "$PGPASSWORD" ] || fail "Missing DB_PASSWORD / PGPASSWORD."
}

# Run psql either natively or via postgres:16-alpine container
run_psql() {
  if command -v psql >/dev/null 2>&1; then
    psql -v ON_ERROR_STOP=1 "$@"
  else
    docker run --rm -i --network host \
      -e PGHOST -e PGPORT -e PGDATABASE -e PGUSER -e PGPASSWORD -e PGSSLMODE \
      postgres:16-alpine psql -v ON_ERROR_STOP=1 "$@"
  fi
}

run_pg_restore() {
  local dump_file="$1"
  if command -v pg_restore >/dev/null 2>&1; then
    pg_restore --no-owner --no-privileges --exit-on-error --dbname="$PGDATABASE" "$dump_file"
  else
    local dump_dir dump_name
    dump_dir="$(cd "$(dirname "$dump_file")" && pwd)"
    dump_name="$(basename "$dump_file")"
    docker run --rm --network host \
      -e PGHOST -e PGPORT -e PGDATABASE -e PGUSER -e PGPASSWORD -e PGSSLMODE \
      -v "${dump_dir}:/work:ro" \
      postgres:16-alpine pg_restore --no-owner --no-privileges --exit-on-error --dbname="$PGDATABASE" "/work/${dump_name}"
  fi
}

compute_sha256() {
  local target="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$target" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$target" | awk '{print $1}'
  else
    docker run --rm -v "$(cd "$(dirname "$target")" && pwd):/w:ro" alpine:3.20 \
      sha256sum "/w/$(basename "$target")" | awk '{print $1}'
  fi
}

decrypt_archive() {
  local enc_file="$1"
  local out_file="$2"
  if command -v openssl >/dev/null 2>&1; then
    openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -salt \
      -in "$enc_file" -out "$out_file" -pass env:CASMS_DB_BOOTSTRAP_KEY
  else
    local work_dir
    work_dir="$(cd "$(dirname "$enc_file")" && pwd)"
    docker run --rm -e CASMS_DB_BOOTSTRAP_KEY -v "${work_dir}:/work" alpine:3.20 sh -c \
      "apk add --no-cache openssl >/dev/null && openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -salt -in /work/$(basename "$enc_file") -out /work/$(basename "$out_file") -pass env:CASMS_DB_BOOTSTRAP_KEY"
  fi
}

main() {
  parse_db_connection
  log "Checking target database ${PGHOST}:${PGPORT}/${PGDATABASE} (sslmode=${PGSSLMODE})..."

  # 1. Check sentinel table first (two-step so PostgreSQL never parses a missing relation)
  local sentinel_exists
  sentinel_exists="$(run_psql -tAq -c "SELECT to_regclass('public.casms_production_bootstrap_state') IS NOT NULL;")"

  if [ "$sentinel_exists" = "t" ]; then
    local already_done
    already_done="$(run_psql -tAq -c "SELECT EXISTS (SELECT 1 FROM public.casms_production_bootstrap_state WHERE status = 'COMPLETED');")"
    if [ "$already_done" = "t" ]; then
      log "Target database is already bootstrapped (casms_production_bootstrap_state=COMPLETED). Skipping restore."
      exit 0
    fi
  fi

  # 2. Check whether CASMS tables or Flyway history already exist (anti-overwrite guard)
  local existing_state
  existing_state="$(run_psql -tAq -c "
    SELECT CASE
      WHEN to_regclass('public.flyway_schema_history') IS NOT NULL
        OR to_regclass('public.\"User\"') IS NOT NULL
      THEN 'NONEMPTY' ELSE 'EMPTY'
    END;
  ")"

  if [ "$existing_state" = "NONEMPTY" ]; then
    if [ "${CASMS_DB_BOOTSTRAP_STRICT_EMPTY:-false}" = "true" ]; then
      fail "Refusing to overwrite non-empty target database (flyway_schema_history or User table already exists)."
    fi
    log "Target database already contains CASMS schema/data. Recording guard notice and skipping one-time bootstrap."
    exit 0
  fi

  # 3. Validate decryption key before doing any work
  if [ -z "${CASMS_DB_BOOTSTRAP_KEY:-}" ]; then
    fail "Target database is empty and needs one-time bootstrap, but CASMS_DB_BOOTSTRAP_KEY is not set."
  fi

  # 4. Reassemble, verify, decrypt in a private temp directory wiped on EXIT
  TMP_DIR="$(mktemp -d)"
  chmod 700 "$TMP_DIR"

  local enc_file="${TMP_DIR}/casms-local-v200.dump.enc"
  local plain_file="${TMP_DIR}/casms-local-v200.dump"

  log "Reassembling encrypted dump parts..."
  cat "${SCRIPT_DIR}"/casms-local-v200.dump.enc.part.* > "$enc_file"

  local actual_enc_sha
  actual_enc_sha="$(compute_sha256 "$enc_file")"
  if [ "$actual_enc_sha" != "$EXPECTED_ENC_SHA256" ]; then
    fail "Encrypted archive SHA-256 mismatch! expected=${EXPECTED_ENC_SHA256} actual=${actual_enc_sha}"
  fi

  log "Decrypting dump archive..."
  decrypt_archive "$enc_file" "$plain_file"

  local actual_plain_sha
  actual_plain_sha="$(compute_sha256 "$plain_file")"
  if [ "$actual_plain_sha" != "$EXPECTED_PLAIN_SHA256" ]; then
    fail "Decrypted dump SHA-256 mismatch! expected=${EXPECTED_PLAIN_SHA256} actual=${actual_plain_sha}"
  fi

  # 5. Restore full schema, data, Flyway history, and large objects
  log "Restoring dump into ${PGHOST}:${PGPORT}/${PGDATABASE}..."
  run_pg_restore "$plain_file"

  # 6. Align the 2 verified legacy Flyway history entries from local V200 to main's canonical track
  #    so Flyway validates V1..V200 and applies V201..V209+ cleanly on Backend startup.
  log "Aligning verified local V200 Flyway history entries (V168/V168.1 and V175)..."
  run_psql <<'SQL'
BEGIN;
DELETE FROM public.flyway_schema_history
 WHERE version = '168'
   AND script = 'V168__staffing_returns_to_planner.sql'
   AND checksum = -75186472;

UPDATE public.flyway_schema_history
   SET version = '168',
       script = 'V168__refund_completed_reference_uniqueness.sql'
 WHERE version = '168.1'
   AND checksum = 306620929;

UPDATE public.flyway_schema_history
   SET checksum = 1166814187
 WHERE version = '175'
   AND checksum = -1154782042;
COMMIT;
SQL

  # 7. Verify restored counts match manifest
  log "Verifying restored row counts and large objects..."
  local counts_check
  counts_check="$(run_psql -tAq <<'SQL'
SELECT
  (SELECT count(*) FROM public."User") = 139
  AND (SELECT count(*) FROM public."Ship") = 28
  AND (SELECT count(*) FROM public."Cruise") = 2
  AND (SELECT count(*) FROM public."Supplier") = 65
  AND (SELECT count(*) FROM public."Service") = 80
  AND (SELECT count(*) FROM public."OnboardActivity") = 43
  AND (SELECT count(*) FROM public."ShoreExcursion") = 37
  AND (SELECT count(*) FROM pg_largeobject_metadata) = 37;
SQL
)"
  if [ "$counts_check" != "t" ]; then
    fail "Post-restore row count verification failed! Check target database before starting Backend."
  fi

  # 8. Write one-time bootstrap sentinel so future deploys NEVER re-import
  run_psql <<SQL
CREATE TABLE IF NOT EXISTS public.casms_production_bootstrap_state (
  bootstrap_id TEXT PRIMARY KEY,
  status TEXT NOT NULL,
  source_flyway_track TEXT NOT NULL,
  source_flyway_version TEXT NOT NULL,
  plaintext_sha256 TEXT NOT NULL,
  restored_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO public.casms_production_bootstrap_state (
  bootstrap_id, status, source_flyway_track, source_flyway_version, plaintext_sha256
) VALUES (
  '${BOOTSTRAP_ID}', 'COMPLETED', 'classpath:db/legacy-migration', '200', '${EXPECTED_PLAIN_SHA256}'
)
ON CONFLICT (bootstrap_id) DO NOTHING;
SQL

  log "One-time production bootstrap COMPLETED and verified (139 Users, 28 Ships, 2 Cruises, 65 Suppliers, 80 Services, 43 Activities, 37 ShoreExcursions, 37 Large Objects)."
  log "Subsequent deploys will skip bootstrap automatically and run Flyway migrations only."
}

main "$@"
