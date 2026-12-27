#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core Backend — Official Hardened Deployment Script (LEG-R1)
# - Explicitly separates:
#     (1) initial_cutover   : First-time replacement of Legacy Backend
#     (2) clean_core_update : Subsequent Clean Core application update
# - Inspects live Compose project, service, container name, port 8080 & immutable
#   Image ID (never relies solely on :latest tag or assumes Legacy belongs to this
#   Compose project).
# - Preserves previous immutable Image ID, Compose config & env checkpoint BEFORE
#   stopping any running container.
# - Enforces Database Deployment Gate (PostgreSQL 17, 107 tables, Flyway B40+V41-47
#   checksums, ownership/ACL, DDL/runtime role separation, DATA-03 V47 HF03 baseline
#   on initial cutover; DATA-02 retained only for legacy rollback) BEFORE switching traffic.
# - Enforces image provenance & multi-signal readiness (Hibernate validation,
#   Spring Boot boot, provenance, public catalog, auth fail-closed 401).
# - NEVER auto-restores or seeds databases during application deployment.
# ==============================================================================

export MSYS_NO_PATHCONV=1

echo "=== CASMS Clean Core Backend Deployment ==="

APP_DIR="${CASMS_APP_DIR:-/home/ubuntu/casms}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib-ops-guard.sh
source "${SCRIPT_DIR}/lib-ops-guard.sh"
PYTHON_BIN="$(casms_detect_python)"
cd "$APP_DIR"

COMPOSE_FILE="${CASMS_COMPOSE_FILE:-docker-compose.yml}"
ENV_FILE="${CASMS_ENV_FILE:-.env}"
BACKEND_CONTAINER="${CASMS_BACKEND_CONTAINER:-casms-backend}"
DB_CONTAINER="${CASMS_DB_CONTAINER:-casms-db}"
EXPECTED_COMPOSE_PROJECT="${CASMS_COMPOSE_PROJECT:-casms-backend}"
EXPECTED_COMPOSE_SERVICE="${CASMS_COMPOSE_SERVICE:-casms-backend}"
if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
  CHECKPOINT_DIR="$CASMS_CHECKPOINT_DIR"
elif mkdir -p /var/backups/casms/cutover-checkpoint >/dev/null 2>&1 && [ -w /var/backups/casms/cutover-checkpoint ]; then
  CHECKPOINT_DIR="/var/backups/casms/cutover-checkpoint"
else
  CHECKPOINT_DIR="${HOME}/.casms-checkpoints"
fi
REQUESTED_MODE="${CASMS_DEPLOY_MODE:-auto}"

# Shared exclusive operation lock (blocks concurrent deployment or demo reset)
mkdir -p "$CHECKPOINT_DIR"
chmod 700 "$CHECKPOINT_DIR"
OPS_LOCK_DIR="${CASMS_OPS_LOCK_DIR:-${CHECKPOINT_DIR}/casms-ops.lock}"
if ! mkdir "$OPS_LOCK_DIR" 2>/dev/null; then
  LOCK_HOLDER="$(cat "${OPS_LOCK_DIR}/owner" 2>/dev/null || echo unknown)"
  LOCK_PID="$(printf '%s' "$LOCK_HOLDER" | sed -n 's/.*pid=\([0-9][0-9]*\).*/\1/p')"
  if [ "${CASMS_RECOVER_STALE_LOCK:-NO}" = "YES" ] && [ -n "$LOCK_PID" ] && ! kill -0 "$LOCK_PID" 2>/dev/null; then
    echo "WARN: Reclaiming confirmed stale lock (dead pid=${LOCK_PID}): ${LOCK_HOLDER}" >&2
    rm -rf "$OPS_LOCK_DIR"
    mkdir "$OPS_LOCK_DIR"
  else
    echo "ERROR: Concurrent CASMS operation in progress (lock '${OPS_LOCK_DIR}' held by: ${LOCK_HOLDER}). Aborting deployment." >&2
    exit 1
  fi
fi
printf 'deploy pid=%s started=%s\n' "$$" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "${OPS_LOCK_DIR}/owner"
trap 'rm -rf "$OPS_LOCK_DIR"' EXIT

# F01: Uniform fail-closed guard inside lock (blocks deploy while recovery-failed or maintenance active)
casms_assert_no_active_recovery_or_maintenance "$CHECKPOINT_DIR" "deploy"

if [ ! -f "$ENV_FILE" ]; then
  echo "ERROR: Missing ${ENV_FILE} in ${APP_DIR}. Provision Clean Core secrets before deployment." >&2
  exit 1
fi

casms_validate_env_datasource_strict "$PYTHON_BIN" "$ENV_FILE" "casms-db" "5432"

load_env_file() {
  local file="$1"
  while IFS= read -r line || [ -n "$line" ]; do
    line="${line%$'\r'}"
    case "$line" in
      ""|\#*) continue ;;
    esac
    if [[ "$line" =~ ^([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
      local k="${BASH_REMATCH[1]}"
      local v="${BASH_REMATCH[2]}"
      if [[ "$v" == \"*\" && "$v" == *\" && ${#v} -ge 2 ]]; then
        v="${v:1:${#v}-2}"
      elif [[ "$v" == \'*\' && "$v" == *\' && ${#v} -ge 2 ]]; then
        v="${v:1:${#v}-2}"
      fi
      export "${k}=${v}"
    fi
  done < "$file"
}

load_env_file "$ENV_FILE"

HOST_PORT="${CASMS_HOST_PORT:-8080}"
READY_TIMEOUT_SECONDS="${CASMS_READY_TIMEOUT_SECONDS:-90}"

# 1. Fail-closed validation of required Clean Core env vars (never print secret values)
for var in COREIAM_DATABASE_NAME COREIAM_JDBC_URL COREIAM_DDL_USER COREIAM_DDL_PASSWORD \
           COREIAM_RUNTIME_USER COREIAM_RUNTIME_PASSWORD COREIAM_TOKEN_SECRET \
           COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY \
           COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY; do
  if [ -z "${!var:-}" ]; then
    echo "ERROR: Required Clean Core variable ${var} is unset." >&2
    exit 1
  fi
done

if ! printf '%s' "${COREIAM_DATABASE_NAME}" | grep -Eq '^casms_be01a_[a-z0-9_]{1,48}$'; then
  echo "ERROR: COREIAM_DATABASE_NAME must match ^casms_be01a_[a-z0-9_]{1,48}$ (got: ${COREIAM_DATABASE_NAME})." >&2
  exit 1
fi

# Authoritative EC2 Docker-local PostgreSQL 17 topology enforcement (R03)
if ! printf '%s' "${COREIAM_JDBC_URL}" | grep -Eq "^jdbc:postgresql://casms-db:5432/${COREIAM_DATABASE_NAME}(\?.*)?$"; then
  echo "ERROR: Unsupported database topology in COREIAM_JDBC_URL. Operational scripts support ONLY dedicated Docker-local PostgreSQL 17 (jdbc:postgresql://casms-db:5432/${COREIAM_DATABASE_NAME}). Refusing deployment before any mutation." >&2
  exit 1
fi

if [ "${COREIAM_SEPAY_ENABLED:-false}" != "true" ] && [ "${COREIAM_SEPAY_ENABLED:-false}" != "false" ]; then
  echo "ERROR: COREIAM_SEPAY_ENABLED must be true or false." >&2
  exit 1
fi

# 2. Validate Docker Compose configuration before any mutation
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" config --quiet

# 3. Inspect actual live container, Compose project, port 8080 & immutable Image ID
EXISTING_CID="$(docker ps -a --filter "name=^/${BACKEND_CONTAINER}$" --format '{{.ID}}' | head -n1 | tr -d '\r')"
EXISTING_STATE=""
EXISTING_IMAGE_ID=""
EXISTING_IMAGE_REF=""
EXISTING_PROJECT=""
EXISTING_SERVICE=""
EXISTING_CONFIG_FILES=""
EXISTING_WORKDIR=""
EXISTING_IS_CLEAN_CORE="false"

if [ -n "$EXISTING_CID" ]; then
  EXISTING_STATE="$(docker inspect -f '{{.State.Status}}' "$EXISTING_CID" | tr -d '\r')"
  EXISTING_IMAGE_ID="$(docker inspect -f '{{.Image}}' "$EXISTING_CID" | tr -d '\r')"
  EXISTING_IMAGE_REF="$(docker inspect -f '{{.Config.Image}}' "$EXISTING_CID" | tr -d '\r')"
  EXISTING_PROJECT="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' "$EXISTING_CID" | tr -d '\r')"
  EXISTING_SERVICE="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$EXISTING_CID" | tr -d '\r')"
  EXISTING_CONFIG_FILES="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.config_files"}}' "$EXISTING_CID" | tr -d '\r')"
  EXISTING_WORKDIR="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.working_dir"}}' "$EXISTING_CID" | tr -d '\r')"
  if [ "$EXISTING_STATE" = "running" ]; then
    if docker exec "$EXISTING_CID" grep -q '^module=be01a$' /app/BUILD_PROVENANCE.txt >/dev/null 2>&1; then
      EXISTING_IS_CLEAN_CORE="true"
    fi
  elif [ -n "$EXISTING_IMAGE_ID" ]; then
    if docker run --rm --entrypoint cat "$EXISTING_IMAGE_ID" /app/BUILD_PROVENANCE.txt 2>/dev/null | grep -q '^module=be01a$'; then
      EXISTING_IS_CLEAN_CORE="true"
    fi
  fi
  echo "Detected existing container '${BACKEND_CONTAINER}' (id=${EXISTING_CID}, state=${EXISTING_STATE}, project=${EXISTING_PROJECT:-none}, service=${EXISTING_SERVICE:-none}, image_id=${EXISTING_IMAGE_ID}, clean_core=${EXISTING_IS_CLEAN_CORE})"
fi

# Check port conflict with any OTHER running container publishing HOST_PORT
PORT_HOLDER="$(docker ps --filter "publish=${HOST_PORT}" --format '{{.ID}} {{.Names}}' | tr -d '\r' | head -n1)"
if [ -n "$PORT_HOLDER" ]; then
  PORT_HOLDER_NAME="$(printf '%s' "$PORT_HOLDER" | awk '{print $2}')"
  if [ "$PORT_HOLDER_NAME" != "$BACKEND_CONTAINER" ]; then
    echo "ERROR: Host port ${HOST_PORT} is already bound by unrelated container '${PORT_HOLDER_NAME}' (${PORT_HOLDER}). Resolve conflict before deployment." >&2
    exit 1
  fi
fi

# 4. Determine deployment mode: initial_cutover vs clean_core_update
DEPLOY_MODE="$REQUESTED_MODE"
if [ "$DEPLOY_MODE" = "auto" ]; then
  if [ -n "$EXISTING_CID" ] && [ "$EXISTING_IS_CLEAN_CORE" = "true" ]; then
    DEPLOY_MODE="clean_core_update"
  elif [ -n "$EXISTING_CID" ] && [ "$EXISTING_IS_CLEAN_CORE" = "false" ]; then
    DEPLOY_MODE="initial_cutover"
  elif [ -f "${CHECKPOINT_DIR}/clean-core-active.marker" ]; then
    DEPLOY_MODE="clean_core_update"
  else
    DEPLOY_MODE="initial_cutover"
  fi
fi

if [ "$DEPLOY_MODE" != "initial_cutover" ] && [ "$DEPLOY_MODE" != "clean_core_update" ]; then
  echo "ERROR: Invalid CASMS_DEPLOY_MODE '${DEPLOY_MODE}' (expected auto, initial_cutover, or clean_core_update)." >&2
  exit 1
fi
echo "Resolved deployment mode: ${DEPLOY_MODE}"

# Guard container-name conflict in clean_core_update mode (unrelated Compose project / non-Clean-Core)
if [ "$DEPLOY_MODE" = "clean_core_update" ] && [ -n "$EXISTING_CID" ]; then
  if [ "$EXISTING_IS_CLEAN_CORE" != "true" ]; then
    echo "ERROR: Container '${BACKEND_CONTAINER}' is NOT Clean Core (image_id=${EXISTING_IMAGE_ID}). Use CASMS_DEPLOY_MODE=initial_cutover to replace Legacy." >&2
    exit 1
  fi
  if [ -n "$EXISTING_PROJECT" ] && [ "$EXISTING_PROJECT" != "$EXPECTED_COMPOSE_PROJECT" ]; then
    echo "ERROR: Container '${BACKEND_CONTAINER}' belongs to different Compose project '${EXISTING_PROJECT}' (expected '${EXPECTED_COMPOSE_PROJECT}'). Refusing blind takeover." >&2
    exit 1
  fi
fi

# 4b. Pin running healthy Clean Core image BEFORE build moves casms-backend:latest (prevents BuildKit/containerd GC race)
PINNED_ROLLBACK_IMAGE_ID=""
if [ "$DEPLOY_MODE" = "clean_core_update" ] && [ -n "$EXISTING_CID" ] && [ "$EXISTING_STATE" = "running" ] && [ "$EXISTING_IS_CLEAN_CORE" = "true" ]; then
  if curl --connect-timeout 3 --max-time 5 -fsS "http://127.0.0.1:${HOST_PORT}/api/public/cruises" >/dev/null 2>&1; then
    if [ -n "$EXISTING_IMAGE_ID" ] && docker image inspect "$EXISTING_IMAGE_ID" >/dev/null 2>&1; then
      docker tag "$EXISTING_IMAGE_ID" casms-backend:rollback
      PINNED_ROLLBACK_IMAGE_ID="$EXISTING_IMAGE_ID"
      echo "Pinned current healthy Clean Core image (${PINNED_ROLLBACK_IMAGE_ID}) as casms-backend:rollback prior to build"
    elif COMMITTED_ID="$(docker commit --pause=false "$EXISTING_CID" casms-backend:rollback 2>/dev/null | tr -d '\r')" && [ -n "$COMMITTED_ID" ]; then
      PINNED_ROLLBACK_IMAGE_ID="$COMMITTED_ID"
      echo "Original image (${EXISTING_IMAGE_ID}) was pruned; committed running healthy Clean Core container as casms-backend:rollback (${PINNED_ROLLBACK_IMAGE_ID})"
    else
      echo "WARN: Previous Clean Core image (${EXISTING_IMAGE_ID}) layers are missing from local Docker store; retaining existing rollback checkpoint if present."
    fi
  fi
fi

# 5. Build new Clean Core image BEFORE stopping running container (truthful provenance even without .git)
if [ -z "${GIT_COMMIT_SHA:-}" ]; then
  if [ -d "${APP_DIR}/.git" ] && git rev-parse HEAD >/dev/null 2>&1; then
    GIT_COMMIT_SHA="$(git rev-parse HEAD)"
    REVISION_TRUSTED="true"
  else
    GIT_COMMIT_SHA="bundle-no-git"
    REVISION_TRUSTED="false"
  fi
else
  REVISION_TRUSTED="${REVISION_TRUSTED:-false}"
fi
SOURCE_DIGEST="$( ( [ -f be01a/pom.xml ] && sha256sum be01a/pom.xml; find be01a/src -type f 2>/dev/null | LC_ALL=C sort | xargs -r sha256sum ) | sha256sum | awk '{print $1}' )"
export GIT_COMMIT_SHA SOURCE_DIGEST REVISION_TRUSTED
export BUILD_TIMESTAMP="${BUILD_TIMESTAMP:-$(date -u +%Y-%m-%dT%H:%M:%SZ)}"
export APP_VERSION="${APP_VERSION:-latest}"
TARGET_IMAGE="casms-backend:${APP_VERSION}"

if [ "${CASMS_SKIP_BUILD:-NO}" != "YES" ]; then
  echo "Building Clean Core (be01a) Docker image (${TARGET_IMAGE})..."
  docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" build "$EXPECTED_COMPOSE_SERVICE"
fi

NEW_IMAGE_ID="$(docker image inspect -f '{{.Id}}' "$TARGET_IMAGE" 2>/dev/null | tr -d '\r' || true)"
if [ -z "$NEW_IMAGE_ID" ]; then
  echo "ERROR: Target image '${TARGET_IMAGE}' not found after build." >&2
  exit 1
fi

# 6. Pre-switch Image Provenance Gate (verify BEFORE touching running container)
echo "Verifying Clean Core image provenance (${NEW_IMAGE_ID})..."
IMG_PROVENANCE="$(docker run --rm --entrypoint cat "$NEW_IMAGE_ID" /app/BUILD_PROVENANCE.txt 2>/dev/null || true)"
if ! printf '%s\n' "$IMG_PROVENANCE" | grep -q '^module=be01a$' || \
   ! printf '%s\n' "$IMG_PROVENANCE" | grep -q '^migration_location=classpath:db/core-migration$'; then
  echo "ERROR: Image ${TARGET_IMAGE} (${NEW_IMAGE_ID}) failed Clean Core provenance check! Aborting before container switch." >&2
  exit 1
fi
echo "OK: Image provenance verified (module=be01a, image_id=${NEW_IMAGE_ID})"

# 7. Database Deployment Gate (R2) BEFORE stopping running containe
if [[ "${COREIAM_JDBC_URL}" == *"//casms-db:"* ]]; then
  docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d casms-db
  echo "Waiting for ${DB_CONTAINER} PostgreSQL readiness..."
  for _ in $(seq 1 20); do
    if docker exec "$DB_CONTAINER" pg_isready -U postgres -d "${COREIAM_DATABASE_NAME}" >/dev/null 2>&1; then
      break
    fi
    sleep 1
  done
fi

DB_VERIFY_MODE="update"
if [ "$DEPLOY_MODE" = "initial_cutover" ]; then
  DB_VERIFY_MODE="initial"
fi

if [ -x "${APP_DIR}/scripts/verify-clean-core-db.sh" ] || [ -f "${APP_DIR}/scripts/verify-clean-core-db.sh" ]; then
  bash "${APP_DIR}/scripts/verify-clean-core-db.sh" --mode="$DB_VERIFY_MODE" "$DB_CONTAINER"
else
  echo "ERROR: Missing scripts/verify-clean-core-db.sh — cannot verify database deployment gate." >&2
  exit 1
fi

# 8. Preserve rollback checkpoint BEFORE stopping/replacing current containe
mkdir -p "$CHECKPOINT_DIR"
chmod 700 "$CHECKPOINT_DIR"

if [ "$DEPLOY_MODE" = "initial_cutover" ] && [ -n "$EXISTING_CID" ] && [ "$EXISTING_IS_CLEAN_CORE" = "false" ]; then
  LEGACY_CP_DIR="${CHECKPOINT_DIR}/legacy-cutover"
  NEW_COMPOSE_SHA="$(sha256sum "$COMPOSE_FILE" | awk '{print $1}')"
  NEW_ENV_SHA="$(sha256sum "$ENV_FILE" | awk '{print $1}')"

  validate_legacy_checkpoint() {
    local dir="$1"
    [ -f "${dir}/metadata.env" ] || return 1
    [ -f "${dir}/legacy-docker-compose.yml" ] || return 1
    [ -f "${dir}/legacy.env" ] || return 1
    local cp_img recorded_compose_sha recorded_env_sha cp_compose_sha cp_env_sha
    cp_img="$(awk -F= '$1=="LEGACY_IMAGE_ID"{print $2; exit}' "${dir}/metadata.env" | tr -d '\r')"
    recorded_compose_sha="$(awk -F= '$1=="LEGACY_COMPOSE_SHA256"{print $2; exit}' "${dir}/metadata.env" | tr -d '\r')"
    recorded_env_sha="$(awk -F= '$1=="LEGACY_ENV_SHA256"{print $2; exit}' "${dir}/metadata.env" | tr -d '\r')"
    [ "$cp_img" = "$EXISTING_IMAGE_ID" ] || return 1
    [ -n "$recorded_compose_sha" ] && [ -n "$recorded_env_sha" ] || return 1
    cp_compose_sha="$(sha256sum "${dir}/legacy-docker-compose.yml" | awk '{print $1}')"
    cp_env_sha="$(sha256sum "${dir}/legacy.env" | awk '{print $1}')"
    # Reject tampered checkpoint files whose SHA-256 no longer matches metadata.env
    if [ "$cp_compose_sha" != "$recorded_compose_sha" ] || [ "$cp_env_sha" != "$recorded_env_sha" ]; then
      echo "ERROR: Legacy checkpoint tamper detected in ${dir} (SHA-256 mismatch against metadata.env)!" >&2
      return 2
    fi
    # NEVER allow new Clean Core Compose or new Clean Core .env as Legacy rollback checkpoint
    if [ "$cp_compose_sha" = "$NEW_COMPOSE_SHA" ] || grep -Eq 'COREIAM_DATABASE_NAME|casms_be01a_' "${dir}/legacy-docker-compose.yml"; then
      return 1
    fi
    if [ "$cp_env_sha" = "$NEW_ENV_SHA" ] || grep -Eq '^COREIAM_DATABASE_NAME=casms_be01a_' "${dir}/legacy.env"; then
      return 1
    fi
    return 0
  }

  set +e
  validate_legacy_checkpoint "$LEGACY_CP_DIR"
  CP_RC=$?
  set -e
  if [ "$CP_RC" -eq 2 ]; then
    echo "ERROR: Refusing cutover because pre-existing Legacy checkpoint is tampered!" >&2
    exit 1
  elif [ "$CP_RC" -eq 0 ]; then
    echo "Verified pre-existing Legacy cutover checkpoint at ${LEGACY_CP_DIR} (captured prior to bundle overwrite; image_id=${EXISTING_IMAGE_ID})"
  else
    # Fallback capture ONLY if authentic un-overwritten Legacy Compose & Legacy .env are explicitly available
    LEGACY_SRC_COMPOSE="${CASMS_LEGACY_COMPOSE_FILE:-}"
    if [ -z "$LEGACY_SRC_COMPOSE" ] && [ -n "$EXISTING_CONFIG_FILES" ]; then
      LEGACY_SRC_COMPOSE="$(printf '%s' "$EXISTING_CONFIG_FILES" | cut -d',' -f1)"
    fi
    LEGACY_SRC_ENV="${CASMS_LEGACY_ENV_FILE:-}"
    if [ -z "$LEGACY_SRC_ENV" ] && [ -n "$EXISTING_WORKDIR" ] && [ -f "${EXISTING_WORKDIR}/.env" ]; then
      LEGACY_SRC_ENV="${EXISTING_WORKDIR}/.env"
    fi

    if [ -z "$LEGACY_SRC_COMPOSE" ] || [ ! -f "$LEGACY_SRC_COMPOSE" ] || \
       [ "$(sha256sum "$LEGACY_SRC_COMPOSE" | awk '{print $1}')" = "$NEW_COMPOSE_SHA" ] || \
       grep -Eq 'COREIAM_DATABASE_NAME|casms_be01a_' "$LEGACY_SRC_COMPOSE"; then
      echo "ERROR: Missing authentic Legacy Compose checkpoint (deployment bundle already overwrote old docker-compose.yml or BeforeInstall did not run). Refusing to stop/remove Legacy container '${BACKEND_CONTAINER}'!" >&2
      exit 1
    fi
    if [ -z "$LEGACY_SRC_ENV" ] || [ ! -f "$LEGACY_SRC_ENV" ] || \
       [ "$(sha256sum "$LEGACY_SRC_ENV" | awk '{print $1}')" = "$NEW_ENV_SHA" ] || \
       grep -Eq '^COREIAM_DATABASE_NAME=casms_be01a_' "$LEGACY_SRC_ENV"; then
      echo "ERROR: Missing authentic Legacy .env checkpoint (Clean Core .env cannot be used for Legacy rollback). Refusing to stop/remove Legacy container '${BACKEND_CONTAINER}'!" >&2
      exit 1
    fi

    mkdir -p "$LEGACY_CP_DIR"
    chmod 700 "$LEGACY_CP_DIR"
    docker inspect "$EXISTING_CID" > "${LEGACY_CP_DIR}/container-inspect.json"
    chmod 600 "${LEGACY_CP_DIR}/container-inspect.json"
    docker tag "$EXISTING_IMAGE_ID" casms-backend:legacy-cutover-checkpoint
    cp "$LEGACY_SRC_COMPOSE" "${LEGACY_CP_DIR}/legacy-docker-compose.yml"
    chmod 600 "${LEGACY_CP_DIR}/legacy-docker-compose.yml"
    cp "$LEGACY_SRC_ENV" "${LEGACY_CP_DIR}/legacy.env"
    chmod 600 "${LEGACY_CP_DIR}/legacy.env"

    cat > "${LEGACY_CP_DIR}/metadata.env" <<EOF
CHECKPOINT_STAGE=AfterInstallFallback
LEGACY_CONTAINER_NAME=${BACKEND_CONTAINER}
LEGACY_IMAGE_ID=${EXISTING_IMAGE_ID}
LEGACY_IMAGE_REF=${EXISTING_IMAGE_REF}
LEGACY_COMPOSE_PROJECT=${EXISTING_PROJECT}
LEGACY_COMPOSE_SERVICE=${EXISTING_SERVICE}
LEGACY_HOST_PORT=${HOST_PORT}
LEGACY_COMPOSE_SHA256=$(sha256sum "${LEGACY_CP_DIR}/legacy-docker-compose.yml" | awk '{print $1}')
LEGACY_ENV_SHA256=$(sha256sum "${LEGACY_CP_DIR}/legacy.env" | awk '{print $1}')
LEGACY_CAPTURED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
EOF
    chmod 600 "${LEGACY_CP_DIR}/metadata.env"

    if ! validate_legacy_checkpoint "$LEGACY_CP_DIR"; then
      echo "ERROR: Captured Legacy checkpoint failed validation. Refusing to stop/remove Legacy container!" >&2
      exit 1
    fi
    echo "Preserved Legacy cutover rollback checkpoint at ${LEGACY_CP_DIR} (image_id=${EXISTING_IMAGE_ID})"
  fi

  echo "Stopping and removing Legacy container '${BACKEND_CONTAINER}' (${EXISTING_CID}) to clear container/port conflict..."
  docker stop "$EXISTING_CID" >/dev/null 2>&1 || true
  docker rm "$EXISTING_CID" >/dev/null
elif [ "$DEPLOY_MODE" = "clean_core_update" ] && [ -n "$EXISTING_IMAGE_ID" ]; then
  EXISTING_IS_HEALTHY="false"
  if [ "$EXISTING_STATE" = "running" ] && [ "$EXISTING_IS_CLEAN_CORE" = "true" ]; then
    if curl --connect-timeout 3 --max-time 5 -fsS "http://127.0.0.1:${HOST_PORT}/api/public/cruises" >/dev/null 2>&1; then
      EXISTING_IS_HEALTHY="true"
    fi
  fi
  ROLLBACK_IMG_CANDIDATE="${PINNED_ROLLBACK_IMAGE_ID:-$EXISTING_IMAGE_ID}"
  if [ "$EXISTING_IS_HEALTHY" = "true" ] && [ "$ROLLBACK_IMG_CANDIDATE" != "$NEW_IMAGE_ID" ]; then
    if docker image inspect "$ROLLBACK_IMG_CANDIDATE" >/dev/null 2>&1; then
      docker tag "$ROLLBACK_IMG_CANDIDATE" casms-backend:rollback
      printf '%s\n' "$ROLLBACK_IMG_CANDIDATE" > "${CHECKPOINT_DIR}/last-clean-core-image-id.txt"
      chmod 600 "${CHECKPOINT_DIR}/last-clean-core-image-id.txt"
      echo "Preserved previous verified-healthy Clean Core immutable image ID (${ROLLBACK_IMG_CANDIDATE}) as casms-backend:rollback"
    else
      echo "WARN: Previous Clean Core image (${ROLLBACK_IMG_CANDIDATE}) not present in local Docker image store; retaining prior rollback checkpoint if any."
    fi
  else
    echo "Retaining existing Clean Core rollback checkpoint (current state=${EXISTING_STATE}, healthy=${EXISTING_IS_HEALTHY}, same_image=$([ "$ROLLBACK_IMG_CANDIDATE" = "$NEW_IMAGE_ID" ] && echo yes || echo no))"
  fi
fi

# 8b. Fail-Closed Pre-Migration Live DB Backup Gate (D01 — before recreating container / running Flyway)
if [ "$DEPLOY_MODE" = "clean_core_update" ] && [[ "${COREIAM_JDBC_URL}" == *"//casms-db:"* ]] && [ "${CASMS_SKIP_PRE_DEPLOY_BACKUP:-NO}" != "YES" ]; then
  PRE_DEPLOY_BACKUP_DIR="${CHECKPOINT_DIR}/pre-deploy-backups"
  mkdir -p "$PRE_DEPLOY_BACKUP_DIR"
  chmod 700 "$PRE_DEPLOY_BACKUP_DIR"
  FREE_MB="$(df -Pm "$PRE_DEPLOY_BACKUP_DIR" 2>/dev/null | awk 'NR==2 {print $4}' | tr -d '\r' || echo 0)"
  if [ "${FREE_MB:-0}" -lt 512 ]; then
    echo "ERROR: Insufficient free disk space for pre-migration live DB backup (${FREE_MB}MB < 512MB). Aborting before container switch." >&2
    exit 1
  fi
  ACTUAL_DB="$(docker exec "$DB_CONTAINER" psql -U postgres -d "${COREIAM_DATABASE_NAME}" -Atc 'SELECT current_database()' | tr -d '\r')"
  if [ "$ACTUAL_DB" != "${COREIAM_DATABASE_NAME}" ]; then
    echo "ERROR: Active DB mismatch (expected=${COREIAM_DATABASE_NAME}, actual=${ACTUAL_DB}). Aborting before backup/switch." >&2
    exit 1
  fi
  TS_BKP="$(date -u +%Y%m%dT%H%M%SZ)"
  PRE_BKP_FILE="${PRE_DEPLOY_BACKUP_DIR}/${COREIAM_DATABASE_NAME}_pre_deploy_${TS_BKP}.dump"
  TMP_PG_BKP="/tmp/casms_pre_deploy_${TS_BKP}.dump"
  echo "Taking fail-closed pre-migration pg_dump -Fc backup of '${COREIAM_DATABASE_NAME}'..."
  docker exec "$DB_CONTAINER" pg_dump -U postgres -Fc -f "$TMP_PG_BKP" "${COREIAM_DATABASE_NAME}"
  docker cp "${DB_CONTAINER}:${TMP_PG_BKP}" "$PRE_BKP_FILE"
  docker exec "$DB_CONTAINER" rm -f "$TMP_PG_BKP"
  chmod 600 "$PRE_BKP_FILE"
  test -s "$PRE_BKP_FILE"
  PRE_BKP_SHA="$(sha256sum "$PRE_BKP_FILE" | awk '{print $1}')"
  printf '%s  %s\n' "$PRE_BKP_SHA" "$(basename "$PRE_BKP_FILE")" > "${PRE_BKP_FILE}.sha256"
  chmod 600 "${PRE_BKP_FILE}.sha256"
  (cd "$PRE_DEPLOY_BACKUP_DIR" && sha256sum -c "$(basename "${PRE_BKP_FILE}.sha256")" >/dev/null)
  docker exec -i "$DB_CONTAINER" pg_restore --list < "$PRE_BKP_FILE" >/dev/null
  PRE_BKP_BYTES="$(stat -c '%s' "$PRE_BKP_FILE" 2>/dev/null || wc -c < "$PRE_BKP_FILE")"
  echo "OK: Pre-migration live DB backup verified (path=${PRE_BKP_FILE}, bytes=${PRE_BKP_BYTES}, sha256=${PRE_BKP_SHA})"
fi

# 9. Start updated Clean Core backend container (capture docker compose up failure for unified recovery)
echo "Starting Clean Core container '${BACKEND_CONTAINER}' (${NEW_IMAGE_ID})..."
set +e
COMPOSE_UP_OUT="$(docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --no-deps --no-build --force-recreate "$EXPECTED_COMPOSE_SERVICE" 2>&1)"
COMPOSE_UP_RC=$?
set -e
if [ -n "$COMPOSE_UP_OUT" ]; then
  printf '%s\n' "$COMPOSE_UP_OUT"
fi

# 10. Multi-signal Readiness & Hibernate Validation Gate (R2 + R11 unified failure recovery)
CATALOG_URL="http://127.0.0.1:${HOST_PORT}/api/public/cruises"
AUTH_ME_URL="http://127.0.0.1:${HOST_PORT}/api/auth/me"
DEADLINE=$(( $(date +%s) + READY_TIMEOUT_SECONDS ))
READY_OK="false"
CATALOG_BODY=""
AUTH_STATUS="none"

if [ "$COMPOSE_UP_RC" -ne 0 ]; then
  echo "ERROR: 'docker compose up' failed with exit code ${COMPOSE_UP_RC} — entering recovery lifecycle." >&2
else
  echo "Verifying Clean Core boot, Hibernate validation, provenance, catalog & auth gate (timeout=${READY_TIMEOUT_SECONDS}s)..."
  while [ "$(date +%s)" -lt "$DEADLINE" ]; do
  CSTATE="$(docker inspect -f '{{.State.Status}}' "$BACKEND_CONTAINER" 2>/dev/null | tr -d '\r' || echo missing)"
  LOGS="$(docker logs "$BACKEND_CONTAINER" 2>&1 || true)"

  if [ "$CSTATE" = "exited" ] || [ "$CSTATE" = "dead" ] || [ "$CSTATE" = "missing" ]; then
    echo "ERROR: Container '${BACKEND_CONTAINER}' terminated unexpectedly (state=${CSTATE})." >&2
    printf '%s\n' "$LOGS" | tail -n 40 >&2
    break
  fi

  if printf '%s\n' "$LOGS" | grep -Eq 'Schema-validation:|FlywayValidateException|Application run failed'; then
    echo "ERROR: Detected fatal Hibernate/Flyway/Spring startup error in '${BACKEND_CONTAINER}' logs." >&2
    printf '%s\n' "$LOGS" | tail -n 40 >&2
    break
  fi

  if printf '%s\n' "$LOGS" | grep -q 'Started CoreIamApplication'; then
    CATALOG_BODY="$(curl --connect-timeout 3 --max-time 5 -fsS "$CATALOG_URL" 2>/dev/null || true)"
    AUTH_STATUS="$(curl --connect-timeout 3 --max-time 5 -s -w '\n%{http_code}' "$AUTH_ME_URL" 2>/dev/null | tail -n1 | tr -d '\r' || echo 000)"
    RUN_PROV="$(docker exec "$BACKEND_CONTAINER" cat /app/BUILD_PROVENANCE.txt 2>/dev/null || true)"

    if [ -n "$CATALOG_BODY" ] && [ "$AUTH_STATUS" = "401" ] && \
       printf '%s\n' "$RUN_PROV" | grep -q '^module=be01a$'; then
      if [ "$DEPLOY_MODE" = "initial_cutover" ] && [ "$CATALOG_BODY" = "[]" ]; then
        echo "ERROR: Initial cutover catalog returned empty array [] — DATA-02 baseline missing!" >&2
        break
      fi
      READY_OK="true"
      break
    fi
  fi
  sleep 2
done
fi

TARGET_FLYWAY_VERSION="$(
  ls "${APP_DIR}/be01a/src/main/resources/db/core-migration/"V*__*.sql 2>/dev/null \
    | sed -E 's#.*/V([0-9]+)__.*#\1#' | sort -n | tail -n 1 || true
)"
if [ "$READY_OK" = "true" ] && [ -n "$TARGET_FLYWAY_VERSION" ] && [ "$TARGET_FLYWAY_VERSION" -ge 44 ] && [ "${CASMS_SKIP_POST_BOOT_DB_GATE:-NO}" != "YES" ]; then
  echo "Running post-boot Flyway V${TARGET_FLYWAY_VERSION} & exact ACL verification gate..."
  if ! bash "${APP_DIR}/scripts/verify-clean-core-db.sh" --mode=update --require-version="${TARGET_FLYWAY_VERSION}" "$DB_CONTAINER"; then
    echo "ERROR: Post-boot Flyway V${TARGET_FLYWAY_VERSION} / ACL verification gate failed!" >&2
    READY_OK="false"
  fi
fi

if [ "$READY_OK" != "true" ]; then
  echo "ERROR: Clean Core deployment/readiness failed (compose_up_rc=${COMPOSE_UP_RC}, state=${CSTATE:-unknown}, auth_status=${AUTH_STATUS:-none}, catalog_len=${#CATALOG_BODY})." >&2
  {
    echo "=== compose up rc=${COMPOSE_UP_RC} ==="
    printf '%s\n' "${COMPOSE_UP_OUT:-}"
    echo "=== container tail logs ==="
    docker logs "$BACKEND_CONTAINER" 2>&1 | tail -n 40 || true
  } > "${CHECKPOINT_DIR}/last-failed-deploy.log"
  chmod 600 "${CHECKPOINT_DIR}/last-failed-deploy.log" || true
  cat "${CHECKPOINT_DIR}/last-failed-deploy.log" >&2 || true

  if [ "$DEPLOY_MODE" = "clean_core_update" ] && [ "${CASMS_AUTO_ROLLBACK_ON_FAILURE:-YES}" = "YES" ] && \
     [ -f "${CHECKPOINT_DIR}/last-clean-core-image-id.txt" ]; then
    echo "WARN: Attempting automatic recovery to previous healthy Clean Core image (database untouched)..." >&2
    if CASMS_APP_DIR="$APP_DIR" CASMS_ENV_FILE="$ENV_FILE" CASMS_CHECKPOINT_DIR="$CHECKPOINT_DIR" \
       CASMS_COMPOSE_FILE="$COMPOSE_FILE" CASMS_BACKEND_CONTAINER="$BACKEND_CONTAINER" \
       APP_VERSION="$APP_VERSION" \
       bash "${APP_DIR}/scripts/rollback-clean-core.sh" --mode=app-update; then
      echo "OK: Automatic recovery restored previous healthy Clean Core release. Reporting original deployment as FAILED." >&2
    else
      echo "ERROR: Automatic recovery also failed! Inspect ${CHECKPOINT_DIR}/last-failed-deploy.log." >&2
    fi
  elif [ "$DEPLOY_MODE" = "initial_cutover" ]; then
    echo "Initial cutover failed. Legacy rollback checkpoint preserved; NEVER re-enabling Legacy automatically." >&2
    echo "For authorized emergency rollback: bash scripts/rollback-clean-core.sh --mode=initial-cutover" >&2
  fi
  exit 1
fi

cat > "${CHECKPOINT_DIR}/clean-core-active.marker" <<EOF
ACTIVE_IMAGE_ID=${NEW_IMAGE_ID}
DEPLOY_MODE=${DEPLOY_MODE}
DEPLOYED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
EOF
chmod 600 "${CHECKPOINT_DIR}/clean-core-active.marker"

echo "OK: Clean Core backend healthy (Hibernate validated, provenance=be01a, catalog=200, auth-gate=401)"
docker exec "$BACKEND_CONTAINER" cat /app/BUILD_PROVENANCE.txt
echo "=== Deployment complete (mode=${DEPLOY_MODE}, image_id=${NEW_IMAGE_ID}) ==="
