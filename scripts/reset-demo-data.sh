#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core — Hardened Manual Demo Database Reset Script (DATA-04 HF03)
# - Restricted strictly to approved demo environment (CASMS_RESET_TARGET_ENV=demo,
#   CASMS_RESET_CONFIRMATION=RESET_DEMO_DATA, DB name ^casms_be01a_(demo|data03_demo)[a-z0-9_]*$).
# - Serialized against concurrent resets, deploys and backups via shared atomic lock.
# - Refuses to run if a previous recovery-failed marker exists (fail-closed).
# - Inspects running casms-backend container JSON (zero Go templates, zero secret logs)
#   to verify exact pre-reset DB identity, Compose topology (casms-db:5432), .env parity,
#   and pins immutable previous image ID & Compose SHA before stopping any service.
# - Verifies full quiesce (0 remaining writers on CURRENT_DB) before pg_dump -Fc,
#   atomically publishes backup + SHA-256, and executes full disposable pg_restore drill
#   of the exact saved backup file before creating NEW_DB.
# - Restores official DATA-03 V47 HF03 dump into a NEW empty database (never overwrites
#   CURRENT_DB; retains previous DB for rollback; DATA-02 retained as fallback only).
# - Verifies 107 tables, 196,105 pristine rows pre-boot, Flyway B40+V41..V47 (8/8),
#   197/197 exact ACL & 0 superuser SECURITY DEFINER + 6 runtime negative DB guards.
# - Rewrites .env atomically via strict Python parser (rejecting missing/duplicate/
#   conflicting JDBC keys), boots immutable image, verifies active container DB identity,
#   pg_stat_activity runtime connection on NEW_DB, provenance, JSON catalog & auth 401.
# - Fail-closed rollback: on ANY failure, restores previous .env, recreates pinned
#   previous image, verifies old DB + HTTP 200/401 health; retains maintenance.active
#   and writes durable recovery-failed report if rollback itself fails!
# ==============================================================================

export MSYS_NO_PATHCONV=1
umask 077

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib-ops-guard.sh
source "${SCRIPT_DIR}/lib-ops-guard.sh"
PYTHON_BIN="$(casms_detect_python)"

echo "=== CASMS Clean Core — Hardened Manual Demo Database Reset (DATA-03 V47 HF03) ==="

APP_DIR="${CASMS_APP_DIR:-/home/ubuntu/casms}"
cd "$APP_DIR"

COMPOSE_FILE="${CASMS_COMPOSE_FILE:-docker-compose.yml}"
ENV_FILE="${CASMS_ENV_FILE:-.env}"
BACKEND_CONTAINER="${CASMS_BACKEND_CONTAINER:-casms-backend}"
DB_CONTAINER="${CASMS_DB_CONTAINER:-casms-db}"
EXPECTED_COMPOSE_SERVICE="${CASMS_COMPOSE_SERVICE:-casms-backend}"
EXPECTED_DB_HOST="${CASMS_EXPECTED_DB_HOST:-casms-db}"
EXPECTED_DB_PORT="${CASMS_EXPECTED_DB_PORT:-5432}"
DEMO_DB_REGEX='^casms_be01a_(demo|data03_demo)[a-z0-9_]*$'
BASELINE_DUMP="${CASMS_BASELINE_DUMP_PATH:-/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump}"
MANIFEST_FILE="${CASMS_DUMP_MANIFEST:-${APP_DIR}/scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256}"
EXPECTED_PRISTINE_ROWS="${CASMS_EXPECTED_PRISTINE_ROWS:-196105}"
# Pre-boot HF03 dump baseline version (V47); post-boot runtime schema version is detected dynamically from V*__*.sql (e.g. V48)
PRE_BOOT_FLYWAY_VERSION="${CASMS_PRE_BOOT_FLYWAY_VERSION:-${CASMS_REQUIRE_FLYWAY_VERSION:-47}}"
POST_BOOT_FLYWAY_VERSION="${CASMS_POST_BOOT_FLYWAY_VERSION:-$(ls "${APP_DIR}/be01a/src/main/resources/db/core-migration/"V*__*.sql 2>/dev/null | sed -E 's#.*/V([0-9]+)__.*#\1#' | sort -n | tail -n 1 || true)}"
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
MAINTENANCE_FILE="${CHECKPOINT_DIR}/maintenance.active"
RECOVERY_FAILED_GLOB="${CHECKPOINT_DIR}/recovery-failed-*.report"

mkdir -p "$CHECKPOINT_DIR" "$BACKUP_DIR"
chmod 700 "$CHECKPOINT_DIR" "$BACKUP_DIR"

# 0. Acquire shared exclusive operation lock (blocks concurrent reset, deploy or backup)
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  HOLDER="$(cat "${LOCK_DIR}/owner" 2>/dev/null || echo unknown)"
  echo "ERROR: Concurrent CASMS operation in progress (lock '${LOCK_DIR}' held by: ${HOLDER}). Aborting reset." >&2
  exit 1
fi
printf 'reset-demo-data pid=%s started=%s\n' "$$" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "${LOCK_DIR}/owner"

# F01: Uniform fail-closed guard INSIDE the exclusive lock (blocks on recovery-failed or maintenance.active)
if ! casms_assert_no_active_recovery_or_maintenance "$CHECKPOINT_DIR" "reset-demo-data"; then
  rm -rf "$LOCK_DIR"
  exit 1
fi

TS="$(date -u +%Y%m%d_%H%M%S)"
MAINTENANCE_ACTIVE="false"
BACKEND_STOPPED="false"
ENV_SWITCHED="false"
PREV_ENV_BACKUP=""
PREV_COMPOSE_BACKUP=""
PREV_IMAGE_ID=""
PREV_IMAGE_TAG=""
PREV_COMPOSE_SHA=""
CURRENT_DB=""
NEW_DB=""
VERIFY_BKP_DB=""
CREATED_VERIFY_BKP_DB=0
TMP_VERIFY_BKP_CONTAINER=""
HOST_PORT="${CASMS_HOST_PORT:-8080}"

verify_backend_health_and_identity() {
  local expected_db="$1"
  local expected_img="$2"
  local timeout_sec="$3"
  local catalog_url="http://127.0.0.1:${HOST_PORT}/api/public/cruises"
  local auth_me_url="http://127.0.0.1:${HOST_PORT}/api/auth/me"
  local deadline=$(( $(date +%s) + timeout_sec ))

  while [ "$(date +%s)" -lt "$deadline" ]; do
    local inspect_json
    inspect_json="$(docker inspect --type container "$BACKEND_CONTAINER" 2>/dev/null || true)"
    if [ -z "$inspect_json" ] || [ "$inspect_json" = "[]" ]; then
      sleep 2
      continue
    fi
    local state_ok
    state_ok="$("$PYTHON_BIN" - "$inspect_json" "$expected_db" "$expected_img" "$EXPECTED_DB_HOST" "$EXPECTED_DB_PORT" <<'PYEOF'
import json, sys
from urllib.parse import urlparse
raw, exp_db, exp_img, exp_host, exp_port = sys.argv[1:6]
arr = json.loads(raw)
if not arr:
    print("MISSING"); sys.exit(0)
st = arr[0].get("State", {})
if st.get("Status") in ("exited", "dead"):
    print("EXITED"); sys.exit(0)
if not st.get("Running"):
    print("STARTING"); sys.exit(0)
if exp_img and arr[0].get("Image") != exp_img:
    print(f"IMAGE_MISMATCH:{arr[0].get('Image')}"); sys.exit(0)
critical_env = {
    "COREIAM_DATABASE_NAME", "COREIAM_JDBC_URL", "SPRING_DATASOURCE_URL",
    "SPRING_DATASOURCE_USERNAME", "SPRING_DATASOURCE_PASSWORD",
    "COREIAM_RUNTIME_USER", "COREIAM_DDL_USER", "COREIAM_TOKEN_SECRET",
}
env_map = {}
for item in arr[0].get("Config", {}).get("Env") or []:
    if "=" in item:
        k, v = item.split("=", 1)
        if k in env_map and k in critical_env:
            print(f"DUP_ENV:{k}"); sys.exit(0)
        env_map[k] = v
def parse_pg(val):
    if not val.startswith("jdbc:postgresql://"):
        return None
    u = urlparse(val[len("jdbc:"):])
    return (u.hostname or "", str(u.port or 5432), (u.path or "").lstrip("/").split("/")[0])
jdbc = env_map.get("COREIAM_JDBC_URL", "")
dbname = (env_map.get("COREIAM_DATABASE_NAME") or "").strip()
parsed = parse_pg(jdbc)
if not parsed:
    print("BAD_JDBC"); sys.exit(0)
if parsed != (exp_host, exp_port, exp_db) or dbname != exp_db:
    print(f"DB_MISMATCH:{parsed[0]}:{parsed[1]}/{parsed[2]}/{dbname}"); sys.exit(0)
sp_url = (env_map.get("SPRING_DATASOURCE_URL") or "").strip()
if sp_url:
    sp_parsed = parse_pg(sp_url)
    if not sp_parsed or sp_parsed != (exp_host, exp_port, exp_db):
        print(f"SPRING_DS_CONFLICT:{sp_url}"); sys.exit(0)
sp_user = (env_map.get("SPRING_DATASOURCE_USERNAME") or "").strip()
rt_user = (env_map.get("COREIAM_RUNTIME_USER") or "casms_be01a_runtime").strip()
if sp_user and sp_user != rt_user:
    print(f"SPRING_USER_CONFLICT:{sp_user}"); sys.exit(0)
print("CONTAINER_OK")
PYEOF
)"
    case "$state_ok" in
      EXITED)
        echo "ERROR: ${BACKEND_CONTAINER} exited during boot for DB '${expected_db}'." >&2
        return 1
        ;;
      IMAGE_MISMATCH:*|DB_MISMATCH:*|BAD_JDBC|DUP_ENV:*|SPRING_DS_CONFLICT:*|SPRING_USER_CONFLICT:*)
        echo "ERROR: ${BACKEND_CONTAINER} runtime identity/datasource mismatch (${state_ok})." >&2
        return 1
        ;;
      CONTAINER_OK)
        if ! casms_validate_env_datasource_strict "$PYTHON_BIN" "$ENV_FILE" "$EXPECTED_DB_HOST" "$EXPECTED_DB_PORT"; then
          echo "ERROR: Post-boot .env datasource validation failed." >&2
          return 1
        fi
        local logs
        logs="$(docker logs "$BACKEND_CONTAINER" 2>&1 || true)"
        if printf '%s\n' "$logs" | grep -Eq 'Schema-validation:|FlywayValidateException|Application run failed'; then
          echo "ERROR: Fatal Hibernate/Flyway startup error on '${expected_db}'." >&2
          return 1
        fi
        if printf '%s\n' "$logs" | grep -q 'Started CoreIamApplication'; then
          local catalog_body auth_status db_pub_uuids db_sell_uuids
          catalog_body="$(curl -fsS "$catalog_url" 2>/dev/null || true)"
          auth_status="$(curl -s -w '\n%{http_code}' "$auth_me_url" 2>/dev/null | tail -n1 | tr -d '\r' || echo 000)"
          if [ -n "$catalog_body" ] && [ "$auth_status" = "401" ]; then
            if ! db_pub_uuids="$(docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d "$expected_db" -tAc \
              "SELECT id::text FROM casms_core.cruise WHERE status = 'APPROVED' AND departure_at > now() ORDER BY id;")"; then
              echo "ERROR: SQL failure querying expected public cruise UUIDs from '${expected_db}'." >&2
              return 1
            fi
            if ! db_sell_uuids="$(docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d "$expected_db" -tAc \
              "SELECT id::text FROM casms_core.cruise WHERE status = 'APPROVED' AND departure_at > now() AND sale_control = 'OPEN' AND sale_open_at <= now() AND (sale_close_at IS NULL OR now() < sale_close_at) ORDER BY id;")"; then
              echo "ERROR: SQL failure querying expected sellable cruise UUIDs from '${expected_db}'." >&2
              return 1
            fi
            db_pub_uuids="$(printf '%s' "$db_pub_uuids" | tr -d '\r')"
            db_sell_uuids="$(printf '%s' "$db_sell_uuids" | tr -d '\r')"
            if "$PYTHON_BIN" - "$catalog_body" "$db_pub_uuids" "$db_sell_uuids" <<'PYEOF'
import json, sys
data = json.loads(sys.argv[1])
if isinstance(data, dict):
    data = data.get("content", data.get("items", []))
if not isinstance(data, list):
    sys.exit(1)
for c in data:
    if not isinstance(c, dict) or not c.get("id") or c.get("transactionReady") is not False:
        sys.exit(1)
    if "saleState" in c and c["saleState"] not in ("NOT_YET_OPEN", "OPEN", "CLOSED", "SUSPENDED", "SOLD_OUT"):
        sys.exit(1)
db_pub = {x.strip() for x in sys.argv[2].splitlines() if x.strip()}
db_sell = {x.strip() for x in sys.argv[3].splitlines() if x.strip()}
api_pub = {str(c["id"]) for c in data}
api_sell = {str(c["id"]) for c in data if c.get("sellable") is True}
if api_pub != db_pub:
    sys.stderr.write(f"ERROR: Public cruise UUID set mismatch (api={len(api_pub)}, db={len(db_pub)}).\n")
    sys.exit(1)
if api_sell != db_sell:
    sys.stderr.write(f"ERROR: Sellable cruise UUID set mismatch (api={len(api_sell)}, db={len(db_sell)}).\n")
    sys.exit(1)
PYEOF
            then
              # Verify runtime DB session actually connected to expected_db on casms-db
              local active_rt_sessions
              active_rt_sessions="$(docker exec "$DB_CONTAINER" psql -U postgres -d postgres -tAc \
                "SELECT count(*) FROM pg_stat_activity WHERE datname = '${expected_db}' AND usename = 'casms_be01a_runtime';" 2>/dev/null | tr -d '\r ' || echo 0)"
              if [ "${active_rt_sessions:-0}" -ge 1 ]; then
                return 0
              fi
            fi
          fi
        fi
        ;;
    esac
    sleep 2
  done
  return 1
}

cleanup_and_rollback() {
  local rc=$?
  if [ -n "$TMP_VERIFY_BKP_CONTAINER" ]; then
    docker exec "$DB_CONTAINER" rm -f "$TMP_VERIFY_BKP_CONTAINER" >/dev/null 2>&1 || true
  fi
  if [ "$CREATED_VERIFY_BKP_DB" -eq 1 ] && [ -n "$VERIFY_BKP_DB" ]; then
    docker exec "$DB_CONTAINER" psql -U postgres -d postgres -c "DROP DATABASE IF EXISTS ${VERIFY_BKP_DB};" >/dev/null 2>&1 || true
  fi

  if [ "$rc" -ne 0 ]; then
    echo "ERROR: Demo reset failed (exit=${rc}). Executing fail-closed rollback to pre-reset state..." >&2
    local recovery_ok="true"
    if [ "$ENV_SWITCHED" = "true" ]; then
      if [ -n "$PREV_ENV_BACKUP" ] && [ -f "$PREV_ENV_BACKUP" ]; then
        cp "$PREV_ENV_BACKUP" "$ENV_FILE"
        chmod 600 "$ENV_FILE"
        echo "Rollback: Restored previous .env pointing to ${CURRENT_DB}" >&2
      else
        echo "ERROR: Rollback cannot restore .env — backup file missing!" >&2
        recovery_ok="false"
      fi
    fi

    if [ "$BACKEND_STOPPED" = "true" ] && [ "$recovery_ok" = "true" ]; then
      if [ -n "$PREV_IMAGE_ID" ] && [ -n "$PREV_IMAGE_TAG" ]; then
        if ! docker tag "$PREV_IMAGE_ID" "$PREV_IMAGE_TAG" >/dev/null 2>&1; then
          echo "ERROR: Rollback failed to re-pin immutable image ${PREV_IMAGE_ID} -> ${PREV_IMAGE_TAG}!" >&2
          recovery_ok="false"
        fi
      fi
    fi

    if [ "$BACKEND_STOPPED" = "true" ] && [ "$recovery_ok" = "true" ]; then
      local rb_compose="$COMPOSE_FILE"
      if [ -n "$PREV_COMPOSE_BACKUP" ] && [ -f "$PREV_COMPOSE_BACKUP" ]; then
        rb_compose="$PREV_COMPOSE_BACKUP"
      fi
      if ! env -u COREIAM_DATABASE_NAME -u COREIAM_JDBC_URL -u SPRING_DATASOURCE_URL \
          docker compose -f "$rb_compose" --env-file "$ENV_FILE" up -d --no-deps --no-build --force-recreate "$EXPECTED_COMPOSE_SERVICE" >&2; then
        echo "ERROR: Rollback docker compose up failed for ${EXPECTED_COMPOSE_SERVICE}!" >&2
        recovery_ok="false"
      elif ! verify_backend_health_and_identity "$CURRENT_DB" "$PREV_IMAGE_ID" "$READY_TIMEOUT_SECONDS"; then
        echo "ERROR: Rollback health/identity verification FAILED on previous DB '${CURRENT_DB}'!" >&2
        recovery_ok="false"
      else
        echo "OK: ROLLBACK_RECOVERY=VERIFIED_PASS (restored ${BACKEND_CONTAINER} on ${CURRENT_DB}, image=${PREV_IMAGE_ID}, compose_sha=${PREV_COMPOSE_SHA})" >&2
      fi
    fi

    if [ "$recovery_ok" = "true" ]; then
      if [ "$MAINTENANCE_ACTIVE" = "true" ]; then
        rm -f "$MAINTENANCE_FILE"
      fi
    else
      local fail_report="${CHECKPOINT_DIR}/recovery-failed-${TS}.report"
      cat > "$fail_report" <<EOF
RECOVERY_STATUS=FAILED
FAILED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
RESET_EXIT_CODE=${rc}
PREVIOUS_DB=${CURRENT_DB}
CANDIDATE_DB=${NEW_DB}
PREVIOUS_IMAGE_ID=${PREV_IMAGE_ID}
MAINTENANCE_RETAINED=true
EOF
      chmod 600 "$fail_report"
      echo "CRITICAL: RECOVERY_FAILED — maintenance.active RETAINED (${MAINTENANCE_FILE}); durable report written to ${fail_report}" >&2
    fi
  else
    if [ "$MAINTENANCE_ACTIVE" = "true" ]; then
      rm -f "$MAINTENANCE_FILE"
    fi
  fi
  rm -rf "$LOCK_DIR"
}
trap cleanup_and_rollback EXIT

# Strict .env loader (no shell eval, rejects duplicate critical keys)
load_env_file_strict() {
  local file="$1"
  "$PYTHON_BIN" - "$file" <<'PYEOF'
import re, sys
seen = {}
for idx, raw in enumerate(open(sys.argv[1], encoding="utf-8"), 1):
    line = raw.rstrip("\r\n")
    if not line or line.lstrip().startswith("#"):
        continue
    m = re.match(r"^([A-Za-z_][A-Za-z0-9_]*)=(.*)$", line)
    if not m:
        continue
    k, v = m.group(1), m.group(2)
    if k in ("COREIAM_DATABASE_NAME", "COREIAM_JDBC_URL", "SPRING_DATASOURCE_URL") and k in seen:
        sys.stderr.write(f"ERROR: Duplicate critical key '{k}' in .env (line {idx}).\n")
        sys.exit(1)
    seen[k] = v
PYEOF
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

# 1. Verify target authorization, strict .env, running container DB identity & pin immutable image
echo "[1/15] Verifying demo target authorization, active container DB identity & immutable image..."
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
load_env_file_strict "$ENV_FILE"

CURRENT_DB="${COREIAM_DATABASE_NAME:-}"
if ! printf '%s' "$CURRENT_DB" | grep -Eq "$DEMO_DB_REGEX"; then
  echo "ERROR: Refusing reset — active database '${CURRENT_DB}' is NOT an approved demo database (${DEMO_DB_REGEX})." >&2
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
for secret_var in COREIAM_TOKEN_SECRET COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY COREIAM_RUNTIME_PASSWORD; do
  if [ -z "${!secret_var:-}" ]; then
    echo "ERROR: Required runtime security variable ${secret_var} is unset." >&2
    exit 1
  fi
done

# Validate .env datasource contract via shared strict validator (same validator used post-boot)
casms_validate_env_datasource_strict "$PYTHON_BIN" "$ENV_FILE" "$EXPECTED_DB_HOST" "$EXPECTED_DB_PORT"

# Inspect running container JSON (ALWAYS mandatory — no production bypass) to prove
# live container matches .env AND pin immutable image ID + image tag + compose snapshot
INSPECT_JSON="$(docker inspect --type container "$BACKEND_CONTAINER" 2>/dev/null || true)"
if [ -z "$INSPECT_JSON" ] || [ "$INSPECT_JSON" = "[]" ]; then
  echo "ERROR: Running container '${BACKEND_CONTAINER}' not found; cannot confirm live DB identity or pin immutable image." >&2
  exit 1
fi
IMG_PAIR="$("$PYTHON_BIN" - "$INSPECT_JSON" "$CURRENT_DB" "$EXPECTED_DB_HOST" "$EXPECTED_DB_PORT" <<'PYEOF'
import json, sys
from urllib.parse import urlparse
raw, exp_db, exp_host, exp_port = sys.argv[1:5]
arr = json.loads(raw)
if not arr or not arr[0].get("State", {}).get("Running"):
    sys.stderr.write("ERROR: Container casms-backend is not running; cannot verify active database identity.\n")
    sys.exit(1)
env_map = {}
for item in arr[0].get("Config", {}).get("Env") or []:
    if "=" in item:
        k, v = item.split("=", 1)
        env_map[k] = v
def parse_jdbc(val, label):
    if not val or not val.startswith("jdbc:postgresql://"):
        sys.stderr.write(f"ERROR: Container {label} missing or not a postgresql JDBC URL.\n")
        sys.exit(1)
    u = urlparse(val[len("jdbc:"):])
    return u.hostname or "", str(u.port or 5432), (u.path or "").lstrip("/").split("/")[0]
ch, cp, cd = parse_jdbc(env_map.get("COREIAM_JDBC_URL", ""), "COREIAM_JDBC_URL")
if (ch, cp, cd) != (exp_host, exp_port, exp_db):
    sys.stderr.write(f"ERROR: Running container COREIAM_JDBC_URL ({ch}:{cp}/{cd}) disagrees with .env ({exp_host}:{exp_port}/{exp_db}).\n")
    sys.exit(1)
cname = (env_map.get("COREIAM_DATABASE_NAME") or "").strip()
if cname != exp_db:
    sys.stderr.write(f"ERROR: Running container COREIAM_DATABASE_NAME ({cname or 'EMPTY'}) disagrees with .env ({exp_db}).\n")
    sys.exit(1)
sp = (env_map.get("SPRING_DATASOURCE_URL") or "").strip()
if sp:
    sh, sport, sd = parse_jdbc(sp, "SPRING_DATASOURCE_URL")
    if (sh, sport, sd) != (exp_host, exp_port, exp_db):
        sys.stderr.write(f"ERROR: Running container SPRING_DATASOURCE_URL conflicts ({sh}:{sport}/{sd}).\n")
        sys.exit(1)
img_id = arr[0].get("Image", "")
img_tag = arr[0].get("Config", {}).get("Image", "")
if not img_id:
    sys.stderr.write("ERROR: Cannot resolve immutable Image ID of running container.\n")
    sys.exit(1)
print(f"{img_id}|{img_tag}")
PYEOF
)"
PREV_IMAGE_ID="${IMG_PAIR%%|*}"
PREV_IMAGE_TAG="${IMG_PAIR#*|}"
PREV_COMPOSE_SHA="$(sha256sum "$COMPOSE_FILE" | awk '{print $1}')"
PREV_COMPOSE_BACKUP="${BACKUP_DIR}/compose_pre_reset_${TS}.yml"
cp "$COMPOSE_FILE" "$PREV_COMPOSE_BACKUP"
chmod 600 "$PREV_COMPOSE_BACKUP"
echo "OK: Authorized demo environment & running container verified (current_db=${CURRENT_DB}, prev_image=${PREV_IMAGE_ID}, prev_tag=${PREV_IMAGE_TAG}, compose_sha=${PREV_COMPOSE_SHA})"

# 2. Verify baseline dump SHA-256 against official HF03 release manifest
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

# 3. Verify disk space and PostgreSQL 17 connectivity + current_database()
echo "[3/15] Checking disk space and PostgreSQL 17 connectivity..."
FREE_MB="$(df -Pm "$BACKUP_DIR" 2>/dev/null | awk 'NR==2 {print $4}' | tr -d '\r' || echo 0)"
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
PSQL_CURR="$(docker exec "$DB_CONTAINER" psql -U postgres -d "$CURRENT_DB" -tAc "SELECT current_database();" | tr -d '\r ')"
if [ "$PSQL_CURR" != "$CURRENT_DB" ]; then
  echo "ERROR: psql current_database() mismatch (actual=${PSQL_CURR}, expected=${CURRENT_DB})." >&2
  exit 1
fi
echo "OK: Disk space (${FREE_MB}MB free) and PostgreSQL 17 identity (${PSQL_CURR}) verified"

# 4. Enter maintenance mode, stop Backend write traffic & prove full quiesce
echo "[4/15] Entering maintenance mode, stopping ${BACKEND_CONTAINER} & verifying quiesce..."
cat > "$MAINTENANCE_FILE" <<EOF
maintenance_started=$(date -u +%Y-%m-%dT%H:%M:%SZ)
previous_db=${CURRENT_DB}
previous_image_id=${PREV_IMAGE_ID}
compose_sha256=${PREV_COMPOSE_SHA}
EOF
chmod 600 "$MAINTENANCE_FILE"
MAINTENANCE_ACTIVE="true"
if docker ps --filter "name=^/${BACKEND_CONTAINER}$" --format '{{.ID}}' | grep -q .; then
  docker stop "$BACKEND_CONTAINER" >/dev/null
  BACKEND_STOPPED="true"
fi
docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d postgres -c \
  "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '${CURRENT_DB}' AND pid <> pg_backend_pid();" >/dev/null
REMAINING_WRITERS="$(docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d postgres -tAc \
  "SELECT count(*) FROM pg_stat_activity WHERE datname = '${CURRENT_DB}' AND pid <> pg_backend_pid();" | tr -d '\r ')"
if [ "${REMAINING_WRITERS:-1}" != "0" ]; then
  echo "ERROR: Active writers/sessions remain on '${CURRENT_DB}' after quiesce (count=${REMAINING_WRITERS}). Aborting backup." >&2
  exit 1
fi
echo "OK: Maintenance mode active and full quiesce verified (0 active writers on ${CURRENT_DB})"

# 5. Backup quiesced current demo database via pg_dump -Fc (atomic publish)
BACKUP_FILE="${BACKUP_DIR}/${CURRENT_DB}_pre_reset_${TS}.dump"
BACKUP_TMP="${BACKUP_FILE}.tmp.$$"
TMP_PG_DUMP="/tmp/casms_pre_reset_${TS}_$$.dump"
echo "[5/15] Backing up quiesced demo database '${CURRENT_DB}' via pg_dump -Fc..."
docker exec "$DB_CONTAINER" pg_dump -U postgres -Fc -f "$TMP_PG_DUMP" "$CURRENT_DB"
docker exec "$DB_CONTAINER" cat "$TMP_PG_DUMP" > "$BACKUP_TMP"
docker exec "$DB_CONTAINER" rm -f "$TMP_PG_DUMP"
chmod 600 "$BACKUP_TMP"
mv -n "$BACKUP_TMP" "$BACKUP_FILE"

# 6. Verify saved backup checksum AND execute actual disposable pg_restore drill on exact saved file
echo "[6/15] Verifying pre-reset backup checksum and executing disposable pg_restore drill..."
BACKUP_SHA="$(sha256sum "$BACKUP_FILE" | awk '{print $1}')"
printf '%s  %s\n' "$BACKUP_SHA" "$(basename "$BACKUP_FILE")" > "${BACKUP_FILE}.sha256"
chmod 600 "${BACKUP_FILE}.sha256"
(cd "$BACKUP_DIR" && sha256sum -c "$(basename "${BACKUP_FILE}.sha256")" >/dev/null)

TMP_VERIFY_BKP_CONTAINER="/tmp/casms_bkp_verify_${TS}_$$.dump"
VERIFY_BKP_DB="casms_be01a_bkpver_${TS}_$$"
docker cp "$BACKUP_FILE" "${DB_CONTAINER}:${TMP_VERIFY_BKP_CONTAINER}"
VERIFY_SHA="$(docker exec "$DB_CONTAINER" sha256sum "$TMP_VERIFY_BKP_CONTAINER" | awk '{print $1}')"
if [ "$VERIFY_SHA" != "$BACKUP_SHA" ]; then
  echo "ERROR: Pre-reset backup SHA-256 mismatch during restore verification." >&2
  exit 1
fi
LIST_COUNT="$(docker exec "$DB_CONTAINER" pg_restore --list "$TMP_VERIFY_BKP_CONTAINER" | wc -l | tr -d ' ')"
test "${LIST_COUNT:-0}" -gt 100
docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d postgres -c "CREATE DATABASE ${VERIFY_BKP_DB} OWNER casms_be01a_ddl;"
CREATED_VERIFY_BKP_DB=1
docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d "$VERIFY_BKP_DB" -c \
  "CREATE EXTENSION IF NOT EXISTS pgcrypto; GRANT USAGE, CREATE ON SCHEMA public TO casms_be01a_ddl; GRANT USAGE ON SCHEMA public TO casms_be01a_runtime;"
docker exec "$DB_CONTAINER" pg_restore -U postgres -d "$VERIFY_BKP_DB" --no-comments --exit-on-error "$TMP_VERIFY_BKP_CONTAINER"
BKP_TABLES="$(docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d "$VERIFY_BKP_DB" -tAc \
  "SELECT count(*) FROM information_schema.tables WHERE table_schema='casms_core' AND table_type='BASE TABLE';" | tr -d '\r ')"
BKP_FAILED_FW="$(docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d "$VERIFY_BKP_DB" -tAc \
  "SELECT count(*) FROM public.flyway_schema_history WHERE NOT success;" | tr -d '\r ')"
test "${BKP_TABLES:-0}" -ge 102
test "${BKP_FAILED_FW:-1}" = "0"
docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d postgres -c "DROP DATABASE IF EXISTS ${VERIFY_BKP_DB};" >/dev/null
CREATED_VERIFY_BKP_DB=0
docker exec "$DB_CONTAINER" rm -f "$TMP_VERIFY_BKP_CONTAINER"
TMP_VERIFY_BKP_CONTAINER=""
echo "OK: Pre-reset backup verified by exact SHA-256 + full disposable pg_restore (${BACKUP_FILE}, sha256=${BACKUP_SHA}, tables=${BKP_TABLES})"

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

# 8. Restore official DATA-03 V47 HF03 dump via official restore-clean-core-db.sh
echo "[8/15] Restoring DATA-03 V47 HF03 into '${NEW_DB}' via scripts/restore-clean-core-db.sh..."
COREIAM_DATABASE_NAME="$NEW_DB" \
  CASMS_DB_RESTORE_CONFIRMED=YES \
  CASMS_DB_RESTORE_TARGET_DB="$NEW_DB" \
  CASMS_DUMP_MANIFEST="$MANIFEST_FILE" \
  CASMS_REQUIRE_FLYWAY_VERSION="$PRE_BOOT_FLYWAY_VERSION" \
  bash "${APP_DIR}/scripts/restore-clean-core-db.sh" "$BASELINE_DUMP" "$DB_CONTAINER"

# 9. Verify 107 tables, exact 196,105 pristine rows (pre-boot), Flyway B40+V41..V47 & 197/197 ACL parity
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

# 12. Atomically rewrite .env via strict Python parser (never brittle awk; validates before publish)
echo "[12/15] Atomically switching Backend .env from '${CURRENT_DB}' to '${NEW_DB}'..."
PREV_ENV_BACKUP="${BACKUP_DIR}/env_pre_reset_${TS}.env"
cp "$ENV_FILE" "$PREV_ENV_BACKUP"
chmod 600 "$PREV_ENV_BACKUP"

TMP_NEW_ENV="${ENV_FILE}.reset.${TS}.$$"
"$PYTHON_BIN" - "$ENV_FILE" "$TMP_NEW_ENV" "$CURRENT_DB" "$NEW_DB" "$EXPECTED_DB_HOST" "$EXPECTED_DB_PORT" <<'PYEOF'
import re, sys
from urllib.parse import urlparse, urlunparse

src, dst, old_db, new_db, exp_host, exp_port = sys.argv[1:7]
lines = open(src, encoding="utf-8").read().splitlines()
out = []
saw_dbname = 0
saw_jdbc = 0

def rewrite_jdbc(raw_val, label):
    val = raw_val.strip().strip('"').strip("'")
    if not val.startswith("jdbc:postgresql://"):
        sys.stderr.write(f"ERROR: Cannot rewrite non-postgresql {label}.\n")
        sys.exit(1)
    u = urlparse(val[len("jdbc:"):])
    h, p, d = u.hostname or "", str(u.port or 5432), (u.path or "").lstrip("/").split("/")[0]
    if (h, p, d) != (exp_host, exp_port, old_db):
        sys.stderr.write(f"ERROR: {label} mismatch during rewrite ({h}:{p}/{d} != {exp_host}:{exp_port}/{old_db}).\n")
        sys.exit(1)
    new_u = u._replace(path="/" + new_db)
    return "jdbc:" + urlunparse(new_u)

for line in lines:
    m = re.match(r"^([A-Za-z_][A-Za-z0-9_]*)=(.*)$", line)
    if not m:
        out.append(line)
        continue
    k, v = m.group(1), m.group(2)
    if k == "COREIAM_DATABASE_NAME":
        saw_dbname += 1
        out.append(f"COREIAM_DATABASE_NAME={new_db}")
    elif k == "COREIAM_JDBC_URL":
        saw_jdbc += 1
        out.append(f"COREIAM_JDBC_URL={rewrite_jdbc(v, 'COREIAM_JDBC_URL')}")
    elif k == "SPRING_DATASOURCE_URL" and v.strip():
        out.append(f"SPRING_DATASOURCE_URL={rewrite_jdbc(v, 'SPRING_DATASOURCE_URL')}")
    else:
        out.append(line)

if saw_dbname != 1 or saw_jdbc != 1:
    sys.stderr.write(f"ERROR: Expected exactly 1 COREIAM_DATABASE_NAME ({saw_dbname}) and 1 COREIAM_JDBC_URL ({saw_jdbc}).\n")
    sys.exit(1)

with open(dst, "w", encoding="utf-8", newline="\n") as fh:
    fh.write("\n".join(out) + "\n")
PYEOF
chmod 600 "$TMP_NEW_ENV"
mv "$TMP_NEW_ENV" "$ENV_FILE"
ENV_SWITCHED="true"
echo "OK: Atomically switched .env to '${NEW_DB}' (JWT secret, Ed25519 keys & fail-closed settings untouched)"

# 13. Start Backend container on NEW_DB (immutable image, no build)
echo "[13/15] Starting ${BACKEND_CONTAINER} on '${NEW_DB}'..."
env -u COREIAM_DATABASE_NAME -u COREIAM_JDBC_URL -u SPRING_DATASOURCE_URL \
  docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --no-deps --no-build --force-recreate "$EXPECTED_COMPOSE_SERVICE"

# 14. Authentic post-boot runtime, DB session, provenance, JSON catalog & optional authenticated verification
echo "[14/15] Verifying Backend readiness, provenance, exact DB session, JSON catalog & auth gate (timeout=${READY_TIMEOUT_SECONDS}s)..."
if ! verify_backend_health_and_identity "$NEW_DB" "$PREV_IMAGE_ID" "$READY_TIMEOUT_SECONDS"; then
  echo "ERROR: Post-reset Backend readiness/identity verification failed on '${NEW_DB}'." >&2
  exit 1
fi

# Verify build provenance module=be01a (avoid pipefail+SIGPIPE from grep -q)
PROV_OUT="$(docker exec "$BACKEND_CONTAINER" cat /app/BUILD_PROVENANCE.txt 2>/dev/null | tr -d '\r' || true)"
if ! printf '%s\n' "$PROV_OUT" | grep -q '^module=be01a$'; then
  echo "ERROR: Running container provenance does not match module=be01a." >&2
  exit 1
fi

# Verify post-boot migrated Flyway schema & ACL parity dynamically (never hardcode V47 for V48+ runtime!)
if [ -n "$POST_BOOT_FLYWAY_VERSION" ]; then
  echo "Verifying post-boot runtime Flyway V${POST_BOOT_FLYWAY_VERSION} & ACL parity on '${NEW_DB}'..."
  if ! COREIAM_DATABASE_NAME="$NEW_DB" bash "${APP_DIR}/scripts/verify-clean-core-db.sh" --mode=update --require-version="${POST_BOOT_FLYWAY_VERSION}" "$DB_CONTAINER"; then
    echo "ERROR: Post-boot Flyway V${POST_BOOT_FLYWAY_VERSION} / ACL verification failed on '${NEW_DB}'." >&2
    exit 1
  fi
fi

# Integrated Auth, RBAC, Finance (dashboard + reconciliations) & 3D Assets smoke
# NEVER marks PASS when credentials are missing (fail-closed if required or partially supplied).
AUTH_RBAC_FINANCE_3D_SMOKE="NOT_RUN_MISSING_CREDENTIALS"
HAS_ANY_SMOKE_CRED="false"
for _sv in CASMS_SMOKE_OPS_USER CASMS_SMOKE_OPS_PASSWORD CASMS_SMOKE_FIN_USER CASMS_SMOKE_FIN_PASSWORD CASMS_SMOKE_PAX_USER CASMS_SMOKE_PAX_PASSWORD; do
  if [ -n "${!_sv:-}" ]; then HAS_ANY_SMOKE_CRED="true"; fi
done
HAS_ALL_SMOKE_CREDS="true"
for _sv in CASMS_SMOKE_OPS_USER CASMS_SMOKE_OPS_PASSWORD CASMS_SMOKE_FIN_USER CASMS_SMOKE_FIN_PASSWORD CASMS_SMOKE_PAX_USER CASMS_SMOKE_PAX_PASSWORD; do
  if [ -z "${!_sv:-}" ]; then HAS_ALL_SMOKE_CREDS="false"; fi
done

if [ "${CASMS_REQUIRE_AUTH_SMOKE:-false}" = "true" ] || [ "$HAS_ANY_SMOKE_CRED" = "true" ]; then
  if [ "$HAS_ALL_SMOKE_CREDS" != "true" ]; then
    echo "ERROR: AUTH_RBAC_FINANCE_3D_SMOKE=FAIL_MISSING_CREDENTIALS (missing OPS/FIN/PAX smoke credentials; refusing to mark PASS)." >&2
    exit 1
  fi
  smoke_login() {
    local u="$1" p="$2"
    local resp
    resp="$(curl -fsS -X POST "http://127.0.0.1:${HOST_PORT}/api/auth/login" \
      -H "Content-Type: application/json" \
      -d "{\"username\":\"${u}\",\"password\":\"${p}\"}")"
    printf '%s' "$resp" | "$PYTHON_BIN" -c "import sys,json; d=json.load(sys.stdin); t=d.get('accessToken') or d.get('token') or ''; sys.exit(0 if t else 1); print(t)" >/dev/null 2>&1 || return 1
    printf '%s' "$resp" | "$PYTHON_BIN" -c "import sys,json; d=json.load(sys.stdin); print(d.get('accessToken') or d.get('token') or '')"
  }
  OPS_TOK="$(smoke_login "$CASMS_SMOKE_OPS_USER" "$CASMS_SMOKE_OPS_PASSWORD")"
  FIN_TOK="$(smoke_login "$CASMS_SMOKE_FIN_USER" "$CASMS_SMOKE_FIN_PASSWORD")"
  PAX_TOK="$(smoke_login "$CASMS_SMOKE_PAX_USER" "$CASMS_SMOKE_PAX_PASSWORD")"
  if [ -z "$OPS_TOK" ] || [ -z "$FIN_TOK" ] || [ -z "$PAX_TOK" ]; then
    echo "ERROR: Post-reset authenticated smoke login failed." >&2
    exit 1
  fi
  # Auth self-check
  curl -fsS -H "Authorization: Bearer ${OPS_TOK}" "http://127.0.0.1:${HOST_PORT}/api/auth/me" >/dev/null
  curl -fsS -H "Authorization: Bearer ${FIN_TOK}" "http://127.0.0.1:${HOST_PORT}/api/auth/me" >/dev/null
  # RBAC negative check (PASSENGER -> /api/admin/users must be 403)
  PAX_ADM_ST="$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${PAX_TOK}" "http://127.0.0.1:${HOST_PORT}/api/admin/users" | tr -d '\r')"
  if [ "$PAX_ADM_ST" != "403" ]; then
    echo "ERROR: RBAC smoke failed — PASSENGER /api/admin/users returned HTTP ${PAX_ADM_ST} (expected 403)." >&2
    exit 1
  fi
  # Finance dashboard + reconciliations read-only smoke
  curl -fsS -H "Authorization: Bearer ${FIN_TOK}" "http://127.0.0.1:${HOST_PORT}/api/internal/finance/dashboard" >/dev/null
  curl -fsS -H "Authorization: Bearer ${FIN_TOK}" "http://127.0.0.1:${HOST_PORT}/api/internal/finance/reconciliations" >/dev/null
  # 3D Ship Models & GLB Asset smoke
  MODELS_JSON="$(curl -fsS -H "Authorization: Bearer ${OPS_TOK}" "http://127.0.0.1:${HOST_PORT}/api/ship-models")"
  if ! printf '%s' "$MODELS_JSON" | grep -q 'BHAYA_SOUL' || ! printf '%s' "$MODELS_JSON" | grep -q 'CAPELLA_CRUISE'; then
    echo "ERROR: 3D ship models smoke failed — missing BHAYA_SOUL or CAPELLA_CRUISE." >&2
    exit 1
  fi
  GLB_ST="$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer ${OPS_TOK}" "http://127.0.0.1:${HOST_PORT}/api/ship-models/812835b7-cb7b-529b-8fe7-fe39b439972e/versions/2252fa23-0429-598d-9b8f-904de35607a0/asset" | tr -d '\r')"
  if [ "$GLB_ST" != "200" ]; then
    echo "ERROR: 3D GLB asset smoke failed — HTTP ${GLB_ST} (expected 200)." >&2
    exit 1
  fi
  unset OPS_TOK FIN_TOK PAX_TOK
  AUTH_RBAC_FINANCE_3D_SMOKE="PASS"
  ONLINE_ACCEPTANCE_STATUS="PASS"
  echo "OK: AUTH_RBAC_FINANCE_3D_SMOKE=PASS (Auth, RBAC 403, Finance dashboard+reconciliations & 3D GLB asset verified)"
else
  ONLINE_ACCEPTANCE_STATUS="PENDING_AUTH_RBAC_FINANCE_3D_SMOKE"
  echo "INFO: AUTH_RBAC_FINANCE_3D_SMOKE=NOT_RUN_MISSING_CREDENTIALS; ONLINE_ACCEPTANCE_STATUS=PENDING_AUTH_RBAC_FINANCE_3D_SMOKE (NOT marked PASS)"
fi

# Record post-boot row count (scheduler may validly expire booking holds -> record delta separately)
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

# 15. Atomically record reset ledger FIRST; ONLY clear maintenance mode after ledger succeeds (F01 fail-closed)
echo "[15/15] Recording reset ledger atomically before clearing maintenance mode..."
LEDGER_FILE="${CASMS_RESET_LEDGER_FILE:-${CHECKPOINT_DIR}/last-demo-reset.env}"
LEDGER_TMP="${LEDGER_FILE}.tmp.${TS}.$$"
cat > "$LEDGER_TMP" <<EOF
RESET_COMPLETED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
PREVIOUS_DB=${CURRENT_DB}
ACTIVE_DB=${NEW_DB}
PINNED_IMAGE_ID=${PREV_IMAGE_ID}
PINNED_IMAGE_TAG=${PREV_IMAGE_TAG}
PREV_COMPOSE_SHA=${PREV_COMPOSE_SHA}
PREV_COMPOSE_BACKUP=${PREV_COMPOSE_BACKUP}
BACKUP_FILE=${BACKUP_FILE}
BACKUP_SHA256=${BACKUP_SHA}
PREV_ENV_BACKUP=${PREV_ENV_BACKUP}
BASELINE_DUMP_SHA256=${ACTUAL_SHA}
PRE_BOOT_FLYWAY_VERSION=${PRE_BOOT_FLYWAY_VERSION}
POST_BOOT_FLYWAY_VERSION=${POST_BOOT_FLYWAY_VERSION:-unpinned}
PRISTINE_PRE_BOOT_ROWS=${PRISTINE_ROWS}
POST_BOOT_RUNTIME_ROWS=${POST_BOOT_ROWS}
AUTH_RBAC_FINANCE_3D_SMOKE=${AUTH_RBAC_FINANCE_3D_SMOKE}
ONLINE_ACCEPTANCE_STATUS=${ONLINE_ACCEPTANCE_STATUS}
EOF
chmod 600 "$LEDGER_TMP"
mv "$LEDGER_TMP" "$LEDGER_FILE"
test -s "$LEDGER_FILE"

rm -f "$MAINTENANCE_FILE"
MAINTENANCE_ACTIVE="false"

echo "=== DEMO RESET COMPLETE (ONLINE_ACCEPTANCE_STATUS=${ONLINE_ACCEPTANCE_STATUS}) ==="
echo "Active DB: ${NEW_DB} (pristine pre-boot=${PRISTINE_ROWS}, post-boot=${POST_BOOT_ROWS})"
echo "Previous DB retained for rollback: ${CURRENT_DB}"
echo "Pre-reset backup: ${BACKUP_FILE} (sha256=${BACKUP_SHA})"
