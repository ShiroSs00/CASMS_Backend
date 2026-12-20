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
- **EC2 / Provenance / DB Gate (SSM `5f6f2d44-e880-4a32-b7e5-85510a23bf13`):** **FAIL (Legacy Compose Drift Detected on EC2)**
  - Exact sanitized stderr from SSM:
    ```text
    error while interpolating services.backend.environment.DB_PASSWORD: required variable DB_PASSWORD is missing a value: DB_PASSWORD is required
    error while interpolating services.backend.environment.DB_URL: required variable DB_URL is missing a value: DB_URL is required
    error while interpolating services.backend.environment.DB_USERNAME: required variable DB_USERNAME is missing a value: DB_USERNAME is required
    error while interpolating services.backend.environment.JWT_SECRET: required variable JWT_SECRET is missing a value: JWT_SECRET is required
    ```
  - **Observed Facts vs. Hypothesis (Pending CodeDeploy Lifecycle Logs):**
    - **Observed Fact 1:** At `10:20:32Z` (run `50612619400`), `CASMS-VerifyCleanCoreOnline` passed 100% against Clean Core `docker-compose.yml` (`services.casms-backend`).
    - **Observed Fact 2:** At `10:21:46Z`, `Sync main to AWS CodeCommit` (`50612754062`) pushed `cfc19c40` to CodeCommit.
    - **Observed Fact 3:** At `10:25:38Z` (run `50613137235`), `docker compose` on EC2 `/home/ubuntu/casms` interpolated a Legacy Compose definition (`services.backend` requiring `DB_PASSWORD`, `DB_URL`, `DB_USERNAME`, `JWT_SECRET`), while the running `casms-backend` container and `casms-db` (`casms_be01a_demo`) remained UP and serving HTTPS `200`/`401`.
    - **Unconfirmed Hypothesis (Requires AWS CodeDeploy Logs):** Because GitHub OIDC (`CASMS-GitHub-DemoOps-Role`) does not have `codedeploy:*`, `codepipeline:*`, or `AWS-RunShellScript` read access, the exact failed lifecycle event (e.g., `Install` file-exists conflict vs `AfterInstall` script failure) and whether CodeDeploy performed an automatic rollback to a prior Legacy revision (`77950733`) **cannot be confirmed until AWS Owner provides sanitized CodeDeploy logs** (see `P04_CODEDEPLOY_ROOT_CAUSE.md` and `P04_AWS_REQUIRED_ACTIONS.md`).

## 4. Required AWS Owner Action to Unblock `P04_R01_ONLINE_RUNTIME_VERIFIED`
Attach the single minimal read-only IAM policy `be01a/artifacts/P04-RELEASE/P04_AWS_DIAGNOSTICS_PERMISSION_REQUIRED.json` to `CASMS-GitHub-DemoOps-Role` (see `P04_GITHUB_ACTIONS_DIAGNOSTICS_REPORT.md` — empirically proven via `Diagnose AWS Deployment` run `50620272537`). Once attached, GitHub Actions will autonomously retrieve the CodePipeline/CodeDeploy failure details without manual log collection. Do NOT blindly apply `file_exists_behavior: OVERWRITE` or manually edit `/home/ubuntu/casms/docker-compose.yml` before confirming the exact failed CodeDeploy lifecycle event.

## 5. Gate Status
- `P04_R01_MAIN_CI_PASS`: **PASS**
- `P04_R01_SHARED_DATABASE_PRESERVED`: **PASS**
- `P04_R01_ONLINE_RUNTIME_VERIFIED`: **BLOCKED (`ACCESS_REQUIRED` for CodeDeploy logs; Legacy Compose drift detected on EC2)**
