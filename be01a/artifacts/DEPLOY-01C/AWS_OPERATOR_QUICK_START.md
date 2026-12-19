# CASMS Clean Core — AWS Operator Quick Start Runbook (`DEPLOY-01C.10`)

Single-host EC2 (`ap-southeast-1`, `54.254.103.81`, `https://fcraft.io.vn`, `/home/ubuntu/casms`).

## 1. Prerequisites
- SSH/SSM access to demo EC2 (`ubuntu` user in `docker` group; `docker compose version` >= v2).
- `codedeploy-agent` running (`sudo systemctl status codedeploy-agent`).
- Nginx running with `/api/` proxying to `http://127.0.0.1:8080` (`sudo nginx -t`).
- At least `1 GB` free disk space (`df -h /home/ubuntu/casms`).
- Official verified dump staged outside Git & outside `/home/ubuntu/casms`:
  - Path: `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` (`chmod 0440`)
  - SHA-256: `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`
- Latest `main` (including DEPLOY-01C PR) synced to CodeCommit via manual `Sync main to AWS CodeCommit`.

## 2. Exact Tested Operator Workflow (Run Once on EC2)
```bash
cd /home/ubuntu/casms

# Step 1: Read-only preflight (detects Legacy/missing env, containers, disk, checkpoints)
bash scripts/provision-clean-core.sh --mode=preflight

# Step 2: (If Legacy container is still running) capture Legacy rollback checkpoint
bash scripts/preserve-legacy-checkpoint.sh

# Step 3: Explicit first-time demo env + DATA-02 V43.2.1 provisioning
# (Safe to re-run with --mode=resume if interrupted; preserves existing valid DB & secrets)
CASMS_PROVISION_TARGET_ENV=demo \
CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
bash scripts/provision-clean-core.sh --mode=init \
  --db-name=casms_be01a_demo \
  --dump-file=/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump

# Step 4: Deploy Clean Core Backend (verifies provenance, DB gate, Hibernate & readiness)
bash scripts/deploy.sh

# Step 5: Verify local loopback API
curl -fsS http://127.0.0.1:8080/api/public/cruises | head -c 300 && echo
curl -s -o /dev/null -w "auth_me_http=%{http_code}\n" http://127.0.0.1:8080/api/auth/me

# Step 6: Verify HTTPS public API through Nginx
curl -fsS https://fcraft.io.vn/api/public/cruises | head -c 300 && echo
curl -s -o /dev/null -w "https_auth_me_http=%{http_code}\n" https://fcraft.io.vn/api/auth/me
```
- **No manual SQL editing, migration reruns, or DB regeneration required.**
- **Existing PostgreSQL Volume / Credentials Note (`R10`):** If `casms-db` or `casms_pg17_data` already exists on EC2, `provision-clean-core.sh` will NOT generate conflicting random passwords or alter existing PostgreSQL role passwords; ensure `/home/ubuntu/casms/.env` contains the existing matching `COREIAM_DDL_PASSWORD` / `COREIAM_RUNTIME_PASSWORD` before running `--mode=init` or `--mode=resume`.
- **Demo Access Verification:** Before opening public websites, verify unauthenticated `/api/auth/me` returns `HTTP 401`, `COREIAM_SEPAY_ENABLED=false`, `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`, and never publish default demo credentials publicly.
- **Repeatable Local Regression:** `bash scripts/test-deploy-01c-regression.sh --fast` (CI-safe) or `--full <dump_file>` (disposable Docker + PG17).
- **Emergency Rollback:** `bash scripts/rollback-clean-core.sh --mode=app-update` (Clean Core update) or `bash scripts/rollback-clean-core.sh --mode=initial-cutover` (initial cutover to preserved Legacy checkpoint).
