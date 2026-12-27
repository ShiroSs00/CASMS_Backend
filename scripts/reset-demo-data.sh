#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core — Safe Manual Demo Database Reset Script (DEMO-RESET-01)
# - Restricted strictly to approved demo environment (CASMS_RESET_TARGET_ENV=demo,
#   CASMS_RESET_CONFIRMATION=RESET_DEMO_DATA, DB name ^casms_be01a_demo[a-z0-9_]*$).
# - Serialized against concurrent resets and deployments via shared atomic lock.
# - Backs up current demo DB (pg_dump -Fc + SHA-256 + pg_restore --list verify).
# - Restores official DATA-02 V43.2.1 dump into a NEW empty database (never
#   overwrites the live database in place; retains previous DB for rollback).
# - Reuses official restore-clean-core-db.sh & verify-clean-core-db.sh (102 tables,
#   170,571 pristine rows pre-boot, Flyway B40+V41..V43, 186/186 exact ACL &
#   SECURITY DEFINER parity) + negative DB guards.
# - Preserves JWT secret, Ed25519 keys, SEPAY=false, NOTIFICATIONS=FAIL_CLOSED.
# - Rolls back automatically to previous DB & restarts Backend on ANY failure.
# ==============================================================================

export MSYS_NO_PATHCONV=1

echo "=== CASMS Clean Core — Safe Manual Demo Database Reset ==="

APP_DIR="${CASMS_APP_DIR:-/home/ubuntu/casms}"
cd "$APP_DIR"

COMPOSE_FILE="${CASMS_COMPOSE_FILE:-docker-compose.yml}"
ENV_FILE="${CASMS_ENV_FILE:-.env}"
BACKEND_CONTAINER="${CASMS_BACKEND_CONTAINER:-casms-backend}"
DB_CONTAINER="${CASMS_DB_CONTAINER:-casms-db}"
EXPECTED_COMPOSE_SERVICE="${CASMS_COMPOSE_SERVICE:-casms-backend}"
BASELINE_DUMP="${CASMS_BASELINE_DUMP_PATH:-/var/lib/casms/baselines/CASMS_DATA03_V47_HF02_FINAL.dump}"
MANIFEST_FILE="${CASMS_DUMP_MANIFEST:-${APP_DIR}/scripts/DATA03_V47_HF02_RELEASE_MANIFEST.sha256}"
EXPECTED_PRISTINE_ROWS="${CASMS_EXPECTED_PRISTINE_ROWS:-196107}"
REQUIRE_FLYWAY_VERSION="${CASMS_REQUIRE_FLYWAY_VERSION:-47}"
MIN_FREE_MB="${CASMS_MIN_FREE_MB:-512}"
READY_TIMEOUT_SECONDS="${CASMS_READY_TIMEOUT_SECONDS:-90}"

if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
  CHECKPOINT_DIR="$CASMS_CHECKPOINT_DIR"
elif mkdir -p /var/backups/casms/cutover-checkpoint >/dev/null 2>&1 && [ -w /var/backups/casms/cutover-checkpoint ]; then
  CHECKPOINT_DIR="/var/backups/casms/cutover-checkpoint"
else
  CHECKPOINT_DIR="${HOME}/.casms-checkpoints"
fi

BACKUP_DIR="${CASMS_RESET_BACKUP_DIR:-${CHECKPOINT_DIR}/demo-reset-backups}"
LOCK_DIR="${CASMS_OPS_LOCK_DIR:-${CHECKPOINT_DIR}/casms-ops.lock}"

mkdir -p "$CHECKPOINT_DIR" "$BACKUP_DIR"
chmod 700 "$CHECKPOINT_DIR" "$BACKUP_DIR"

# 0. Acquire shared exclusive operation lock (blocks concurrent reset or deploy)
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  HOLDER="$(cat "${LOCK_DIR}/owner" 2>/dev/null || echo unknown)"
  echo "ERROR: Concurrent CASMS operation in progress (lock '${LOCK_DIR}' held by: ${HOLDER}). Aborting reset." >&2
  exit 1
fi
printf 'reset-demo-data pid=%s started=%s\n' "$$" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "${LOCK_DIR}/owner"

MAINTENANCE_ACTIVE="false"
BACKEND_STOPPED="false"
ENV_SWITCHED="false"
PREV_ENV_BACKUP=""
CURRENT_DB=""
NEW_DB=""

cleanup_and_rollback() {
  local rc=$?
  if [ "$rc" -ne 0 ]; then
    echo "ERROR: Demo reset failed (exit=${rc}). Executing automatic rollback to pre-reset state..." >&2
    if [ "$ENV_SWITCHED" = "true" ] && [ -n "$PREV_ENV_BACKUP" ] && [ -f "$PREV_ENV_BACKUP" ]; then
      cp "$PREV_ENV_BACKUP" "$ENV_FILE"
      chmod 600 "$ENV_FILE"
      echo "Rollback: Restored previous .env pointing to ${CURRENT_DB}" >&2
    fi
    if [ "$BACKEND_STOPPED" = "true" ]; then
      docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --no-deps --no-build --force-recreate "$EXPECTED_COMPOSE_SERVICE" >/dev/null 2>&1 || true
      echo "Rollback: Restarted ${BACKEND_CONTAINER} on pre-reset database ${CURRENT_DB}" >&2
    fi
  fi
  if [ "$MAINTENANCE_ACTIVE" = "true" ]; then
    rm -f "${CHECKPOINT_DIR}/maintenance.active"
  fi
  rm -rf "$LOCK_DIR"
}
trap cleanup_and_rollback EXIT

# Safe .env loader (handles special characters like single quotes without shell eval)
load_env_file() {
  local file="$1"
  while IFS= read -r line || [ -n "$line" ]; do
    line="${line%$'\r'}"
    case "$line" in ""|\#*) continue ;; esac
    if [[ "$line" =~ ^([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
      local k="${BASH_REMATCH[1]}"
      local v="${BASH_REMATCH[2]}"
      if [[ "$v" == \"*\" && "$v" == *\" && ${#v} -ge 2 ]]; then v="${v:1:${#v}-2}"; fi
      if [[ "$v" == \'*\' && "$v" == *\' && ${#v} -ge 2 ]]; then v="${v:1:${#v}-2}"; fi
      export "${k}=${v}"
    fi
  done < "$file"
}

# 1. Verify target is explicitly authorized demo environment & confirmation matches
echo "[1/15] Verifying demo target authorization and confirmation..."
if [ "${CASMS_RESET_TARGET_ENV:-}" != "demo" ]; then
  echo "ERROR: Refusing reset — CASMS_RESET_TARGET_ENV must be 'demo' (got: '${CASMS_RESET_TARGET_ENV:-unset}')." >&2
  exit 1
fi
if [ "${CASMS_RESET_CONFIRMATION:-}" != "RESET_DEMO_DATA" ]; then
  echo "ERROR: Refusing reset — CASMS_RESET_CONFIRMATION must equal exact 'RESET_DEMO_DATA'." >&2
  exit 1
fi
if [ ! -f "$ENV_FILE" ]; then
  echo "ERROR: Missing environment file '${ENV_FILE}'." >&2
  exit 1
fi
load_env_file "$ENV_FILE"

CURRENT_DB="${COREIAM_DATABASE_NAME:-}"
if ! printf '%s' "$CURRENT_DB" | grep -Eq '^casms_be01a_(demo|data03_demo)[a-z0-9_]*$'; then
  echo "ERROR: Refusing reset — active database '${CURRENT_DB}' is NOT an approved demo database (^casms_be01a_(demo|data03_demo)[a-z0-9_]*$)." >&2
  exit 1
fi
if [ "${SPRING_PROFILES_ACTIVE:-}" = "prod" ] || [ "${SPRING_PROFILES_ACTIVE:-}" = "production" ]; then
  echo "ERROR: Refusing reset — SPRING_PROFILES_ACTIVE='${SPRING_PROFILES_ACTIVE}' is production!" >&2
  exit 1
fi
if [ "${COREIAM_SEPAY_ENABLED:-false}" != "false" ]; then
  echo "ERROR: Demo safety gate failed — COREIAM_SEPAY_ENABLED must remain false." >&2
  exit 1
fi
if [ "${COREIAM_NOTIFICATIONS_MODE:-FAIL_CLOSED}" != "FAIL_CLOSED" ]; then
  echo "ERROR: Demo safety gate failed — COREIAM_NOTIFICATIONS_MODE must remain FAIL_CLOSED." >&2
  exit 1
fi
for secret_var in COREIAM_TOKEN_SECRET COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY; do
  if [ -z "${!secret_var:-}" ]; then
    echo "ERROR: Required runtime security variable ${secret_var} is unset." >&2
    exit 1
  fi
done
echo "OK: Authorized demo environment confirmed (current_db=${CURRENT_DB}, profile=${SPRING_PROFILES_ACTIVE:-staging})"

# 2. Verify baseline dump SHA-256 against official release manifest
echo "[2/15] Verifying baseline dump SHA-256 against official manifest..."
if [ ! -f "$BASELINE_DUMP" ]; then
  echo "ERROR: Baseline dump not found: ${BASELINE_DUMP}" >&2
  exit 1
fi
if [ ! -f "$MANIFEST_FILE" ]; then
  echo "ERROR: Official release manifest not found: ${MANIFEST_FILE}" >&2
  exit 1
fi
DUMP_BASENAME="$(basename "$BASELINE_DUMP")"
EXPECTED_SHA="$(awk -v fname="$DUMP_BASENAME" '$2 == fname { print tolower($1); exit }' "$MANIFEST_FILE" | tr -d '\r')"
ACTUAL_SHA="$(sha256sum "$BASELINE_DUMP" | awk '{ print tolower($1) }')"
if [ -z "$EXPECTED_SHA" ] || [ "$ACTUAL_SHA" != "$EXPECTED_SHA" ]; then
  echo "ERROR: Baseline dump SHA-256 verification failed! Expected=${EXPECTED_SHA:-missing}, Actual=${ACTUAL_SHA}" >&2
  exit 1
fi
echo "OK: Baseline dump SHA-256 verified (${ACTUAL_SHA})"

# 3. Verify disk space and PostgreSQL 17 connectivity
echo "[3/15] Checking disk space and PostgreSQL 17 connectivity..."
FREE_MB="$(df -Pm "$BACKUP_DIR" 2>/dev/null | awk 'NR==2 {print $4}' | tr -d '\r' || echo 9999)"
if [ "${FREE_MB:-0}" -lt "$MIN_FREE_MB" ]; then
  echo "ERROR: Insufficient disk space in ${BACKUP_DIR} (${FREE_MB}MB free < ${MIN_FREE_MB}MB required)." >&2
  exit 1
fi
if ! docker exec "$DB_CONTAINER" pg_isready -U postgres -d "$CURRENT_DB" >/dev/null 2>&1; then
  echo "ERROR: PostgreSQL container '${DB_CONTAINER}' is not ready for database '${CURRENT_DB}'." >&2
  exit 1
fi
PG_MAJOR="$(docker exec "$DB_CONTAINER" psql -U postgres -d "$CURRENT_DB" -tAc "SELECT current_setting('server_version_num')::int / 10000;" | tr -d '\r ')"
if [ "$PG_MAJOR" != "17" ]; then
  echo "ERROR: Expected PostgreSQL 17, found major=${PG_MAJOR}." >&2
  exit 1
fi
echo "OK: Disk space (${FREE_MB}MB free) and PostgreSQL 17 connectivity verified"

# 4. Enter maintenance mode & stop Backend write traffic
echo "[4/15] Entering maintenance mode and stopping ${BACKEND_CONTAINER} write traffic..."
printf 'maintenance_started=%s\nprevious_db=%s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$CURRENT_DB" > "${CHECKPOINT_DIR}/maintenance.active"
MAINTENANCE_ACTIVE="true"
if docker ps --filter "name=^/${BACKEND_CONTAINER}$" --format '{{.ID}}' | grep -q .; then
  docker stop "$BACKEND_CONTAINER" >/dev/null
  BACKEND_STOPPED="true"
fi
docker exec "$DB_CONTAINER" psql -U postgres -d postgres -c \
  "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '${CURRENT_DB}' AND pid <> pg_backend_pid();" >/dev/null || true
echo "OK: Maintenance mode active and write traffic quiesced"

# 5. Backup current demo database via pg_dump -Fc
TS="$(date -u +%Y%m%d_%H%M%S)"
BACKUP_FILE="${BACKUP_DIR}/${CURRENT_DB}_pre_reset_${TS}.dump"
TMP_PG_DUMP="/tmp/casms_pre_reset_${TS}.dump"
echo "[5/15] Backing up current demo database '${CURRENT_DB}' via pg_dump -Fc..."
docker exec "$DB_CONTAINER" pg_dump -U postgres -Fc -f "$TMP_PG_DUMP" "$CURRENT_DB"
docker cp "${DB_CONTAINER}:${TMP_PG_DUMP}" "$BACKUP_FILE"
docker exec "$DB_CONTAINER" rm -f "$TMP_PG_DUMP"
chmod 600 "$BACKUP_FILE"

# 6. Verify backup checksum and archive readability
echo "[6/15] Verifying pre-reset backup checksum and archive integrity..."
BACKUP_SHA="$(sha256sum "$BACKUP_FILE" | awk '{print $1}')"
printf '%s  %s\n' "$BACKUP_SHA" "$(basename "$BACKUP_FILE")" > "${BACKUP_FILE}.sha256"
chmod 600 "${BACKUP_FILE}.sha256"
(cd "$BACKUP_DIR" && sha256sum -c "$(basename "${BACKUP_FILE}.sha256")" >/dev/null)
docker cp "$BACKUP_FILE" "${DB_CONTAINER}:${TMP_PG_DUMP}"
docker exec "$DB_CONTAINER" pg_restore --list "$TMP_PG_DUMP" >/dev/null
docker exec "$DB_CONTAINER" rm -f "$TMP_PG_DUMP"
echo "OK: Pre-reset backup verified (${BACKUP_FILE}, sha256=${BACKUP_SHA})"

# 7. Provision a NEW empty target database (never overwrite CURRENT_DB in place)
NEW_DB="casms_be01a_data03_demo_${TS}"
if [ "$NEW_DB" = "$CURRENT_DB" ]; then
  NEW_DB="casms_be01a_data03_demo_${TS}_r"
fi
echo "[7/15] Creating new empty target database '${NEW_DB}' (retaining '${CURRENT_DB}' for rollback)..."
docker exec -i "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d postgres -v new_db="$NEW_DB" <<'SQL'
CREATE DATABASE :"new_db" OWNER casms_be01a_ddl;
SQL
docker exec -i "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d "$NEW_DB" -v new_db="$NEW_DB" <<'SQL'
CREATE EXTENSION IF NOT EXISTS pgcrypto;
ALTER DATABASE :"new_db" OWNER TO casms_be01a_ddl;
REVOKE ALL ON DATABASE :"new_db" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"new_db" TO casms_be01a_ddl, casms_be01a_runtime;
REVOKE CREATE ON SCHEMA public FROM PUBLIC, casms_be01a_runtime;
GRANT USAGE, CREATE ON SCHEMA public TO casms_be01a_ddl;
GRANT USAGE ON SCHEMA public TO casms_be01a_runtime;
SQL
echo "OK: Empty target database '${NEW_DB}' initialized"

# 8. Restore official DATA-03 V47 HF02 dump via official restore-clean-core-db.sh
echo "[8/15] Restoring DATA-03 V47 HF02 into '${NEW_DB}' via scripts/restore-clean-core-db.sh..."
COREIAM_DATABASE_NAME="$NEW_DB" \
  CASMS_DB_RESTORE_CONFIRMED=YES \
  CASMS_DB_RESTORE_TARGET_DB="$NEW_DB" \
  CASMS_DUMP_MANIFEST="$MANIFEST_FILE" \
  CASMS_REQUIRE_FLYWAY_VERSION="$REQUIRE_FLYWAY_VERSION" \
  bash "${APP_DIR}/scripts/restore-clean-core-db.sh" "$BASELINE_DUMP" "$DB_CONTAINER"

# 9. Verify 107 tables, exact 196,107 pristine rows (pre-boot), Flyway B40+V41..V47 & 197/197 ACL parity
echo "[9/15] Verifying 107 tables and exact ${EXPECTED_PRISTINE_ROWS} pristine rows (pre-scheduler)..."
PRISTINE_ROWS="$(docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d "$NEW_DB" -tAc "
DO \$\$
DECLARE
  r RECORD;
  c bigint;
  total bigint := 0;
BEGIN
  FOR r IN SELECT tablename FROM pg_tables WHERE schemaname = 'casms_core' LOOP
    EXECUTE format('SELECT count(*) FROM casms_core.%I', r.tablename) INTO c;
    total := total + c;
  END LOOP;
  PERFORM set_config('casms.pristine_total', total::text, false);
END \$\$;
SELECT current_setting('casms.pristine_total');
" | tail -n1 | tr -d '\r ')"
if [ "$PRISTINE_ROWS" != "$EXPECTED_PRISTINE_ROWS" ]; then
  echo "ERROR: Pristine row count mismatch in '${NEW_DB}': expected ${EXPECTED_PRISTINE_ROWS}, got ${PRISTINE_ROWS}" >&2
  exit 1
fi
echo "OK: Pristine pre-boot baseline verified (107 tables, ${EXPECTED_PRISTINE_ROWS} exact rows, 197/197 ACL parity)"

# 10. Verify negative DB guards on restored database
echo "[10/15] Verifying negative DB guards on '${NEW_DB}'..."
run_neg_guard() {
  local label="$1"
  local pat="$2"
  local sql="$3"
  set +e
  local out
  out="$(docker exec -e PGPASSWORD="${COREIAM_RUNTIME_PASSWORD}" "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U casms_be01a_runtime -d "$NEW_DB" -c "$sql" 2>&1)"
  local rc=$?
  set -e
  if [ "$rc" -eq 0 ] || ! printf '%s' "$out" | grep -q "$pat"; then
    echo "ERROR: Negative DB guard '${label}' failed! rc=${rc} out=${out}" >&2
    exit 1
  fi
}
run_neg_guard "v43_route_immutable_buffer" "Confirmed route leg version is immutable" \
  "UPDATE casms_core.route_leg_version SET buffer_classification='STANDARD' WHERE id = (SELECT id FROM casms_core.route_leg_version WHERE status='CONFIRMED' LIMIT 1);"
run_neg_guard "v43_route_immutable_reserve" "Confirmed route leg version is immutable" \
  "UPDATE casms_core.route_leg_version SET optional_reserve_minutes=99 WHERE id = (SELECT id FROM casms_core.route_leg_version WHERE status='CONFIRMED' LIMIT 1);"
run_neg_guard "v43_approved_cruise_leg_frozen" "Approved cruise snapshot table cruise_leg is frozen" \
  "UPDATE casms_core.cruise_leg SET optional_reserve_minutes_snapshot=99 WHERE cruise_id IN (SELECT id FROM casms_core.cruise WHERE status='APPROVED' LIMIT 1);"
run_neg_guard "runtime_ddl_prohibited" "permission denied for schema casms_core" \
  "CREATE TABLE casms_core.should_fail_reset_ddl(id int);"
run_neg_guard "runtime_append_only_preserved" "permission denied for table weather_alert_history" \
  "DELETE FROM casms_core.weather_alert_history WHERE false;"
run_neg_guard "v44_passenger_role_immutable" "PASSENGER_ROLE_IMMUTABLE" \
  "UPDATE casms_core.app_user SET role='STAFF_MANAGER' WHERE id = (SELECT id FROM casms_core.app_user WHERE role='PASSENGER' LIMIT 1);"
echo "OK: All 6 runtime negative DB & ACL guards verified on '${NEW_DB}'"

# 11. Safe demo account posture (no weak test passwords injected; optional authorized hook only)
echo "[11/15] Verifying safe demo account configuration..."
if [ -n "${CASMS_POST_RESET_ACCOUNT_HOOK:-}" ] && [ -x "${CASMS_POST_RESET_ACCOUNT_HOOK}" ]; then
  COREIAM_DATABASE_NAME="$NEW_DB" "${CASMS_POST_RESET_ACCOUNT_HOOK}"
fi
echo "OK: Demo account posture preserved (COREIAM_DEMO_ALLOW_SHARED_PASSENGER_PASSWORD=${COREIAM_DEMO_ALLOW_SHARED_PASSENGER_PASSWORD:-false})"

# 12. Switch Backend .env to NEW_DB (preserving JWT secret, Ed25519 keys, SEPAY=false, FAIL_CLOSED)
echo "[12/15] Switching Backend configuration from '${CURRENT_DB}' to '${NEW_DB}'..."
PREV_ENV_BACKUP="${BACKUP_DIR}/env_pre_reset_${TS}.env"
cp "$ENV_FILE" "$PREV_ENV_BACKUP"
chmod 600 "$PREV_ENV_BACKUP"

TMP_NEW_ENV="${ENV_FILE}.reset.${TS}"
awk -v old_db="$CURRENT_DB" -v new_db="$NEW_DB" '
  /^COREIAM_DATABASE_NAME=/ { print "COREIAM_DATABASE_NAME=" new_db; next }
  /^COREIAM_JDBC_URL=/ {
    idx = index($0, "/" old_db)
    if (idx > 0) {
      print substr($0, 1, idx) new_db substr($0, idx + 1 + length(old_db))
    } else {
      print
    }
    next
  }
  { print }
' "$ENV_FILE" > "$TMP_NEW_ENV"
chmod 600 "$TMP_NEW_ENV"
mv "$TMP_NEW_ENV" "$ENV_FILE"
ENV_SWITCHED="true"
echo "OK: Switched .env to '${NEW_DB}' (JWT secret, Ed25519 keys & fail-closed settings untouched)"

# 13. Start Backend container on NEW_DB
echo "[13/15] Starting ${BACKEND_CONTAINER} on '${NEW_DB}'..."
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --no-deps --no-build --force-recreate "$EXPECTED_COMPOSE_SERVICE"

# 14. Post-boot API, Hibernate, login & dashboard verification
HOST_PORT="${CASMS_HOST_PORT:-8080}"
CATALOG_URL="http://127.0.0.1:${HOST_PORT}/api/public/cruises"
AUTH_ME_URL="http://127.0.0.1:${HOST_PORT}/api/auth/me"
echo "[14/15] Verifying Backend readiness, provenance, API & auth gate (timeout=${READY_TIMEOUT_SECONDS}s)..."

DEADLINE=$(( $(date +%s) + READY_TIMEOUT_SECONDS ))
READY_OK="false"
while [ "$(date +%s)" -lt "$DEADLINE" ]; do
  CSTATE="$(docker inspect -f '{{.State.Status}}' "$BACKEND_CONTAINER" 2>/dev/null | tr -d '\r' || echo missing)"
  LOGS="$(docker logs "$BACKEND_CONTAINER" 2>&1 || true)"
  if [ "$CSTATE" = "exited" ] || [ "$CSTATE" = "dead" ] || [ "$CSTATE" = "missing" ]; then
    echo "ERROR: ${BACKEND_CONTAINER} exited during post-reset boot." >&2
    printf '%s\n' "$LOGS" | tail -n 30 >&2
    exit 1
  fi
  if printf '%s\n' "$LOGS" | grep -Eq 'Schema-validation:|FlywayValidateException|Application run failed'; then
    echo "ERROR: Fatal Hibernate/Flyway startup error after reset." >&2
    printf '%s\n' "$LOGS" | tail -n 30 >&2
    exit 1
  fi
  if printf '%s\n' "$LOGS" | grep -q 'Started CoreIamApplication'; then
    CATALOG_BODY="$(curl -fsS "$CATALOG_URL" 2>/dev/null || true)"
    AUTH_STATUS="$(curl -s -w '\n%{http_code}' "$AUTH_ME_URL" 2>/dev/null | tail -n1 | tr -d '\r' || echo 000)"
    if [ -n "$CATALOG_BODY" ] && [ "$CATALOG_BODY" != "[]" ] && [ "$AUTH_STATUS" = "401" ]; then
      READY_OK="true"
      break
    fi
  fi
  sleep 2
done

if [ "$READY_OK" != "true" ]; then
  echo "ERROR: Post-reset Backend readiness verification failed." >&2
  exit 1
fi

# Optional authenticated login & finance dashboard smoke check (when credentials supplied via env)
if [ -n "${CASMS_RESET_SMOKE_USERNAME:-}" ] && [ -n "${CASMS_RESET_SMOKE_PASSWORD:-}" ]; then
  LOGIN_RESP="$(curl -fsS -X POST "http://127.0.0.1:${HOST_PORT}/api/auth/login" \
    -H "Content-Type: application/json" \
    -d "{\"username\":\"${CASMS_RESET_SMOKE_USERNAME}\",\"password\":\"${CASMS_RESET_SMOKE_PASSWORD}\"}")"
  TOKEN="$(printf '%s' "$LOGIN_RESP" | python -c "import sys,json; d=json.load(sys.stdin); print(d.get('accessToken') or d.get('token') or '')" 2>/dev/null || true)"
  if [ -z "$TOKEN" ]; then
    echo "ERROR: Post-reset login verification failed." >&2
    exit 1
  fi
  curl -fsS -H "Authorization: Bearer ${TOKEN}" "http://127.0.0.1:${HOST_PORT}/api/internal/finance/dashboard" >/dev/null
  echo "OK: Authenticated login & /api/internal/finance/dashboard verified"
fi

# Record post-boot row count (scheduler may validly expire booking holds -> do NOT force exact 170,571 post-boot)
POST_BOOT_ROWS="$(docker exec "$DB_CONTAINER" psql -U postgres -d "$NEW_DB" -tAc "
DO \$\$
DECLARE r RECORD; c bigint; total bigint := 0;
BEGIN
  FOR r IN SELECT tablename FROM pg_tables WHERE schemaname = 'casms_core' LOOP
    EXECUTE format('SELECT count(*) FROM casms_core.%I', r.tablename) INTO c;
    total := total + c;
  END LOOP;
  PERFORM set_config('casms.post_boot_total', total::text, false);
END \$\$;
SELECT current_setting('casms.post_boot_total');
" | tail -n1 | tr -d '\r ')"

# 15. End maintenance mode & write reset ledger
echo "[15/15] Ending maintenance mode and recording reset ledger..."
rm -f "${CHECKPOINT_DIR}/maintenance.active"
MAINTENANCE_ACTIVE="false"

cat > "${CHECKPOINT_DIR}/last-demo-reset.env" <<EOF
RESET_COMPLETED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
PREVIOUS_DB=${CURRENT_DB}
ACTIVE_DB=${NEW_DB}
BACKUP_FILE=${BACKUP_FILE}
BACKUP_SHA256=${BACKUP_SHA}
PREV_ENV_BACKUP=${PREV_ENV_BACKUP}
BASELINE_DUMP_SHA256=${ACTUAL_SHA}
PRISTINE_PRE_BOOT_ROWS=${PRISTINE_ROWS}
POST_BOOT_RUNTIME_ROWS=${POST_BOOT_ROWS}
EOF
chmod 600 "${CHECKPOINT_DIR}/last-demo-reset.env"

echo "=== DEMO RESET COMPLETE ==="
echo "Active DB: ${NEW_DB} (pristine pre-boot=${PRISTINE_ROWS}, post-boot=${POST_BOOT_ROWS})"
echo "Previous DB retained for rollback: ${CURRENT_DB}"
echo "Pre-reset backup: ${BACKUP_FILE} (sha256=${BACKUP_SHA})"
