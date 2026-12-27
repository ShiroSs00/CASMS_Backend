# DATA-04 — Final Database Cutover & Reset Baseline Transition Report

- **Date (ICT):** 2026-12-27
- **Repository / Module:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA:** `a0853a2f11a6b82d37d25e0d972638b83435e05a`
- **DATA-04B PR / Branch:** PR #143 (`feat/data04-v47-cutover-and-reset-baseline`), verified code HEAD `05c4ce36d258e1484404939eebd04aa5a2e35845`, `BE01A Clean Core CI` Run `52077078144` (**PASS**, 16m10s)
- **Official DATA-03 Dump:** `CASMS_DATA03_V47_HF02_FINAL.dump` (`SHA-256: 077450ac84b447bfc278fcb3fabe398b67c7c8507a27ba7e37bf594a03af070e`)
- **Current Gate:** **`DATA04_PRE_CUTOVER_READY_PENDING_AWS_AND_PO`** (`DATA04_ONLINE_FINAL_GO` held until DATA-04D online cutover & live DATA-03 reset are executed and verified)

## 1. Completed Scope

- **DATA-04A (Live Audit):** Verified live EC2 via `Verify Clean Core Online` (Run `52059351838`, SSM `0c1cb51c-e826-499e-9e75-d8aafb05ae31`, `BACKEND_ONLINE_GO=PASS`: `casms_be01a_demo`, PG `17.12`, Flyway `B40+V41..V47`, `107` tables, `197/197` ACL, `users=4904, cruises=241, bookings=3029`) and `Diagnose AWS Deployment` (Run `52059361679`, `DENIED: []`). Confirmed exact single missing IAM/SSM delta on Run `52059370597` (`CASMS-FleetReadOnlyAudit` & `CASMS-BackupDemoDbOnly`).
- **DATA-04B (Reset & Deployment Baseline Transition):** Transitioned active baseline manifest, `verify-clean-core-db.sh`, `restore-clean-core-db.sh`, `reset-demo-data.sh`, `provision-clean-core.sh`, `reset-demo-data.yml`, and all 5 Custom SSM Documents to **DATA-03 V47 HF02** (`107` tables, `196,107` pristine rows, `197/197` ACL, `8/8` Flyway checksums), with dynamic active demo DB detection (`^casms_be01a_(demo|data03_demo)[a-z0-9_]*$`), shared `casms-ops.lock`, and 12/12 contract tests in `scripts/test-fleet-backup-audit.sh`. Retained `DATA02_V43_2_1_RELEASE_MANIFEST.sha256` strictly for rollback.
- **DATA-04C (Pre-Cutover Stop):** Local isolated PG17 restore drill & BE V47 runtime verification passed 100% (`16` public / `8` sellable, `0` blockers). Stopped cleanly before touching live JDBC URL or online traffic.

## 2. Exact Next Steps Before DATA-04D Cutover

1. Merge DATA-04B PR into `main` after `BE01A Clean Core CI` passes 100%.
2. **AWS Owner (1-time):**
   - Upload `CASMS_DATA03_V47_HF02_FINAL.dump` to `/var/lib/casms/baselines/CASMS_DATA03_V47_HF02_FINAL.dump` (`0750/0440 root:ubuntu`, verify SHA-256 `077450ac...`).
   - Create/update the 5 Custom SSM Documents from `main` (`CASMS-FleetReadOnlyAudit`, `CASMS-BackupDemoDbOnly`, `CASMS-ResetDemoData`, `CASMS-ProvisionCleanCoreDemo`, `CASMS-VerifyCleanCoreOnline`) and update ONLY `CASMS-DemoOps-SSM-Policy` on `CASMS-GitHub-DemoOps-Role` (retaining all existing OIDC/CodeDeploy policies).
3. Run `Fleet Demo Audit & Backup Only` (`mode=audit` → `mode=backup-only`) to capture verified pre-cutover backup of `casms_be01a_demo`.
4. With Product Owner cutover approval, execute DATA-04D cutover & verify online `54/54` logins, `234/234` readiness, `16` public / `8` sellable, Finance Dashboard, 3D GLB, and `Reset Demo Data` before declaring `DATA04_ONLINE_FINAL_GO`.
