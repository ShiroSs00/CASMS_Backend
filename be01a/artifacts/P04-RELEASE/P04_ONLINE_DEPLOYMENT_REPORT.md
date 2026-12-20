# P04 Online Deployment & Runtime Verification Report (FINAL — PASS)

## 1. Official Release Chain
- **Official `main` SHA Deployed:** `5112df06c380e0bd82d2001b7f451c7612d1cee8` (includes PR #123, #124, #125, #127, #128, #129)
- **Post-Merge `BE01A Clean Core CI`:** Run `50630398730` — **SUCCESS** (`14m43s`, 130/130 Fresh + Full Upgrade Matrix)
- **CodeCommit Sync:** Run `50631949264` — **SUCCESS** (`10s`)
- **CodePipeline (`casms-backend-pipeline`):** Execution `23ad6182-b6f4-4dcc-a691-6459a6932507` — **Succeeded**
- **CodeDeploy (`casms-app / CASMS-CodeDeploy-Role`):** Deployment `d-UGUW1VNYM` — **Succeeded** (`LastSuccessful` updated to `d-UGUW1VNYM`)

## 2. Live Online Verification (`Verify Clean Core Online` Run `50632365039` & `Diagnose AWS Deployment` Run `50632362161`)
- **Workflow `Verify Clean Core Online` (`include_ssm_check=true`):** Run `50632365039` — **SUCCESS**
- **SSM Verification (`CASMS-VerifyCleanCoreOnline`, CommandId `694f8791-0249-4ed5-8f93-3be5b99b5b10`):** **Success**
  - `module=be01a`
  - `source_digest=4088909066e440b9c2c18e073def5934e8ddba90d353df8157659699f30cffdd` (**EXACT match** with `main` `5112df06`)
  - `build_timestamp=2026-12-20T13:35:51Z`
  - `LOCAL_PUBLIC_CRUISES=200`, `LOCAL_AUTH_ME=401`
  - `db=casms_be01a_demo` owned by `casms_be01a_ddl`, PostgreSQL `17.12` (`170012`)
  - `casms_core` base tables = `102`, zero legacy objects in `public`
  - Flyway `B40 + V41..V43` checksums verified (`4/4`)
  - ACL & Ownership parity = `186/186` objects, `0` superuser `SECURITY DEFINER`
  - Operational data baseline preserved: `users=4904, cruises=241, bookings=3029, inspections=241`
- **Public HTTPS Smoke Test (`https://fcraft.io.vn`):**
  - `GET /api/public/cruises` -> `HTTP 200 JSON`
  - `GET /api/auth/me` (anonymous) -> `HTTP 401 JSON`
  - SePay remains safely disabled on shared demo (`COREIAM_SEPAY_ENABLED=false`, `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`).

## 3. Final Gate Status
- `P04_BACKEND_CODE_GO`: **PASS**
- `P04_CODEDEPLOY_ROOT_CAUSE_VERIFIED`: **PASS**
- `P04_CLEAN_CORE_ROLLBACK_SAFE`: **PASS**
- `P04_BACKEND_ONLINE_GO`: **PASS**
- `P04_SHARED_DATABASE_PRESERVED`: **PASS**
- `P04_PROVIDER_E2E_GO`: **PENDING** (SePay Test Mode + SMS/OTP deferred to next phase)
