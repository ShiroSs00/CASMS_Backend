# CASMS — DATA-04 HF03 Final Gate Decision

| Gate | Verdict | Evidence & Rationale |
|---|---|---|
| **1. DATA Baseline** | **PASS** | `CASMS_DATA03_V47_HF03_FINAL.dump` immutable (`60,486,333` B, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`); `107` tables, `1,346` columns, `196,105` exact static rows (`+2` post-boot hold-expiry rows documented separately), `197/197` ACL, Flyway `B40 + V41..V47`. See `00_BASELINE_AND_SHA.md`. |
| **2. Code Release (PR #143)** | **GO REVIEW** | F01 shared fail-closed guard (`lib-ops-guard.sh`), removal of `CASMS_RESET_SKIP_BACKEND_INSPECT`, `--type container` + `env -u` P0 fixes, immutable rollback, atomic ledger order, 24/24 unit/mock tests (`02_REGRESSION_MATRIX.csv`), F02 9/9 live checks reconciled + 1 external provider `NOT_RUN` (`04_API_CHECK_RECONCILIATION.csv`), CI GREEN on PR #143. |
| **3. Integrated Rehearsal (F03)** | **PASS** | Real disposable Docker Compose (`postgres:17-alpine` + V47 `casms-backend` container, zero mocks): `stage-candidate` PASS, `reset-demo-data.sh` Cycle #1 & Cycle #2 PASS, Fault Injection #1 (Rollback SUCCESS) PASS, Fault Injection #2 (Fail-Closed + `deploy`/`reset` blocked + `preflight` allowed) PASS. See `03_REAL_RESET_DRILL.md` & `raw_logs/01..06_*.txt`. |
| **4. AWS Readiness** | **WAIT_OWNER** | OIDC, `Verify Clean Core Online` (Run `52059351838`), and `Diagnose AWS Deployment` (Run `52059361679`) work; waiting on AWS Owner for 3 minimal steps (2 SSM doc ARNs proven denied in Runs `52059370597` & `52090612440`, SSM doc version updates, and staging HF03 dump on EC2). See `05_GITHUB_ACTIONS_AND_OWNER_BLOCKERS.md`. |
| **5. ONLINE CUTOVER** | **NO-GO (HELD)** | Intentionally held per guardrails until user approves PR #143 merge, AWS Owner completes the 3-step handoff, and online read-only audit + live backup/restore proof succeed. |

## Approved Cutover Sequence (Only After Explicit User Approval)
1. Review & merge PR #143 into `main` -> verify post-merge CI GREEN.
2. AWS Owner executes the 3 minimal steps in `05_GITHUB_ACTIONS_AND_OWNER_BLOCKERS.md`.
3. Manual dispatch `sync-codecommit.yml` on `main` (code deployment only; does not mutate DB).
4. Manual dispatch `Fleet Demo Audit & Backup Only` (`mode=audit`, then `mode=backup-only` with restore proof).
5. Manual dispatch `Provision Clean Core Demo` (`mode=stage-candidate`) to verify HF03 restore/ACL on live EC2 without touching active DB.
6. Manual dispatch `Reset Demo Data` (`RESET_DEMO_DATA`) for controlled cutover -> online BE/FE smoke by role -> keep or rollback decision.
