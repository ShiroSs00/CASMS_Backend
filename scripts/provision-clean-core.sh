#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core — Dedicated First-Time Provisioning & Recovery Entrypoint
# Hardened for DEPLOY-01C (R01–R10):
#   --mode=preflight           : Strictly READ-ONLY host, Docker, env, DB & checkpoint check
#   --mode=prepare-demo-cutover: Guarded .env-only demo safety prep (sets ONLY
#                                COREIAM_SEPAY_ENABLED=false & COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED;
#                                requires verified backup proof + maintenance ack; zero DB/BE changes)
#   --mode=enable-demo-sepay   : Guarded SePay-only restore on active V48 demo DB (sets ONLY
#                                COREIAM_SEPAY_ENABLED=true while keeping SMTP FAIL_CLOSED, JDBC & credentials
#                                untouched; restarts ONLY casms-backend with automatic rollback on failure)
#   --mode=init                : Explicit first-time demo env & DATA-03 V47 HF03 provisioning
#   --mode=resume              : Safely resumes interrupted provisioning without regenerating
#                                valid secrets or overwriting an already-valid Clean Core DB
#   --mode=stage-candidate     : Restore-only candidate DB provisioning (never modifies .env/traffic)
#   --mode=verify              : Strictly READ-ONLY verification of env, topology & DB
# ==============================================================================

export MSYS_NO_PATHCONV=1

APP_DIR="${CASMS_APP_DIR:-/home/ubuntu/casms}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib-ops-guard.sh
source "${SCRIPT_DIR}/lib-ops-guard.sh"
PYTHON_BIN="$(casms_detect_python)"
MODE="preflight"
ENV_FILE=""
DUMP_FILE="${CASMS_BASELINE_DUMP_PATH:-/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump}"
MANIFEST_FILE="${CASMS_DUMP_MANIFEST:-${SCRIPT_DIR}/DATA03_V47_HF03_RELEASE_MANIFEST.sha256}"
COMPOSE_FILE=""
TARGET_DB_ARG=""
DB_CONTAINER="${CASMS_DB_CONTAINER:-casms-db}"
BACKEND_CONTAINER="${CASMS_BACKEND_CONTAINER:-casms-backend}"
MIN_FREE_MB="${CASMS_MIN_FREE_MB:-1024}"

# Exact historical revoked Ed25519 key IDs (DATA-03 HF03 & legacy DATA-02)
REVOKED_HISTORICAL_KEY_ID="DATA03-HISTORICAL-ED25519"
LEGACY_REVOKED_HISTORICAL_KEY_ID="DEMO-F4-HISTORICAL-ED25519"

usage() {
  cat <<'EOF'
Usage: scripts/provision-clean-core.sh --mode=<preflight|prepare-demo-cutover|enable-demo-sepay|init|resume|stage-candidate|verify> [options]

Options:
  --mode <mode>        preflight | prepare-demo-cutover | enable-demo-sepay | init | resume | stage-candidate | verify (default: preflight)
  --env-file <path>    Path to Clean Core .env file (default: <APP_DIR>/.env)
  --compose-file <p>   Path to docker-compose.yml (default: <APP_DIR>/docker-compose.yml)
  --dump-file <path>   Path to CASMS_DATA03_V47_HF03_FINAL.dump
  --manifest <path>    Path to SHA-256 manifest
  --db-name <name>     Target Clean Core demo DB name (init/resume: ^casms_be01a_(demo|data03_demo)[a-z0-9_]*$; stage-candidate: ^casms_be01a_data03_cand_[a-z0-9_]+$)
  -h, --help           Show this help

Required env vars for --mode=init, --mode=resume, and --mode=stage-candidate:
  CASMS_PROVISION_TARGET_ENV=demo
  CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO

Required env vars for --mode=prepare-demo-cutover:
  CASMS_PROVISION_TARGET_ENV=demo
  CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER
  CASMS_MAINTENANCE_ACKNOWLEDGED=YES

Required env vars for --mode=enable-demo-sepay:
  CASMS_PROVISION_TARGET_ENV=demo
  CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY
  CASMS_MAINTENANCE_ACKNOWLEDGED=YES
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --mode=*) MODE="${1#*=}"; shift ;;
    --mode) MODE="${2:?--mode requires value}"; shift 2 ;;
    --env-file=*) ENV_FILE="${1#*=}"; shift ;;
    --env-file) ENV_FILE="${2:?--env-file requires path}"; shift 2 ;;
    --compose-file=*) COMPOSE_FILE="${1#*=}"; shift ;;
    --compose-file) COMPOSE_FILE="${2:?--compose-file requires path}"; shift 2 ;;
    --dump-file=*) DUMP_FILE="${1#*=}"; shift ;;
    --dump-file) DUMP_FILE="${2:?--dump-file requires path}"; shift 2 ;;
    --manifest=*) MANIFEST_FILE="${1#*=}"; shift ;;
    --manifest) MANIFEST_FILE="${2:?--manifest requires path}"; shift 2 ;;
    --db-name=*) TARGET_DB_ARG="${1#*=}"; shift ;;
    --db-name) TARGET_DB_ARG="${2:?--db-name requires name}"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "ERROR: Unknown option: $1" >&2; usage >&2; exit 1 ;;
  esac
done

case "$MODE" in
  preflight|prepare-demo-cutover|enable-demo-sepay|init|resume|stage-candidate|verify) ;;
  *) echo "ERROR: Invalid mode '${MODE}' (expected preflight|prepare-demo-cutover|enable-demo-sepay|init|resume|stage-candidate|verify)." >&2; exit 1 ;;
esac

cd "$APP_DIR"
ENV_FILE="${ENV_FILE:-${CASMS_ENV_FILE:-${APP_DIR}/.env}}"
COMPOSE_FILE="${COMPOSE_FILE:-${CASMS_COMPOSE_FILE:-${APP_DIR}/docker-compose.yml}}"

# Read-only checkpoint dir resolution (NEVER creates directories in preflight/verify!)
resolve_checkpoint_dir_ro() {
  if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
    printf '%s' "$CASMS_CHECKPOINT_DIR"
  elif [ -d /var/backups/casms/cutover-checkpoint ]; then
    printf '%s' "/var/backups/casms/cutover-checkpoint"
  else
    printf '%s' "${HOME}/.casms-checkpoints"
  fi
}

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

detect_env_kind() {
  local file="$1"
  if [ ! -f "$file" ]; then
    echo "MISSING"
  elif grep -q '^COREIAM_DATABASE_NAME=' "$file"; then
    echo "CLEAN_CORE"
  else
    echo "LEGACY_OR_INCOMPLETE"
  fi
}

check_host_prereqs() {
  echo "[Host] Checking Docker, Compose, tools, disk & memory..."
  for tool in docker curl sha256sum awk sed grep; do
    if ! command -v "$tool" >/dev/null 2>&1; then
      echo "FAIL: Missing required CLI tool: ${tool}" >&2
      return 1
    fi
  done
  if ! docker info >/dev/null 2>&1; then
    echo "FAIL: Docker daemon is not accessible." >&2
    return 1
  fi
  if ! docker compose version >/dev/null 2>&1; then
    echo "FAIL: Docker Compose v2 plugin is not available." >&2
    return 1
  fi
  local free_mb
  free_mb="$(df -Pm "$APP_DIR" 2>/dev/null | awk 'NR==2 {print $4}' | tr -d '\r' || echo 9999)"
  if [ "${free_mb:-0}" -lt "$MIN_FREE_MB" ]; then
    echo "FAIL: Insufficient disk space (${free_mb}MB free < ${MIN_FREE_MB}MB required)." >&2
    return 1
  fi
  local mem_info="n/a"
  if command -v free >/dev/null 2>&1; then
    mem_info="$(free -m | awk '/^Mem:/ {print $2 "MB total, " $7 "MB avail"}')"
  fi
  echo "OK: Docker, Compose, CLI tools, disk (${free_mb}MB free) & memory (${mem_info}) verified"
}

validate_clean_core_env() {
  local file="$1"
  local require_demo="${2:-NO}"
  if [ ! -f "$file" ]; then
    echo "FAIL: Environment file '${file}' does not exist." >&2
    return 1
  fi
  casms_validate_env_datasource_strict "$PYTHON_BIN" "$file" "casms-db" "5432"
  load_env_file "$file"
  local missing=""
  for var in COREIAM_DATABASE_NAME COREIAM_JDBC_URL COREIAM_DDL_USER COREIAM_DDL_PASSWORD \
             COREIAM_RUNTIME_USER COREIAM_RUNTIME_PASSWORD POSTGRES_SUPERUSER_PASSWORD \
             COREIAM_TOKEN_SECRET COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID \
             COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY; do
    if [ -z "${!var:-}" ]; then
      missing="${missing} ${var}"
    fi
  done
  if [ -n "$missing" ]; then
    echo "FAIL: Incomplete Clean Core environment — missing:${missing}" >&2
    return 1
  fi
  if ! printf '%s' "${COREIAM_DATABASE_NAME}" | grep -Eq '^casms_be01a_[a-z0-9_]{1,48}$'; then
    echo "FAIL: Invalid COREIAM_DATABASE_NAME '${COREIAM_DATABASE_NAME}'" >&2
    return 1
  fi
  if [ "$require_demo" = "YES" ]; then
    if ! printf '%s' "${COREIAM_DATABASE_NAME}" | grep -Eq '^casms_be01a_(demo|data03_demo)[a-z0-9_]*$'; then
      echo "FAIL: Target database '${COREIAM_DATABASE_NAME}' is NOT an approved demo database (^casms_be01a_(demo|data03_demo)[a-z0-9_]*$). Refusing provisioning against non-demo/production target!" >&2
      return 1
    fi
    if [ "${SPRING_PROFILES_ACTIVE:-}" = "prod" ] || [ "${SPRING_PROFILES_ACTIVE:-}" = "production" ]; then
      echo "FAIL: SPRING_PROFILES_ACTIVE='${SPRING_PROFILES_ACTIVE}' is production. Refusing demo provisioning!" >&2
      return 1
    fi
  fi
  if ! printf '%s' "${COREIAM_JDBC_URL}" | grep -Eq "^jdbc:postgresql://casms-db:5432/${COREIAM_DATABASE_NAME}(\?.*)?$"; then
    echo "FAIL: Unsupported database topology in COREIAM_JDBC_URL (expected jdbc:postgresql://casms-db:5432/${COREIAM_DATABASE_NAME}). External/remote PostgreSQL is not supported by EC2 operational scripts." >&2
    return 1
  fi
  if [ "${COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID}" = "$REVOKED_HISTORICAL_KEY_ID" ] || [ "${COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID}" = "$LEGACY_REVOKED_HISTORICAL_KEY_ID" ]; then
    echo "FAIL: Refusing revoked historical Ed25519 key id '${COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID}' as active signing key." >&2
    return 1
  fi
  if [ "${COREIAM_SEPAY_ENABLED:-false}" != "false" ]; then
    if [ "$require_demo" = "YES" ]; then
      echo "FAIL: Demo/provisioning safety requires COREIAM_SEPAY_ENABLED=false." >&2
      return 1
    else
      echo "INFO: COREIAM_SEPAY_ENABLED=${COREIAM_SEPAY_ENABLED} detected in read-only mode (verify/preflight continues)."
    fi
  fi
  if [ "${COREIAM_NOTIFICATIONS_MODE:-FAIL_CLOSED}" != "FAIL_CLOSED" ]; then
    if [ "$require_demo" = "YES" ]; then
      echo "FAIL: Demo/provisioning safety requires COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED." >&2
      return 1
    else
      echo "INFO: COREIAM_NOTIFICATIONS_MODE=${COREIAM_NOTIFICATIONS_MODE} detected in read-only mode (verify/preflight continues)."
    fi
  fi
  docker compose -f "$COMPOSE_FILE" --env-file "$file" config --quiet
  echo "OK: Clean Core environment contract & Docker-local topology validated (db=${COREIAM_DATABASE_NAME})"
}

verify_dump_precheck() {
  local dump="$1"
  local manifest="$2"
  if [ ! -f "$dump" ]; then
    echo "FAIL: Official dump file not found: ${dump}" >&2
    return 1
  fi
  if [ ! -f "$manifest" ]; then
    echo "FAIL: Official SHA-256 manifest not found: ${manifest}" >&2
    return 1
  fi
  local base expected actual
  base="$(basename "$dump")"
  expected="$(awk -v f="$base" '$2 == f { print tolower($1); exit }' "$manifest" | tr -d '\r')"
  actual="$(sha256sum "$dump" | awk '{ print tolower($1) }')"
  if [ -z "$expected" ] || [ "$actual" != "$expected" ]; then
    echo "FAIL: Dump SHA-256 mismatch for ${base} before mutation! Expected=${expected:-missing}, Actual=${actual}" >&2
    return 1
  fi
  echo "OK: Pre-checked official dump SHA-256 (${actual})"
}

generate_secret_bundle() {
  if command -v openssl >/dev/null 2>&1; then
    local pem priv_b64 pub_b64 tok p1 p2 p3
    pem="$(openssl genpkey -algorithm ED25519 2>/dev/null || true)"
    if [ -n "$pem" ]; then
      priv_b64="$(printf '%s\n' "$pem" | openssl pkcs8 -topk8 -nocrypt -outform DER 2>/dev/null | base64 | tr -d '\r\n')"
      pub_b64="$(printf '%s\n' "$pem" | openssl pkey -pubout -outform DER 2>/dev/null | base64 | tr -d '\r\n')"
      unset pem
      if [ -n "$priv_b64" ] && [ -n "$pub_b64" ]; then
        tok="$(openssl rand -base64 32 | tr -d '\r\n')"
        p1="$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 28)"
        p2="$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 28)"
        p3="$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 28)"
        printf '%s|%s|%s|%s|%s|%s\n' "$p1" "$p2" "$p3" "$tok" "$priv_b64" "$pub_b64"
        return 0
      fi
    fi
  fi

  local py_bin=""
  for cand in python3 python; do
    if command -v "$cand" >/dev/null 2>&1 && "$cand" -c "import cryptography" >/dev/null 2>&1; then
      py_bin="$cand"
      break
    fi
  done

  if [ -n "$py_bin" ]; then
    "$py_bin" -c '
import base64, os, secrets, string
from cryptography.hazmat.primitives.asymmetric import ed25519
from cryptography.hazmat.primitives import serialization
alpha = string.ascii_letters + string.digits + "!@#%_-+="
def pw(n=28): return "".join(secrets.choice(alpha) for _ in range(n))
priv = ed25519.Ed25519PrivateKey.generate()
pub = priv.public_key()
priv_b64 = base64.b64encode(priv.private_bytes(serialization.Encoding.DER, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())).decode()
pub_b64 = base64.b64encode(pub.public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)).decode()
tok = base64.b64encode(os.urandom(32)).decode()
print(f"{pw()}|{pw()}|{pw()}|{tok}|{priv_b64}|{pub_b64}")
'
  else
    echo "ERROR: Neither openssl (with ED25519) nor python(cryptography) is available to generate Ed25519 keys." >&2
    return 1
  fi
}

# ==============================================================================
# MODE: preflight (strictly READ-ONLY — zero filesystem/container mutations)
# ==============================================================================
if [ "$MODE" = "preflight" ]; then
  CHECKPOINT_DIR="$(resolve_checkpoint_dir_ro)"
  echo "=== CASMS Clean Core Provisioning Preflight (READ-ONLY) ==="
  check_host_prereqs
  ENV_KIND="$(detect_env_kind "$ENV_FILE")"
  echo "[Env] File='${ENV_FILE}' status=${ENV_KIND}"
  if [ "$ENV_KIND" = "CLEAN_CORE" ]; then
    validate_clean_core_env "$ENV_FILE" "NO"
  elif [ "$ENV_KIND" = "LEGACY_OR_INCOMPLETE" ]; then
    echo "INFO: Detected Legacy or incomplete environment file at '${ENV_FILE}' (requires --mode=init with explicit confirmation)."
  else
    echo "INFO: Missing '${ENV_FILE}' (requires --mode=init with explicit confirmation)."
  fi

  BACKEND_CID="$(docker ps -a --filter "name=^/${BACKEND_CONTAINER}$" --format '{{.ID}} {{.Status}}' | head -n1 | tr -d '\r')"
  DB_CID="$(docker ps -a --filter "name=^/${DB_CONTAINER}$" --format '{{.ID}} {{.Status}}' | head -n1 | tr -d '\r')"
  PG_VOL="$(docker volume ls --filter "name=casms_pg17_data" --format '{{.Name}}' | head -n1 | tr -d '\r')"
  echo "[Containers] casms-backend=${BACKEND_CID:-none}, casms-db=${DB_CID:-none}, pg_volume=${PG_VOL:-none}"

  if [ -d "${CHECKPOINT_DIR}/legacy-cutover" ]; then
    echo "[Checkpoint] Legacy cutover checkpoint present at ${CHECKPOINT_DIR}/legacy-cutover"
  else
    echo "[Checkpoint] No legacy cutover checkpoint yet"
  fi
  if [ -f "${CHECKPOINT_DIR}/provisioning-state.env" ]; then
    echo "[Provisioning] State marker present at ${CHECKPOINT_DIR}/provisioning-state.env"
  else
    echo "[Provisioning] No provisioning state marker yet"
  fi
  echo "=== PREFLIGHT COMPLETE (NO MUTATIONS PERFORMED) ==="
  exit 0
fi

# ==============================================================================
# MODE: verify (strictly READ-ONLY gate)
# ==============================================================================
if [ "$MODE" = "verify" ]; then
  echo "=== CASMS Clean Core Provisioning Verification (READ-ONLY) ==="
  check_host_prereqs
  validate_clean_core_env "$ENV_FILE" "NO"
  bash "${SCRIPT_DIR}/verify-clean-core-db.sh" --mode=update "$DB_CONTAINER"
  echo "=== PROVISIONING VERIFICATION PASSED ==="
  exit 0
fi

# ==============================================================================
# MODE: prepare-demo-cutover (DATA-06: guarded .env-only demo safety prep)
# - Restricted to demo target, explicit PREPARE_DEMO_CUTOVER confirmation &
#   explicit maintenance acknowledgment (CASMS_MAINTENANCE_ACKNOWLEDGED=YES).
# - Requires verified pre-cutover backup/restore proof BEFORE mutating .env.
# - Acquires casms-ops.lock + enforces fail-closed recovery/maintenance guard.
# - Backs up .env (0600) and modifies ONLY:
#     COREIAM_SEPAY_ENABLED=false
#     COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED
# - Preserves all credentials byte-for-byte, never logs secrets, NEVER touches
#   PostgreSQL, NEVER restarts casms-backend, and rolls back .env on any error.
# ==============================================================================
if [ "$MODE" = "prepare-demo-cutover" ]; then
  umask 077
  echo "=== CASMS Clean Core Prepare Demo Cutover (.env safety flags ONLY) ==="
  if [ "${CASMS_PROVISION_TARGET_ENV:-}" != "demo" ]; then
    echo "ERROR: Refusing prepare-demo-cutover — CASMS_PROVISION_TARGET_ENV must be 'demo'." >&2
    exit 1
  fi
  if [ "${CASMS_PROVISION_CONFIRMATION:-}" != "PREPARE_DEMO_CUTOVER" ]; then
    echo "ERROR: Refusing prepare-demo-cutover — CASMS_PROVISION_CONFIRMATION must equal 'PREPARE_DEMO_CUTOVER'." >&2
    exit 1
  fi
  if [ "${CASMS_MAINTENANCE_ACKNOWLEDGED:-}" != "YES" ]; then
    echo "ERROR: Refusing prepare-demo-cutover — CASMS_MAINTENANCE_ACKNOWLEDGED must be 'YES' (explicit maintenance window confirmation required)." >&2
    exit 1
  fi

  check_host_prereqs
  validate_clean_core_env "$ENV_FILE" "NO"

  if ! printf '%s' "${COREIAM_DATABASE_NAME}" | grep -Eq '^casms_be01a_(demo|data03_demo)[a-z0-9_]*$'; then
    echo "ERROR: Target database '${COREIAM_DATABASE_NAME}' is NOT an approved demo database. Refusing prepare-demo-cutover!" >&2
    exit 1
  fi
  if [ "${SPRING_PROFILES_ACTIVE:-}" = "prod" ] || [ "${SPRING_PROFILES_ACTIVE:-}" = "production" ]; then
    echo "ERROR: SPRING_PROFILES_ACTIVE='${SPRING_PROFILES_ACTIVE}' is production. Refusing prepare-demo-cutover!" >&2
    exit 1
  fi

  # Verify REAL pre-cutover backup AND restore proof PASS (NOT merely .dump + .sha256 existence!):
  # Requires matching *.dump, *.dump.sha256, AND *.dump.restore-proof.env proving:
  #   RESTORE_PROOF_STATUS=PASS, SOURCE_DB==COREIAM_DATABASE_NAME, BACKUP_SHA256==actual sha256,
  #   RESTORED_TABLES>=102, RESTORED_FAILED_FW=0, RESTORED_SECDEF=0.
  BACKUP_PROOF_DIR="${CASMS_PRE_CUTOVER_BACKUP_DIR:-/var/backups/casms/pre-cutover}"
  VERIFIED_BACKUP_DUMP=""
  VERIFIED_BACKUP_SHA=""
  VERIFIED_PROOF_FILE=""
  if [ -d "$BACKUP_PROOF_DIR" ]; then
    for proof_file in $(ls -1t "${BACKUP_PROOF_DIR}"/*.dump.restore-proof.env 2>/dev/null || true); do
      cand_dump="${proof_file%.restore-proof.env}"
      sha_file="${cand_dump}.sha256"
      if [ -f "$cand_dump" ] && [ -s "$cand_dump" ] && [ -f "$sha_file" ]; then
        exp_sha="$(awk '{print tolower($1); exit}' "$sha_file" | tr -d '\r\n')"
        act_sha="$(sha256sum "$cand_dump" | awk '{print tolower($1)}')"
        if [ -n "$exp_sha" ] && [ "$act_sha" = "$exp_sha" ]; then
          if "$PYTHON_BIN" - "$proof_file" "${COREIAM_DATABASE_NAME}" "$(basename "$cand_dump")" "$act_sha" <<'PYEOF'
import sys
proof_path, exp_db, exp_file, exp_sha = sys.argv[1:5]
kv = {}
with open(proof_path, encoding="utf-8") as fh:
    for raw in fh:
        s = raw.strip()
        if not s or s.startswith("#") or "=" not in s:
            continue
        k, v = s.split("=", 1)
        kv[k.strip()] = v.strip()
if kv.get("RESTORE_PROOF_STATUS") != "PASS":
    sys.exit(1)
if kv.get("SOURCE_DB") != exp_db:
    sys.exit(1)
if kv.get("BACKUP_FILE") != exp_file:
    sys.exit(1)
if (kv.get("BACKUP_SHA256") or "").lower() != exp_sha.lower():
    sys.exit(1)
if int(kv.get("RESTORED_TABLES") or "0") < 102:
    sys.exit(1)
if kv.get("RESTORED_FAILED_FW") != "0" or kv.get("RESTORED_SECDEF") != "0":
    sys.exit(1)
PYEOF
          then
            VERIFIED_BACKUP_DUMP="$(basename "$cand_dump")"
            VERIFIED_BACKUP_SHA="$act_sha"
            VERIFIED_PROOF_FILE="$(basename "$proof_file")"
            break
          fi
        fi
      fi
    done
  fi
  if [ -z "$VERIFIED_BACKUP_DUMP" ] || [ -z "$VERIFIED_BACKUP_SHA" ] || [ -z "$VERIFIED_PROOF_FILE" ]; then
    echo "ERROR: Refusing prepare-demo-cutover — no verified pre-cutover backup/restore proof (*.dump + *.dump.sha256 + *.dump.restore-proof.env matching source_db='${COREIAM_DATABASE_NAME}' & sha256 with RESTORE_PROOF_STATUS=PASS) found under '${BACKUP_PROOF_DIR}'. Run Fleet Demo Audit & Backup Only (mode=backup-only) first." >&2
    exit 1
  fi
  echo "OK: Verified pre-cutover backup & restore proof PASS (dump=${VERIFIED_BACKUP_DUMP}, source_db=${COREIAM_DATABASE_NAME}, sha256=${VERIFIED_BACKUP_SHA}, proof=${VERIFIED_PROOF_FILE})"

  if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
    CHECKPOINT_DIR="$CASMS_CHECKPOINT_DIR"
  elif mkdir -p /var/backups/casms/cutover-checkpoint >/dev/null 2>&1 && [ -w /var/backups/casms/cutover-checkpoint ]; then
    CHECKPOINT_DIR="/var/backups/casms/cutover-checkpoint"
  else
    CHECKPOINT_DIR="${HOME}/.casms-checkpoints"
  fi
  mkdir -p "$CHECKPOINT_DIR" "${CHECKPOINT_DIR}/env-backups"
  chmod 700 "$CHECKPOINT_DIR" "${CHECKPOINT_DIR}/env-backups"

  OPS_LOCK_DIR="${CASMS_OPS_LOCK_DIR:-${CHECKPOINT_DIR}/casms-ops.lock}"
  if ! mkdir "$OPS_LOCK_DIR" 2>/dev/null; then
    LOCK_HOLDER="$(cat "${OPS_LOCK_DIR}/owner" 2>/dev/null || echo unknown)"
    echo "ERROR: Concurrent CASMS operation in progress (lock '${OPS_LOCK_DIR}' held by: ${LOCK_HOLDER}). Aborting prepare-demo-cutover." >&2
    exit 1
  fi
  printf 'provision-prepare-demo-cutover pid=%s started=%s\n' "$$" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "${OPS_LOCK_DIR}/owner"

  PREP_TS="$(date -u +%Y%m%d_%H%M%S)"
  ENV_BACKUP_FILE="${CHECKPOINT_DIR}/env-backups/env_before_prepare_demo_cutover_${PREP_TS}.env"
  TMP_PREP_ENV="${ENV_FILE}.prep.${PREP_TS}.$$"
  ENV_MODIFIED="false"

  cleanup_prepare_cutover() {
    local rc=$?
    rm -f "$TMP_PREP_ENV" 2>/dev/null || true
    if [ "$rc" -ne 0 ] && [ "$ENV_MODIFIED" = "true" ] && [ -f "$ENV_BACKUP_FILE" ]; then
      cp "$ENV_BACKUP_FILE" "$ENV_FILE"
      chmod 600 "$ENV_FILE"
      echo "ROLLBACK: Restored previous .env from ${ENV_BACKUP_FILE} after prepare-demo-cutover failure (exit=${rc})." >&2
    fi
    rm -rf "$OPS_LOCK_DIR"
  }
  trap cleanup_prepare_cutover EXIT

  casms_assert_no_active_recovery_or_maintenance "$CHECKPOINT_DIR" "provision-prepare-demo-cutover"

  # 1. Backup .env safely (0600, never print contents)
  BEFORE_ENV_SHA="$(sha256sum "$ENV_FILE" | awk '{print $1}')"
  cp "$ENV_FILE" "$ENV_BACKUP_FILE"
  chmod 600 "$ENV_BACKUP_FILE"
  echo "[1/3] Backed up .env safely to ${ENV_BACKUP_FILE} (sha256=${BEFORE_ENV_SHA}, mode=0600)"

  # 2. Atomically rewrite ONLY COREIAM_SEPAY_ENABLED=false and COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED
  echo "[2/3] Updating ONLY COREIAM_SEPAY_ENABLED=false and COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED (preserving all credentials)..."
  "$PYTHON_BIN" - "$ENV_FILE" "$TMP_PREP_ENV" <<'PYEOF'
import re, sys

src, dst = sys.argv[1:3]
targets = {
    "COREIAM_SEPAY_ENABLED": "false",
    "COREIAM_NOTIFICATIONS_MODE": "FAIL_CLOSED",
}
lines = open(src, encoding="utf-8").read().splitlines()
seen = set()
out = []
orig_other = []
new_other = []

for line in lines:
    m = re.match(r"^([A-Za-z_][A-Za-z0-9_]*)=(.*)$", line)
    if m and m.group(1) in targets:
        k = m.group(1)
        if k in seen:
            sys.stderr.write(f"ERROR: Duplicate key '{k}' detected in .env. Refusing ambiguous edit.\n")
            sys.exit(1)
        seen.add(k)
        out.append(f"{k}={targets[k]}")
    else:
        out.append(line)
        orig_other.append(line)
        new_other.append(line)

for k, v in targets.items():
    if k not in seen:
        out.append(f"{k}={v}")

if orig_other != new_other:
    sys.stderr.write("ERROR: Unexpected modification outside allowed keys.\n")
    sys.exit(1)

with open(dst, "w", encoding="utf-8", newline="\n") as fh:
    fh.write("\n".join(out) + "\n")
PYEOF
  chmod 600 "$TMP_PREP_ENV"
  mv "$TMP_PREP_ENV" "$ENV_FILE"
  ENV_MODIFIED="true"

  # 3. Validate updated .env against full demo safety gate (will auto-rollback on ANY failure)
  echo "[3/3] Validating updated .env against Clean Core demo safety contract & Compose config..."
  validate_clean_core_env "$ENV_FILE" "YES"
  AFTER_ENV_SHA="$(sha256sum "$ENV_FILE" | awk '{print $1}')"

  # Write durable rollback & audit ledger (zero secrets)
  PREP_LEDGER="${CHECKPOINT_DIR}/last-prepare-demo-cutover.env"
  cat > "$PREP_LEDGER" <<EOF
PREPARED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
TARGET_DB=${COREIAM_DATABASE_NAME}
ENV_BACKUP_FILE=${ENV_BACKUP_FILE}
BEFORE_ENV_SHA256=${BEFORE_ENV_SHA}
AFTER_ENV_SHA256=${AFTER_ENV_SHA}
BACKUP_PROOF_DUMP=${VERIFIED_BACKUP_DUMP}
BACKUP_PROOF_SHA256=${VERIFIED_BACKUP_SHA}
COREIAM_SEPAY_ENABLED=false
COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED
DATABASE_MODIFIED=false
BACKEND_RESTARTED=false
EOF
  chmod 600 "$PREP_LEDGER"

  echo "=== PREPARE DEMO CUTOVER COMPLETE ==="
  echo "Updated keys: COREIAM_SEPAY_ENABLED=false, COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED"
  echo "Env backup (rollback): ${ENV_BACKUP_FILE} (before_sha=${BEFORE_ENV_SHA}, after_sha=${AFTER_ENV_SHA})"
  echo "Database modified: false | Backend restarted: false"
  echo "Next approved sequence: preflight -> stage-candidate -> await reset approval"
  exit 0
fi

# ==============================================================================
# MODE: enable-demo-sepay (DATA-08: guarded SePay-only restore on active V48 demo DB)
# - Restricted to demo target, explicit ENABLE_DEMO_SEPAY confirmation &
#   CASMS_MAINTENANCE_ACKNOWLEDGED=YES.
# - Verifies active DB == expected V48 demo DB (default casms_be01a_data03_demo_20261229_072503),
#   Flyway V48 + ACL parity, valid backup restore-proof for active DB, ZERO open
#   transactable historical holds/instructions, and complete SePay config (no secret printing).
# - Keeps COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED, JDBC, database & all credentials untouched.
# - Backs up current .env (0600), sets ONLY COREIAM_SEPAY_ENABLED=true, restarts ONLY
#   casms-backend (--no-deps), verifies live datasource/Flyway/public/sellable/transactionReady,
#   and automatically rolls back ONLY SePay (.env backup on current DB) + restarts backend on failure.
# ==============================================================================
if [ "$MODE" = "enable-demo-sepay" ]; then
  umask 077
  echo "=== CASMS Clean Core Enable Demo SePay (SePay-only toggle on active V48 demo DB) ==="
  if [ "${CASMS_PROVISION_TARGET_ENV:-}" != "demo" ]; then
    echo "ERROR: Refusing enable-demo-sepay — CASMS_PROVISION_TARGET_ENV must be 'demo'." >&2
    exit 1
  fi
  if [ "${CASMS_PROVISION_CONFIRMATION:-}" != "ENABLE_DEMO_SEPAY" ]; then
    echo "ERROR: Refusing enable-demo-sepay — CASMS_PROVISION_CONFIRMATION must equal 'ENABLE_DEMO_SEPAY'." >&2
    exit 1
  fi
  if [ "${CASMS_MAINTENANCE_ACKNOWLEDGED:-}" != "YES" ]; then
    echo "ERROR: Refusing enable-demo-sepay — CASMS_MAINTENANCE_ACKNOWLEDGED must be 'YES' (explicit maintenance window confirmation required)." >&2
    exit 1
  fi

  check_host_prereqs

  if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
    CHECKPOINT_DIR="$CASMS_CHECKPOINT_DIR"
  elif mkdir -p /var/backups/casms/cutover-checkpoint >/dev/null 2>&1 && [ -w /var/backups/casms/cutover-checkpoint ]; then
    CHECKPOINT_DIR="/var/backups/casms/cutover-checkpoint"
  else
    CHECKPOINT_DIR="${HOME}/.casms-checkpoints"
  fi
  mkdir -p "$CHECKPOINT_DIR" "${CHECKPOINT_DIR}/env-backups"
  chmod 700 "$CHECKPOINT_DIR" "${CHECKPOINT_DIR}/env-backups"

  # Acquire exclusive ops lock BEFORE reading .env or querying DB/container gates
  OPS_LOCK_DIR="${CASMS_OPS_LOCK_DIR:-${CHECKPOINT_DIR}/casms-ops.lock}"
  if ! mkdir "$OPS_LOCK_DIR" 2>/dev/null; then
    LOCK_HOLDER="$(cat "${OPS_LOCK_DIR}/owner" 2>/dev/null || echo unknown)"
    echo "ERROR: Concurrent CASMS operation in progress (lock '${OPS_LOCK_DIR}' held by: ${LOCK_HOLDER}). Aborting enable-demo-sepay." >&2
    exit 1
  fi
  printf 'provision-enable-demo-sepay pid=%s started=%s\n' "$$" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "${OPS_LOCK_DIR}/owner"

  EXPECTED_ACTIVE_DB="${CASMS_EXPECTED_ACTIVE_DB:-casms_be01a_data03_demo_20261229_072503}"
  SEPAY_TS="$(date -u +%Y%m%d_%H%M%S)"
  ENV_BACKUP_FILE="${CHECKPOINT_DIR}/env-backups/env_before_enable_demo_sepay_${SEPAY_TS}.env"
  TMP_SEPAY_ENV="${ENV_FILE}.sepay.${SEPAY_TS}.$$"
  PUB_BODY_FILE=""
  ENV_MODIFIED="false"
  BACKEND_RESTARTED="false"
  LOCAL_PORT="${CASMS_HOST_PORT:-8080}"
  PUBLIC_CHECK_URL="${CASMS_PUBLIC_CHECK_URL:-http://127.0.0.1:${LOCAL_PORT}/api/public/cruises}"
  POLL_ATTEMPTS="${CASMS_SEPAY_READY_POLLS:-45}"
  POLL_SLEEP="${CASMS_SEPAY_READY_SLEEP:-2}"

  # Always clear exported .env vars before invoking docker compose so shell env NEVER overrides --env-file
  run_clean_compose_up_backend() {
    (
      while IFS= read -r v; do
        case "$v" in
          COREIAM_*|SPRING_*|CASMS_WEATHER_*|POSTGRES_*)
            unset "$v"
            ;;
        esac
      done < <(compgen -e)
      docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --no-deps "$BACKEND_CONTAINER"
    )
  }

  rollback_enable_sepay() {
    local rc=$?
    rm -f "$TMP_SEPAY_ENV" 2>/dev/null || true
    [ -n "${PUB_BODY_FILE:-}" ] && rm -f "$PUB_BODY_FILE" 2>/dev/null || true
    if [ "$rc" -ne 0 ] && [ "$ENV_MODIFIED" = "true" ] && [ -f "$ENV_BACKUP_FILE" ]; then
      echo "ROLLBACK: enable-demo-sepay failed (exit=${rc}); restoring current-DB .env backup (${ENV_BACKUP_FILE}) with COREIAM_SEPAY_ENABLED=false..." >&2
      local rb_fail_reason=""
      if ! cp "$ENV_BACKUP_FILE" "$ENV_FILE" || ! chmod 600 "$ENV_FILE"; then
        rb_fail_reason="failed to restore .env backup"
      elif [ "$BACKEND_RESTARTED" = "true" ]; then
        if ! run_clean_compose_up_backend >&2; then
          rb_fail_reason="rollback docker compose up failed"
        else
          local rb_ready="false"
          local rb_code="000"
          local rb_tmp
          rb_tmp="$(mktemp)"
          for _ in $(seq 1 "$POLL_ATTEMPTS"); do
            rb_code="$(curl -sS -o "$rb_tmp" -w '%{http_code}' --max-time 10 "$PUBLIC_CHECK_URL" 2>/dev/null || echo 000)"
            if [ "$rb_code" = "200" ]; then
              rb_ready="true"
              break
            fi
            sleep "$POLL_SLEEP"
          done
          rm -f "$rb_tmp" 2>/dev/null || true
          local rb_running rb_env rb_db rb_jdbc rb_sepay
          rb_running="$(docker inspect --type container -f '{{.State.Running}}' "$BACKEND_CONTAINER" 2>/dev/null || echo false)"
          rb_env="$(docker inspect --type container -f '{{range .Config.Env}}{{println .}}{{end}}' "$BACKEND_CONTAINER" 2>/dev/null || true)"
          rb_db="$(printf '%s\n' "$rb_env" | awk -F= '$1=="COREIAM_DATABASE_NAME"{print $2; exit}')"
          rb_jdbc="$(printf '%s\n' "$rb_env" | awk -F= '$1=="COREIAM_JDBC_URL"{sub(/^[^=]*=/,""); print; exit}')"
          rb_sepay="$(printf '%s\n' "$rb_env" | awk -F= '$1=="COREIAM_SEPAY_ENABLED"{print $2; exit}')"
          if [ "$rb_running" != "true" ] || [ "$rb_ready" != "true" ] || [ "$rb_sepay" != "false" ] || [ "$rb_db" != "${EXPECTED_ACTIVE_DB}" ] || ! printf '%s' "${rb_jdbc}" | grep -Eq "^jdbc:postgresql://casms-db:5432/${EXPECTED_ACTIVE_DB}(\\?.*)?$"; then
            rb_fail_reason="post-rollback verification failed (running=${rb_running}, http=${rb_code}, sepay=${rb_sepay:-missing}, db=${rb_db:-missing})"
          fi
        fi
      fi
      if [ -z "$rb_fail_reason" ]; then
        echo "ROLLBACK_COMPLETE: SePay reverted on active DB '${EXPECTED_ACTIVE_DB}' (running=true, sepay=false, http=200; never switched to old database)." >&2
      else
        local recovery_report="${CHECKPOINT_DIR}/recovery-failed-enable-demo-sepay-${SEPAY_TS}.report"
        cat > "$recovery_report" <<EOF
RECOVERY_STATUS=FAILED
OPERATION=enable-demo-sepay
FAILED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
ACTIVE_DB=${EXPECTED_ACTIVE_DB}
ENV_BACKUP_FILE=${ENV_BACKUP_FILE}
REASON=${rb_fail_reason}
EOF
        chmod 600 "$recovery_report"
        echo "ROLLBACK_FAILED: ${rb_fail_reason}. Durable recovery marker written to '${recovery_report}'; subsequent operations blocked until manual recovery." >&2
      fi
    fi
    rm -rf "$OPS_LOCK_DIR"
  }
  trap rollback_enable_sepay EXIT

  casms_assert_no_active_recovery_or_maintenance "$CHECKPOINT_DIR" "provision-enable-demo-sepay"

  validate_clean_core_env "$ENV_FILE" "NO"

  if ! printf '%s' "${COREIAM_DATABASE_NAME}" | grep -Eq '^casms_be01a_(demo|data03_demo)[a-z0-9_]*$'; then
    echo "ERROR: Target database '${COREIAM_DATABASE_NAME}' is NOT an approved demo database. Refusing enable-demo-sepay!" >&2
    exit 1
  fi
  if [ "${COREIAM_DATABASE_NAME}" != "${EXPECTED_ACTIVE_DB}" ]; then
    echo "ERROR: Active .env database '${COREIAM_DATABASE_NAME}' does not match expected active V48 demo database '${EXPECTED_ACTIVE_DB}'. Refusing enable-demo-sepay!" >&2
    exit 1
  fi
  if [ "${SPRING_PROFILES_ACTIVE:-}" = "prod" ] || [ "${SPRING_PROFILES_ACTIVE:-}" = "production" ]; then
    echo "ERROR: SPRING_PROFILES_ACTIVE='${SPRING_PROFILES_ACTIVE}' is production. Refusing enable-demo-sepay!" >&2
    exit 1
  fi
  if [ "${COREIAM_NOTIFICATIONS_MODE:-FAIL_CLOSED}" != "FAIL_CLOSED" ]; then
    echo "ERROR: Expected COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED during DATA-08 SePay restore (got '${COREIAM_NOTIFICATIONS_MODE:-}'). Refusing!" >&2
    exit 1
  fi

  # Verify all 4 required SePay settings exist and are non-blank (NEVER print values!)
  MISSING_SEPAY=""
  for sk in COREIAM_SEPAY_API_KEY COREIAM_SEPAY_BANK_NAME COREIAM_SEPAY_ACCOUNT_NUMBER COREIAM_SEPAY_ACCOUNT_NAME; do
    if [ -z "${!sk:-}" ]; then
      MISSING_SEPAY="${MISSING_SEPAY} ${sk}"
    fi
  done
  if [ -n "$MISSING_SEPAY" ]; then
    echo "ERROR: Missing required SePay configuration in .env:${MISSING_SEPAY}. Refusing enable-demo-sepay!" >&2
    exit 1
  fi
  echo "OK: All 4 SePay configuration keys present (values redacted); COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED preserved."

  # Verify live running backend container currently targets the exact expected active DB & JDBC
  LIVE_BE_ENV="$(docker inspect --type container -f '{{range .Config.Env}}{{println .}}{{end}}' "$BACKEND_CONTAINER" 2>/dev/null || true)"
  LIVE_BE_DB="$(printf '%s\n' "$LIVE_BE_ENV" | awk -F= '$1=="COREIAM_DATABASE_NAME"{print $2; exit}')"
  LIVE_BE_JDBC="$(printf '%s\n' "$LIVE_BE_ENV" | awk -F= '$1=="COREIAM_JDBC_URL"{sub(/^[^=]*=/,""); print; exit}')"
  if [ "$LIVE_BE_DB" != "${EXPECTED_ACTIVE_DB}" ] || ! printf '%s' "${LIVE_BE_JDBC}" | grep -Eq "^jdbc:postgresql://casms-db:5432/${EXPECTED_ACTIVE_DB}(\\?.*)?$"; then
    echo "ERROR: Live container '${BACKEND_CONTAINER}' datasource mismatch (db='${LIVE_BE_DB:-missing}', expected='${EXPECTED_ACTIVE_DB}'). Refusing enable-demo-sepay!" >&2
    exit 1
  fi
  echo "OK: Live container '${BACKEND_CONTAINER}' verified on active DB '${LIVE_BE_DB}' (JDBC host/db matched)."

  # Verify Flyway V48 + ACL parity on active DB BEFORE toggling SePay (mandatory, non-skippable)
  REQUIRED_FW_VER="${CASMS_REQUIRED_FLYWAY_VERSION:-48}"
  COREIAM_DATABASE_NAME="${COREIAM_DATABASE_NAME}" \
    bash "${SCRIPT_DIR}/verify-clean-core-db.sh" --mode=update --require-version="${REQUIRED_FW_VER}" "${DB_CONTAINER}"
  echo "OK: Active DB '${COREIAM_DATABASE_NAME}' passed Flyway V${REQUIRED_FW_VER} & ACL verification."

  # Verify REAL backup & restore proof exists for the active DB
  BACKUP_PROOF_DIR="${CASMS_PRE_CUTOVER_BACKUP_DIR:-/var/backups/casms/pre-cutover}"
  VERIFIED_BACKUP_DUMP=""
  VERIFIED_BACKUP_SHA=""
  VERIFIED_PROOF_FILE=""
  if [ -d "$BACKUP_PROOF_DIR" ]; then
    for proof_file in $(ls -1t "${BACKUP_PROOF_DIR}"/*.dump.restore-proof.env 2>/dev/null || true); do
      cand_dump="${proof_file%.restore-proof.env}"
      sha_file="${cand_dump}.sha256"
      if [ -f "$cand_dump" ] && [ -s "$cand_dump" ] && [ -f "$sha_file" ]; then
        exp_sha="$(awk '{print tolower($1); exit}' "$sha_file" | tr -d '\r\n')"
        act_sha="$(sha256sum "$cand_dump" | awk '{print tolower($1)}')"
        if [ -n "$exp_sha" ] && [ "$act_sha" = "$exp_sha" ]; then
          if "$PYTHON_BIN" - "$proof_file" "${COREIAM_DATABASE_NAME}" "$(basename "$cand_dump")" "$act_sha" <<'PYEOF'
import sys
proof_path, exp_db, exp_file, exp_sha = sys.argv[1:5]
kv = {}
with open(proof_path, encoding="utf-8") as fh:
    for raw in fh:
        s = raw.strip()
        if not s or s.startswith("#") or "=" not in s:
            continue
        k, v = s.split("=", 1)
        kv[k.strip()] = v.strip()
if kv.get("RESTORE_PROOF_STATUS") != "PASS":
    sys.exit(1)
if kv.get("SOURCE_DB") != exp_db:
    sys.exit(1)
if kv.get("BACKUP_FILE") != exp_file:
    sys.exit(1)
if (kv.get("BACKUP_SHA256") or "").lower() != exp_sha.lower():
    sys.exit(1)
if int(kv.get("RESTORED_TABLES") or "0") < 102:
    sys.exit(1)
if kv.get("RESTORED_FAILED_FW") != "0" or kv.get("RESTORED_SECDEF") != "0":
    sys.exit(1)
PYEOF
          then
            VERIFIED_BACKUP_DUMP="$(basename "$cand_dump")"
            VERIFIED_BACKUP_SHA="$act_sha"
            VERIFIED_PROOF_FILE="$(basename "$proof_file")"
            break
          fi
        fi
      fi
    done
  fi
  if [ -z "$VERIFIED_BACKUP_DUMP" ] || [ -z "$VERIFIED_BACKUP_SHA" ] || [ -z "$VERIFIED_PROOF_FILE" ]; then
    echo "ERROR: Refusing enable-demo-sepay — no verified backup/restore proof (*.dump + *.dump.sha256 + *.dump.restore-proof.env matching source_db='${COREIAM_DATABASE_NAME}' & sha256 with RESTORE_PROOF_STATUS=PASS) found under '${BACKUP_PROOF_DIR}'. Run Fleet Demo Audit & Backup Only (mode=backup-only) first." >&2
    exit 1
  fi
  echo "OK: Verified active DB backup & restore proof PASS (dump=${VERIFIED_BACKUP_DUMP}, source_db=${COREIAM_DATABASE_NAME}, sha256=${VERIFIED_BACKUP_SHA}, proof=${VERIFIED_PROOF_FILE})"

  # Verify ZERO open transactable historical holds or active PENDING payment instructions
  OPEN_HOLDS="$(docker exec "$DB_CONTAINER" psql -U postgres -d "${COREIAM_DATABASE_NAME}" -At -c \
    "SELECT count(*) FROM casms_core.booking WHERE booking_status = 'PENDING_PAYMENT' AND hold_expires_at > now();" | tr -d '[:space:]')"
  OPEN_PENDING_PI="$(docker exec "$DB_CONTAINER" psql -U postgres -d "${COREIAM_DATABASE_NAME}" -At -c \
    "SELECT count(*) FROM casms_core.payment_instruction pi JOIN casms_core.booking b ON b.id = pi.booking_id WHERE pi.status = 'PENDING' AND (b.booking_status = 'PENDING_PAYMENT' OR pi.expires_at > now());" | tr -d '[:space:]')"
  if [ "${OPEN_HOLDS}" != "0" ] || [ "${OPEN_PENDING_PI}" != "0" ]; then
    echo "ERROR: Refusing enable-demo-sepay — detected transactable historical holds/instructions (open_holds=${OPEN_HOLDS}, open_pending_pi=${OPEN_PENDING_PI}). Expected 0/0." >&2
    exit 1
  fi
  echo "OK: Historical booking & payment_instruction safety verified (open_holds=0, open_pending_pi=0)."

  # 1. Backup current .env safely (0600, never print contents)
  BEFORE_ENV_SHA="$(sha256sum "$ENV_FILE" | awk '{print $1}')"
  cp "$ENV_FILE" "$ENV_BACKUP_FILE"
  chmod 600 "$ENV_BACKUP_FILE"
  echo "[1/4] Backed up current .env safely to ${ENV_BACKUP_FILE} (sha256=${BEFORE_ENV_SHA}, mode=0600)"

  # 2. Atomically rewrite ONLY COREIAM_SEPAY_ENABLED=true (preserving JDBC, DB, credentials & FAIL_CLOSED SMTP)
  echo "[2/4] Updating ONLY COREIAM_SEPAY_ENABLED=true (preserving JDBC, database, credentials & FAIL_CLOSED notifications)..."
  "$PYTHON_BIN" - "$ENV_FILE" "$TMP_SEPAY_ENV" <<'PYEOF'
import re, sys

src, dst = sys.argv[1:3]
lines = open(src, encoding="utf-8").read().splitlines()
seen = False
out = []
orig_other = []
new_other = []

for line in lines:
    m = re.match(r"^([A-Za-z_][A-Za-z0-9_]*)=(.*)$", line)
    if m and m.group(1) == "COREIAM_SEPAY_ENABLED":
        if seen:
            sys.stderr.write("ERROR: Duplicate COREIAM_SEPAY_ENABLED detected in .env. Refusing ambiguous edit.\n")
            sys.exit(1)
        seen = True
        out.append("COREIAM_SEPAY_ENABLED=true")
    else:
        out.append(line)
        orig_other.append(line)
        new_other.append(line)

if not seen:
    out.append("COREIAM_SEPAY_ENABLED=true")

if orig_other != new_other:
    sys.stderr.write("ERROR: Unexpected modification outside COREIAM_SEPAY_ENABLED.\n")
    sys.exit(1)

with open(dst, "w", encoding="utf-8", newline="\n") as fh:
    fh.write("\n".join(out) + "\n")
PYEOF
  chmod 600 "$TMP_SEPAY_ENV"
  mv "$TMP_SEPAY_ENV" "$ENV_FILE"
  ENV_MODIFIED="true"
  validate_clean_core_env "$ENV_FILE" "NO"
  AFTER_ENV_SHA="$(sha256sum "$ENV_FILE" | awk '{print $1}')"

  # 3. Restart ONLY casms-backend with sanitized shell env so --env-file is authoritative
  echo "[3/4] Restarting ONLY '${BACKEND_CONTAINER}' via docker compose up -d --no-deps (clean env)..."
  BACKEND_RESTARTED="true"
  run_clean_compose_up_backend

  # 4. Verify runtime datasource, Flyway V48, public catalogue, sellability & transactionReady=true
  echo "[4/4] Verifying restarted Backend runtime datasource, Flyway V${REQUIRED_FW_VER}, public catalogue & transactionReady..."
  READY_OK="false"
  PUB_BODY_FILE="$(mktemp)"
  for _ in $(seq 1 "$POLL_ATTEMPTS"); do
    HTTP_CODE="$(curl -sS -o "$PUB_BODY_FILE" -w '%{http_code}' --max-time 10 "$PUBLIC_CHECK_URL" 2>/dev/null || echo 000)"
    if [ "$HTTP_CODE" = "200" ]; then
      READY_OK="true"
      break
    fi
    sleep "$POLL_SLEEP"
  done
  if [ "$READY_OK" != "true" ]; then
    echo "ERROR: Backend did not return HTTP 200 on ${PUBLIC_CHECK_URL} after restart." >&2
    exit 1
  fi

  POST_BE_ENV="$(docker inspect --type container -f '{{range .Config.Env}}{{println .}}{{end}}' "$BACKEND_CONTAINER" 2>/dev/null || true)"
  POST_BE_DB="$(printf '%s\n' "$POST_BE_ENV" | awk -F= '$1=="COREIAM_DATABASE_NAME"{print $2; exit}')"
  POST_BE_JDBC="$(printf '%s\n' "$POST_BE_ENV" | awk -F= '$1=="COREIAM_JDBC_URL"{sub(/^[^=]*=/,""); print; exit}')"
  POST_BE_SEPAY="$(printf '%s\n' "$POST_BE_ENV" | awk -F= '$1=="COREIAM_SEPAY_ENABLED"{print $2; exit}')"
  POST_BE_NOTIF="$(printf '%s\n' "$POST_BE_ENV" | awk -F= '$1=="COREIAM_NOTIFICATIONS_MODE"{print $2; exit}')"
  if [ "$POST_BE_DB" != "${EXPECTED_ACTIVE_DB}" ] || ! printf '%s' "${POST_BE_JDBC}" | grep -Eq "^jdbc:postgresql://casms-db:5432/${EXPECTED_ACTIVE_DB}(\\?.*)?$" || [ "$POST_BE_SEPAY" != "true" ] || [ "$POST_BE_NOTIF" != "FAIL_CLOSED" ]; then
    echo "ERROR: Post-restart container env drift (db=${POST_BE_DB}, sepay=${POST_BE_SEPAY}, notif=${POST_BE_NOTIF})." >&2
    exit 1
  fi

  COREIAM_DATABASE_NAME="${COREIAM_DATABASE_NAME}" \
    bash "${SCRIPT_DIR}/verify-clean-core-db.sh" --mode=update --require-version="${REQUIRED_FW_VER}" "${DB_CONTAINER}"

  PUB_SUMMARY="$("$PYTHON_BIN" -c '
import json, sys
data = json.load(sys.stdin)
items = data if isinstance(data, list) else data.get("items", data.get("content", []))
pub_cnt = len(items)
sellable = [x for x in items if x.get("sellable") is True]
tx_ready = [x for x in sellable if x.get("transactionReady") is True]
if pub_cnt <= 0 or len(sellable) <= 0 or len(tx_ready) != len(sellable):
    sys.stderr.write(f"ERROR: Public catalogue transactionReady gate failed (public={pub_cnt}, sellable={len(sellable)}, txReady={len(tx_ready)}).\n")
    sys.exit(1)
print(f"public={pub_cnt} sellable={len(sellable)} transactionReady={len(tx_ready)}")
' < "$PUB_BODY_FILE")"
  rm -f "$PUB_BODY_FILE"
  PUB_BODY_FILE=""

  # Write durable rollback & audit ledger (zero secrets)
  SEPAY_LEDGER="${CHECKPOINT_DIR}/last-enable-demo-sepay.env"
  cat > "$SEPAY_LEDGER" <<EOF
ENABLED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
TARGET_DB=${COREIAM_DATABASE_NAME}
ENV_BACKUP_FILE=${ENV_BACKUP_FILE}
BEFORE_ENV_SHA256=${BEFORE_ENV_SHA}
AFTER_ENV_SHA256=${AFTER_ENV_SHA}
BACKUP_PROOF_DUMP=${VERIFIED_BACKUP_DUMP}
BACKUP_PROOF_SHA256=${VERIFIED_BACKUP_SHA}
COREIAM_SEPAY_ENABLED=true
COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED
DATABASE_MODIFIED=false
BACKEND_RESTARTED=true
PUBLIC_CHECK=${PUB_SUMMARY}
EOF
  chmod 600 "$SEPAY_LEDGER"

  echo "=== ENABLE DEMO SEPAY COMPLETE ==="
  echo "Active DB: ${COREIAM_DATABASE_NAME} (unchanged) | Flyway: V${REQUIRED_FW_VER}"
  echo "Updated key: COREIAM_SEPAY_ENABLED=true | COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED"
  echo "Public verification: ${PUB_SUMMARY}"
  echo "Env backup (rollback): ${ENV_BACKUP_FILE} (before_sha=${BEFORE_ENV_SHA}, after_sha=${AFTER_ENV_SHA})"
  exit 0
fi

# ==============================================================================
# MODE: stage-candidate (PC-04: restore-only candidate DB, NEVER mutates .env/traffic)
# ==============================================================================
if [ "$MODE" = "stage-candidate" ]; then
  echo "=== CASMS Clean Core Candidate Database Staging (RESTORE-ONLY) ==="
  if [ "${CASMS_PROVISION_TARGET_ENV:-}" != "demo" ]; then
    echo "ERROR: Refusing candidate staging — CASMS_PROVISION_TARGET_ENV must be 'demo'." >&2
    exit 1
  fi
  if [ "${CASMS_PROVISION_CONFIRMATION:-}" != "PROVISION_CLEAN_CORE_DEMO" ]; then
    echo "ERROR: Refusing candidate staging — CASMS_PROVISION_CONFIRMATION must equal 'PROVISION_CLEAN_CORE_DEMO'." >&2
    exit 1
  fi
  check_host_prereqs
  validate_clean_core_env "$ENV_FILE" "YES"
  ACTIVE_DB="${COREIAM_DATABASE_NAME}"
  CANDIDATE_DB="${TARGET_DB_ARG:-casms_be01a_data03_cand_$(date -u +%Y%m%d_%H%M%S)}"
  if ! printf '%s' "$CANDIDATE_DB" | grep -Eq '^casms_be01a_data03_cand_[a-z0-9_]{1,36}$'; then
    echo "ERROR: Candidate DB name must match ^casms_be01a_data03_cand_[a-z0-9_]{1,36}$ (got: ${CANDIDATE_DB})." >&2
    exit 1
  fi
  if [ "$CANDIDATE_DB" = "$ACTIVE_DB" ]; then
    echo "ERROR: Candidate DB '${CANDIDATE_DB}' must not equal active DB '${ACTIVE_DB}'." >&2
    exit 1
  fi
  verify_dump_precheck "$DUMP_FILE" "$MANIFEST_FILE"

  if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
    CHECKPOINT_DIR="$CASMS_CHECKPOINT_DIR"
  elif mkdir -p /var/backups/casms/cutover-checkpoint >/dev/null 2>&1 && [ -w /var/backups/casms/cutover-checkpoint ]; then
    CHECKPOINT_DIR="/var/backups/casms/cutover-checkpoint"
  else
    CHECKPOINT_DIR="${HOME}/.casms-checkpoints"
  fi
  mkdir -p "$CHECKPOINT_DIR"
  chmod 700 "$CHECKPOINT_DIR"
  OPS_LOCK_DIR="${CASMS_OPS_LOCK_DIR:-${CHECKPOINT_DIR}/casms-ops.lock}"
  if ! mkdir "$OPS_LOCK_DIR" 2>/dev/null; then
    LOCK_HOLDER="$(cat "${OPS_LOCK_DIR}/owner" 2>/dev/null || echo unknown)"
    echo "ERROR: Concurrent CASMS operation in progress (lock '${OPS_LOCK_DIR}' held by: ${LOCK_HOLDER}). Aborting candidate staging." >&2
    exit 1
  fi
  printf 'provision-stage-candidate pid=%s started=%s\n' "$$" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "${OPS_LOCK_DIR}/owner"
  trap 'rm -rf "$OPS_LOCK_DIR"' EXIT
  casms_assert_no_active_recovery_or_maintenance "$CHECKPOINT_DIR" "provision-stage-candidate"

  if [ "$(docker inspect -f '{{.State.Running}}' "$DB_CONTAINER" 2>/dev/null | tr -d '\r' || true)" != "true" ]; then
    echo "ERROR: PostgreSQL container '${DB_CONTAINER}' must already be running for stage-candidate." >&2
    exit 1
  fi
  CAND_EXISTS="$(docker exec "$DB_CONTAINER" psql -U postgres -d postgres -tAc \
    "SELECT count(*) FROM pg_database WHERE datname = '${CANDIDATE_DB}';" | tr -d '\r ')"
  if [ "$CAND_EXISTS" != "0" ]; then
    echo "ERROR: Candidate database '${CANDIDATE_DB}' already exists. Refusing to overwrite." >&2
    exit 1
  fi

  echo "[1/3] Creating empty candidate database '${CANDIDATE_DB}' (active DB '${ACTIVE_DB}' & .env untouched)..."
  docker exec -i \
    -e POSTGRES_USER=postgres \
    -e COREIAM_DATABASE_NAME="${CANDIDATE_DB}" \
    -e COREIAM_DDL_PASSWORD="${COREIAM_DDL_PASSWORD}" \
    -e COREIAM_RUNTIME_PASSWORD="${COREIAM_RUNTIME_PASSWORD}" \
    "$DB_CONTAINER" sh < "${SCRIPT_DIR}/init-clean-core-db.sh"

  echo "[2/3] Restoring DATA-03 V47 HF03 dump into candidate database '${CANDIDATE_DB}'..."
  COREIAM_DATABASE_NAME="${CANDIDATE_DB}" \
    CASMS_DB_RESTORE_CONFIRMED=YES \
    CASMS_DB_RESTORE_TARGET_DB="${CANDIDATE_DB}" \
    CASMS_DUMP_MANIFEST="$MANIFEST_FILE" \
    bash "${SCRIPT_DIR}/restore-clean-core-db.sh" "$DUMP_FILE" "$DB_CONTAINER"

  echo "[3/3] Verifying staged candidate database '${CANDIDATE_DB}' (initial/pristine gate)..."
  COREIAM_DATABASE_NAME="${CANDIDATE_DB}" \
    bash "${SCRIPT_DIR}/verify-clean-core-db.sh" --mode=initial --expected-db="${CANDIDATE_DB}" "$DB_CONTAINER"

  echo "=== CANDIDATE STAGING COMPLETE (candidate_db=${CANDIDATE_DB}, active_db=${ACTIVE_DB} unchanged, .env unchanged) ==="
  exit 0
fi

# ==============================================================================
# MODES: init | resume (R09: explicit demo target + confirmation BEFORE any mutation!)
# ==============================================================================
echo "=== CASMS Clean Core Provisioning (mode=${MODE}) ==="

if [ "${CASMS_PROVISION_TARGET_ENV:-}" != "demo" ]; then
  echo "ERROR: Refusing provisioning — CASMS_PROVISION_TARGET_ENV must be 'demo' (got: '${CASMS_PROVISION_TARGET_ENV:-unset}')." >&2
  exit 1
fi
if [ "${CASMS_PROVISION_CONFIRMATION:-}" != "PROVISION_CLEAN_CORE_DEMO" ]; then
  echo "ERROR: Refusing provisioning — CASMS_PROVISION_CONFIRMATION must equal exact 'PROVISION_CLEAN_CORE_DEMO'." >&2
  exit 1
fi

check_host_prereqs

# R09: Validate existing .env & explicit --db-name match BEFORE acquiring locks or mutating anything
ENV_KIND="$(detect_env_kind "$ENV_FILE")"
if [ "$ENV_KIND" = "CLEAN_CORE" ]; then
  validate_clean_core_env "$ENV_FILE" "YES"
  if [ -n "$TARGET_DB_ARG" ] && [ "$TARGET_DB_ARG" != "${COREIAM_DATABASE_NAME}" ]; then
    echo "ERROR: Explicit --db-name '${TARGET_DB_ARG}' does not match existing COREIAM_DATABASE_NAME '${COREIAM_DATABASE_NAME}' in '${ENV_FILE}'. Refusing automatic target switch!" >&2
    exit 1
  fi
else
  TARGET_DB="${TARGET_DB_ARG:-${COREIAM_DATABASE_NAME:-casms_be01a_data03_demo}}"
  if ! printf '%s' "$TARGET_DB" | grep -Eq '^casms_be01a_(demo|data03_demo)[a-z0-9_]*$'; then
    echo "ERROR: Demo provisioning target DB must match ^casms_be01a_(demo|data03_demo)[a-z0-9_]*$ (got: ${TARGET_DB})." >&2
    exit 1
  fi
  # R10: If PG17 container or persistent volume ALREADY exists while .env is missing/Legacy,
  # FAIL CLOSED instead of generating random new passwords that conflict with existing cluster!
  EXISTING_DB_CID="$(docker ps -a --filter "name=^/${DB_CONTAINER}$" --format '{{.ID}}' | head -n1 | tr -d '\r')"
  EXISTING_PG_VOL="$(docker volume ls --filter "name=^casms-backend_casms_pg17_data$" --format '{{.Name}}' | head -n1 | tr -d '\r')"
  if [ -n "$EXISTING_DB_CID" ] || [ -n "$EXISTING_PG_VOL" ]; then
    echo "ERROR: Existing PostgreSQL container (${EXISTING_DB_CID:-none}) or persistent volume (${EXISTING_PG_VOL:-none}) detected, but Clean Core .env is ${ENV_KIND}!" >&2
    echo "Refusing to generate random credentials that could conflict with existing cluster. Supply matching Clean Core .env credentials first." >&2
    exit 1
  fi
  # R09: Verify dump & SHA-256 BEFORE generating .env or starting containers!
  verify_dump_precheck "$DUMP_FILE" "$MANIFEST_FILE"
fi

if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
  CHECKPOINT_DIR="$CASMS_CHECKPOINT_DIR"
elif mkdir -p /var/backups/casms/cutover-checkpoint >/dev/null 2>&1 && [ -w /var/backups/casms/cutover-checkpoint ]; then
  CHECKPOINT_DIR="/var/backups/casms/cutover-checkpoint"
else
  CHECKPOINT_DIR="${HOME}/.casms-checkpoints"
fi

mkdir -p "$CHECKPOINT_DIR"
chmod 700 "$CHECKPOINT_DIR"
OPS_LOCK_DIR="${CASMS_OPS_LOCK_DIR:-${CHECKPOINT_DIR}/casms-ops.lock}"
if ! mkdir "$OPS_LOCK_DIR" 2>/dev/null; then
  LOCK_HOLDER="$(cat "${OPS_LOCK_DIR}/owner" 2>/dev/null || echo unknown)"
  echo "ERROR: Concurrent CASMS operation in progress (lock '${OPS_LOCK_DIR}' held by: ${LOCK_HOLDER}). Aborting provisioning." >&2
  exit 1
fi
printf 'provision-%s pid=%s started=%s\n' "$MODE" "$$" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "${OPS_LOCK_DIR}/owner"
trap 'rm -rf "$OPS_LOCK_DIR"' EXIT
casms_assert_no_active_recovery_or_maintenance "$CHECKPOINT_DIR" "provision-${MODE}"

# 1. Preserve existing valid Clean Core .env OR generate protected demo .env for brand-new cluste
if [ "$ENV_KIND" = "CLEAN_CORE" ]; then
  echo "[1/5] Existing Clean Core demo environment validated at '${ENV_FILE}' — preserving existing credentials & keys."
else
  if [ "$ENV_KIND" = "LEGACY_OR_INCOMPLETE" ]; then
    mkdir -p "${CHECKPOINT_DIR}/legacy-env-backup"
    chmod 700 "${CHECKPOINT_DIR}/legacy-env-backup"
    cp "$ENV_FILE" "${CHECKPOINT_DIR}/legacy-env-backup/legacy.$(date -u +%Y%m%d_%H%M%S).env"
    chmod 600 "${CHECKPOINT_DIR}/legacy-env-backup/"*
    echo "[1/5] Backed up previous Legacy .env before provisioning Clean Core .env."
  fi

  echo "[1/5] Generating protected Clean Core demo environment at '${ENV_FILE}' (secrets never logged)..."
  SECRETS_LINE="$(generate_secret_bundle)"
  GEN_DDL_PASS="$(printf '%s' "$SECRETS_LINE" | cut -d'|' -f1)"
  GEN_RUN_PASS="$(printf '%s' "$SECRETS_LINE" | cut -d'|' -f2)"
  GEN_PG_PASS="$(printf '%s' "$SECRETS_LINE" | cut -d'|' -f3)"
  GEN_TOK="$(printf '%s' "$SECRETS_LINE" | cut -d'|' -f4)"
  GEN_PRIV="$(printf '%s' "$SECRETS_LINE" | cut -d'|' -f5)"
  GEN_PUB="$(printf '%s' "$SECRETS_LINE" | cut -d'|' -f6)"
  unset SECRETS_LINE

  TMP_ENV="${ENV_FILE}.prov.$$"
  umask 077
  cat > "$TMP_ENV" <<EOF
SPRING_PROFILES_ACTIVE=staging
CASMS_HOST_PORT=${CASMS_HOST_PORT:-8080}
COREIAM_DATABASE_NAME=${TARGET_DB}
COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/${TARGET_DB}
COREIAM_DATABASE_ALLOW_LOCAL_DOCKER_NETWORK=true
COREIAM_DDL_USER=casms_be01a_ddl
COREIAM_DDL_PASSWORD=${GEN_DDL_PASS}
COREIAM_RUNTIME_USER=casms_be01a_runtime
COREIAM_RUNTIME_PASSWORD=${GEN_RUN_PASS}
POSTGRES_SUPERUSER_PASSWORD=${GEN_PG_PASS}
COREIAM_TOKEN_SECRET=${GEN_TOK}
COREIAM_CORS_ALLOWED_ORIGINS=${COREIAM_CORS_ALLOWED_ORIGINS:-https://adminocevie.vercel.app,https://ocevie.vercel.app}
COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID=casms-ed25519-$(date -u +%Y%m%d)
COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY=${GEN_PRIV}
COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY=${GEN_PUB}
COREIAM_OFFLINE_SNAPSHOT_TRUSTED_PUBLIC_KEYS=
COREIAM_SEPAY_ENABLED=false
COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED
CASMS_WEATHER_MONITOR_ENABLED=false
CASMS_WEATHER_OPEN_METEO_ENABLED=false
CASMS_WEATHER_ALERT_EMAIL_ENABLED=false
COREIAM_DEMO_ALLOW_SHARED_PASSENGER_PASSWORD=false
EOF
  chmod 600 "$TMP_ENV"
  mv "$TMP_ENV" "$ENV_FILE"
  unset GEN_DDL_PASS GEN_RUN_PASS GEN_PG_PASS GEN_TOK GEN_PRIV GEN_PUB
  validate_clean_core_env "$ENV_FILE" "YES"
fi

# 2. Ensure dedicated PostgreSQL 17 container is running & initialized
echo "[2/5] Ensuring PostgreSQL 17 container '${DB_CONTAINER}' is running..."
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d casms-db
for _ in $(seq 1 40); do
  HS="$(docker inspect -f '{{.State.Health.Status}}' "$DB_CONTAINER" 2>/dev/null | tr -d '\r' || true)"
  if [ "$HS" = "healthy" ]; then break; fi
  sleep 1
done

DB_EXISTS="$(docker exec "$DB_CONTAINER" psql -U postgres -d postgres -tAc \
  "SELECT count(*) FROM pg_database WHERE datname = '${COREIAM_DATABASE_NAME}';" | tr -d '\r ')"
if [ "$DB_EXISTS" != "1" ]; then
  echo "Target database '${COREIAM_DATABASE_NAME}' not yet present in ${DB_CONTAINER}; running init-clean-core-db.sh (never altering existing roles)..."
  docker exec -i \
    -e POSTGRES_USER=postgres \
    -e COREIAM_DATABASE_NAME="${COREIAM_DATABASE_NAME}" \
    -e COREIAM_DDL_PASSWORD="${COREIAM_DDL_PASSWORD}" \
    -e COREIAM_RUNTIME_PASSWORD="${COREIAM_RUNTIME_PASSWORD}" \
    "$DB_CONTAINER" sh < "${SCRIPT_DIR}/init-clean-core-db.sh"
fi

# R10: Verify existing role credentials via container bridge network (scram-sha-256, matching JDBC casms-db:5432!)
echo "[3/5] Verifying casms_be01a_ddl and casms_be01a_runtime credentials via live network authentication..."
if ! docker exec -e PGPASSWORD="${COREIAM_DDL_PASSWORD}" "$DB_CONTAINER" \
     psql -q -h "$DB_CONTAINER" -p 5432 -U casms_be01a_ddl -d "${COREIAM_DATABASE_NAME}" -tAc "SELECT 1;" >/dev/null 2>&1; then
  echo "ERROR: Existing casms_be01a_ddl role credentials in PostgreSQL do NOT match COREIAM_DDL_PASSWORD in '${ENV_FILE}'. Refusing to alter existing role password!" >&2
  exit 1
fi
if ! docker exec -e PGPASSWORD="${COREIAM_RUNTIME_PASSWORD}" "$DB_CONTAINER" \
     psql -q -h "$DB_CONTAINER" -p 5432 -U casms_be01a_runtime -d "${COREIAM_DATABASE_NAME}" -tAc "SELECT 1;" >/dev/null 2>&1; then
  echo "ERROR: Existing casms_be01a_runtime role credentials in PostgreSQL do NOT match COREIAM_RUNTIME_PASSWORD in '${ENV_FILE}'. Refusing to alter existing role password!" >&2
  exit 1
fi
echo "OK: Live credential authentication verified for casms_be01a_ddl and casms_be01a_runtime"

# 4. Inspect target DB state: EMPTY vs VALID_CLEAN_CORE vs PARTIAL/CONTAMINATED
OBJ_COUNT="$(docker exec "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U postgres -d "${COREIAM_DATABASE_NAME}" -tAc "
SELECT
  (SELECT count(*) FROM pg_namespace WHERE nspname = 'casms_core')
  + (SELECT count(*) FROM pg_catalog.pg_class c
     JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname IN ('public','casms_core') AND c.relkind IN ('r','p','v','m','f','S'));
" | tr -d '\r ')"

DB_ACTION="PRESERVED_EXISTING"
if [ "$OBJ_COUNT" = "0" ]; then
  echo "[4/5] Target database '${COREIAM_DATABASE_NAME}' is genuinely empty — executing guarded DATA-03 V47 HF03 restore..."
  verify_dump_precheck "$DUMP_FILE" "$MANIFEST_FILE"
  COREIAM_DATABASE_NAME="${COREIAM_DATABASE_NAME}" \
    CASMS_DB_RESTORE_CONFIRMED=YES \
    CASMS_DB_RESTORE_TARGET_DB="${COREIAM_DATABASE_NAME}" \
    CASMS_DUMP_MANIFEST="$MANIFEST_FILE" \
    bash "${SCRIPT_DIR}/restore-clean-core-db.sh" "$DUMP_FILE" "$DB_CONTAINER"
  DB_ACTION="RESTORED_DATA03_V47_HF03"
else
  echo "[4/5] Target database '${COREIAM_DATABASE_NAME}' is non-empty (${OBJ_COUNT} schema/objects) — checking Clean Core integrity (NEVER overwriting)..."
  if bash "${SCRIPT_DIR}/verify-clean-core-db.sh" --mode=update "$DB_CONTAINER"; then
    echo "OK: Existing valid Clean Core database preserved without re-restoring or resetting row counts."
    DB_ACTION="PRESERVED_EXISTING"
  else
    echo "ERROR: Target database '${COREIAM_DATABASE_NAME}' contains partial or unexpected data and FAILED Clean Core integrity gate!" >&2
    echo "Recovery recommendation: Preserve '${COREIAM_DATABASE_NAME}' for forensic inspection, provision a new empty casms_be01a_demo_<suffix> database, and re-run provisioning." >&2
    exit 1
  fi
fi

# 5. Persist provisioning checkpoint
echo "[5/5] Recording provisioning checkpoint..."
cat > "${CHECKPOINT_DIR}/provisioning-state.env" <<EOF
PROVISIONED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
PROVISION_MODE=${MODE}
PROVISION_DB_NAME=${COREIAM_DATABASE_NAME}
PROVISION_DB_ACTION=${DB_ACTION}
EOF
chmod 600 "${CHECKPOINT_DIR}/provisioning-state.env"

echo "=== PROVISIONING COMPLETE (mode=${MODE}, db=${COREIAM_DATABASE_NAME}, action=${DB_ACTION}) ==="
