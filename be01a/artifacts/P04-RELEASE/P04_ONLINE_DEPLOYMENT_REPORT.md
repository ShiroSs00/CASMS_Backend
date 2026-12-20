# P04 Online Deployment & Runtime Verification Report (R01.4)

## 1. Pre-Deploy Read-Only Verification (`50612619400`)
- **Workflow:** `Verify Clean Core Online` (`include_ssm_check=true`) on `main`
- **SSM Command ID:** `d88202e2-8bd4-4b27-b8da-ba07f1b23c3f` (`CASMS-VerifyCleanCoreOnline`) — **PASS**
- **Verified Pre-Deploy State:**
  - `module=be01a`
  - `source_digest=4d3b963a2af5bd977c020159558aef217e3486bd91eb576abab38b526505f428`
  - `build_timestamp=2026-12-19T13:22:17Z`
  - Database: `casms_be01a_demo` (owned by `casms_be01a_ddl`), PostgreSQL 17.12 (`170012`)
  - Schema: 102 `casms_core` base tables, 0 legacy objects in `public`
  - Flyway: `B40 + V41..V43` checksums verified (4/4)
  - ACL & Ownership: 186/186 parity, 0 superuser `SECURITY DEFINER`
  - Live data baseline: `users=4904, cruises=241, bookings=3029, inspections=241`
  - Environment safety: `COREIAM_SEPAY_ENABLED=false`, `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`
- **Guardrails Honored:** No `provision-clean-core.sh --mode=init`, no DATA-02 restore, no `Reset Demo Data`, no booking creation on shared DB.

## 2. CodeCommit Sync (`50612754062`)
- **Workflow:** `Sync main to AWS CodeCommit` on `main` (`cfc19c40838368605ee4794d008feb4078ab9638`) — **SUCCESS** (`16s`).
- **Expected Post-Deploy `SOURCE_DIGEST`:** `8ad567388f4019274bc2e72995d32bda2ac6a466c98720ef68cc38d3a4714497`.

## 3. Post-Deploy Verification (`50613137235`) — BLOCKER DETECTED
- **Public HTTPS Smoke Test (Read-Only):** **PASS**
  - `GET https://fcraft.io.vn/api/public/cruises` -> `HTTP 200 JSON` (9 cruises; sample `F2-CR-0221`: `sellable=true`, `transactionReady=false`)
  - `GET https://fcraft.io.vn/api/public/cruises/8a3534d8-9c4d-5581-9103-b553dc3f7536` -> `HTTP 200 JSON` (5 cabin types, 3 packages)
  - `GET https://fcraft.io.vn/api/auth/me` (unauthenticated) -> `HTTP 401 JSON`
- **EC2 / Provenance / DB Gate (SSM `5f6f2d44-e880-4a32-b7e5-85510a23bf13`):** **FAIL (CodeDeploy Rollback to Legacy Compose Bundle)**
  - Exact sanitized stderr from SSM:
    ```text
    error while interpolating services.backend.environment.DB_PASSWORD: required variable DB_PASSWORD is missing a value: DB_PASSWORD is required
    error while interpolating services.backend.environment.DB_URL: required variable DB_URL is missing a value: DB_URL is required
    error while interpolating services.backend.environment.DB_USERNAME: required variable DB_USERNAME is missing a value: DB_USERNAME is required
    error while interpolating services.backend.environment.JWT_SECRET: required variable JWT_SECRET is missing a value: JWT_SECRET is required
    ```
  - **Root Cause Analysis:**
    1. Prior to this push, Clean Core had been deployed directly on EC2 via SSM/manual bundle (DEPLOY-03E), so AWS CodeDeploy's last recorded *successful* revision was still Legacy (`77950733`, which uses `services.backend` with `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`/`JWT_SECRET`).
    2. When `Sync main to AWS CodeCommit` triggered CodePipeline -> CodeDeploy for `cfc19c40`, CodeDeploy's `Install` or `AfterInstall` step failed (most likely pre-existing files in `/home/ubuntu/casms` without `file_exists_behavior: OVERWRITE` or a CodeDeploy hook error) and CodeDeploy **auto-rolled back `/home/ubuntu/casms/docker-compose.yml`** to Legacy `77950733`.
    3. The running `casms-backend` Clean Core container and `casms-db` (`casms_be01a_demo`) remained UP and unaffected, which is why HTTPS `200`/`401` continued serving cleanly.

## 4. Required AWS Owner Action to Unblock `P04_R01_ONLINE_RUNTIME_VERIFIED`
1. Inspect `/var/log/aws/codedeploy-agent/codedeploy-agent.log` and the failed CodeDeploy deployment ID in AWS Console (`ap-southeast-1`) to confirm the exact failure reason (`Install` file-exists vs `AfterInstall` hook).
2. Ensure the CodeDeploy deployment group uses `file_exists_behavior=OVERWRITE` (or clean stale untracked files under `/home/ubuntu/casms` while preserving `.env` and `/var/backups/casms/cutover-checkpoint`), then redeploy `cfc19c40838368605ee4794d008feb4078ab9638` (or the subsequent `main` SHA after SePay response fix).
3. Re-run GitHub Actions workflow `Verify Clean Core Online` (`include_ssm_check=true`) and confirm `source_digest` matches the deployed `main` SHA and `BACKEND_ONLINE_GO = PASS`.

## 5. Gate Status
- `P04_R01_MAIN_CI_PASS`: **PASS**
- `P04_R01_SHARED_DATABASE_PRESERVED`: **PASS**
- `P04_R01_ONLINE_RUNTIME_VERIFIED`: **BLOCKED (AWS CodeDeploy rollback — operator log check & redeploy required)**
