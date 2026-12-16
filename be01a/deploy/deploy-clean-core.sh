#!/bin/sh
set -eu

# ==============================================================================
# CASMS Clean Core (be01a) — Dedicated Local/Staging Deployment Script
# Builds and starts ONLY be01a/docker-compose.yml under project 'casms-clean-core'.
# Does NOT stop legacy containers, does NOT touch AWS CodeCommit/CodeDeploy.
# ==============================================================================

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
BE01A_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$BE01A_DIR"

if [ ! -f .env ]; then
  echo "ERROR: Missing be01a/.env. Copy be01a/.env.example to be01a/.env and fill synthetic/staging values." >&2
  exit 1
fi

export GIT_COMMIT_SHA="${GIT_COMMIT_SHA:-$(git rev-parse --short HEAD 2>/dev/null || echo unknown)}"
export BUILD_TIMESTAMP="${BUILD_TIMESTAMP:-$(date -u +%Y-%m-%dT%H:%M:%SZ)}"

echo "[1/4] Building dedicated Clean Core container image (be01a only)..."
docker compose -p casms-clean-core -f docker-compose.yml build

echo "[2/4] Starting isolated Clean Core stack..."
docker compose -p casms-clean-core -f docker-compose.yml up -d

echo "[3/4] Waiting for Clean Core Backend health on loopback..."
HOST_PORT="${CLEAN_CORE_HOST_PORT:-8081}"
for i in $(seq 1 40); do
  if curl -fsS "http://127.0.0.1:${HOST_PORT}/api/public/cruises" >/dev/null 2>&1; then
    echo "OK: Clean Core Backend reachable at http://127.0.0.1:${HOST_PORT}"
    break
  fi
  if [ "$i" -eq 40 ]; then
    echo "FAIL: Clean Core Backend did not become healthy in time" >&2
    docker compose -p casms-clean-core logs --tail=80 casms-clean-core-backend
    exit 1
  fi
  sleep 2
done

echo "[4/4] Verifying container provenance & database provisioning..."
docker exec casms-clean-core-backend cat /app/BUILD_PROVENANCE.txt
sh "$SCRIPT_DIR/verify-clean-core-db.sh" casms-clean-core-db
echo "SUCCESS: Isolated CASMS Clean Core deployment verified."
