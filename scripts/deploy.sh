#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core Backend — Official AWS CodeDeploy / EC2 Deployment Script
# - Validates environment and docker-compose configuration BEFORE stopping anything.
# - Builds the new Clean Core (be01a) image BEFORE stopping the running container.
# - Preserves previous image as casms-backend:rollback (never global-prunes before acceptance).
# - NEVER auto-restores or seeds databases during application deployment.
# ==============================================================================

echo "=== CASMS Clean Core Backend Deployment ==="

APP_DIR="${CASMS_APP_DIR:-/home/ubuntu/casms}"
cd "$APP_DIR"

if [ ! -f .env ]; then
  echo "ERROR: Missing ${APP_DIR}/.env. Provision Clean Core secrets before deployment." >&2
  exit 1
fi

set -a
# shellcheck disable=SC1091
source .env
set +a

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

case "${COREIAM_DATABASE_NAME}" in
  casms_be01a_*) ;;
  *) echo "ERROR: COREIAM_DATABASE_NAME must start with casms_be01a_." >&2; exit 1 ;;
esac

if [ "${COREIAM_SEPAY_ENABLED:-false}" != "true" ] && [ "${COREIAM_SEPAY_ENABLED:-false}" != "false" ]; then
  echo "ERROR: COREIAM_SEPAY_ENABLED must be true or false." >&2
  exit 1
fi

# 2. Validate Docker Compose configuration before any mutation
docker compose config --quiet

# 3. Preserve currently running image as rollback tag (if present)
if docker image inspect casms-backend:latest >/dev/null 2>&1; then
  docker tag casms-backend:latest casms-backend:rollback
  echo "Tagged previous image as casms-backend:rollback"
fi

# 4. Build new Clean Core image BEFORE stopping running backend
export GIT_COMMIT_SHA="$(git rev-parse HEAD 2>/dev/null || echo unknown)"
export BUILD_TIMESTAMP="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
export APP_VERSION="${APP_VERSION:-latest}"

echo "Building Clean Core (be01a) Docker image..."
docker compose build casms-backend

# 5. Ensure PostgreSQL 17 service is up (if local docker compose DB is used) without touching volumes
if [[ "${COREIAM_JDBC_URL}" == *"//casms-db:"* ]]; then
  docker compose up -d casms-db
fi

# 6. Recreate ONLY the backend service (never -v, never auto-restore/seed DB)
echo "Starting updated casms-backend..."
docker compose up -d --no-deps --force-recreate casms-backend

# 7. Verify loopback readiness before declaring deployment healthy
HOST_PORT="${CASMS_HOST_PORT:-8080}"
HEALTH_URL="http://127.0.0.1:${HOST_PORT}/api/public/cruises"
echo "Waiting for Clean Core readiness at ${HEALTH_URL}..."
for i in $(seq 1 30); do
  if curl -fsS "$HEALTH_URL" >/dev/null 2>&1; then
    echo "OK: Clean Core backend healthy at ${HEALTH_URL}"
    docker exec casms-backend cat /app/BUILD_PROVENANCE.txt || true
    echo "=== Deployment complete (rollback image retained at casms-backend:rollback) ==="
    exit 0
  fi
  sleep 2
done

echo "ERROR: Clean Core backend failed health check at ${HEALTH_URL}." >&2
echo "To rollback: docker tag casms-backend:rollback casms-backend:latest && docker compose up -d --no-deps --no-build --force-recreate casms-backend" >&2
exit 1
