# F03 Real Integrated Docker Compose + PostgreSQL 17 Rehearsal (`ZERO MOCKS`)

Executed on a completely isolated disposable Docker Compose stack (`casms-fg-rehearsal`, `postgres:17-alpine` + real `casms-backend:latest` V47 image `sha256:c3b4853fbb98e53a78d75e07958b40bbe74a378509fb8b018cca6e2f7297eb7c` built from compiled `be01a` JAR `a0853a2f`, port `127.0.0.1:18088`) using the official 60,486,333-byte `CASMS_DATA03_V47_HF03_FINAL.dump` (SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`). Zero online resources were touched, and the disposable stack & volume were torn down immediately after completion.

---

## Stage-Candidate vs Reset Naming Design Note
- `provision-clean-core.sh --mode=stage-candidate` creates `casms_be01a_data03_cand_<ts>` strictly as a **restore-only pre-cutover rehearsal / candidate verification database** without mutating `.env` or live traffic.
- `reset-demo-data.sh` creates a fresh timestamped `casms_be01a_data03_demo_<ts>` database directly from the verified baseline dump and atomically switches `.env` to it. Therefore, **a staged `cand_*` DB is NEVER claimed to have been "activated" by `reset-demo-data.sh`** — `stage-candidate` is purely pre-cutover restore/ACL/schema verification on the target host prior to running `reset-demo-data.sh`.

---

## Real Execution Results (All Redacted Raw Logs Under `raw_logs/`)

| Step | Real Script Invoked | Exit Code | Key Verified Evidence | Raw Log |
|---|---|---:|---|---|
| **F03-A** | `scripts/provision-clean-core.sh --mode=stage-candidate` | `0` | Created & verified `casms_be01a_data03_cand_20261227_113806` (`107` tables, `196,105` pristine rows, `197/197` ACL); active `.env` (`casms_be01a_demo`) & running `casms-backend` untouched. | `raw_logs/01_STAGE_CANDIDATE_REAL.txt` |
| **F03-B** | `scripts/reset-demo-data.sh` **(Cycle #1)** | `0` | Switched `casms_be01a_demo` -> `casms_be01a_data03_demo_20261227_113857`; quiesce `0` writers; pre-reset backup SHA-256 `c3c8178bdb883d62...` + full disposable `pg_restore`; `PRISTINE_PRE_BOOT_ROWS=196105`, `POST_BOOT_RUNTIME_ROWS=196107` (+2 expired holds); `PINNED_IMAGE_ID=sha256:c3b4853f...`; 6/6 runtime negative DB guards; HTTP 200/401 + PG runtime session verified; ledger written before clearing `maintenance.active`. | `raw_logs/02_RESET_CYCLE1_REAL.txt` |
| **F03-C** | `scripts/reset-demo-data.sh` **(Cycle #2)** | `0` | Switched `casms_be01a_data03_demo_20261227_113857` -> `casms_be01a_data03_demo_20261227_114101`; pre-reset backup SHA-256 `06712de2b143de73...` + full disposable `pg_restore`; `PRISTINE_PRE_BOOT_ROWS=196105`, `POST_BOOT_RUNTIME_ROWS=196107`; all 4 DBs retained in PG17 (`casms_be01a_demo`, `cand_20261227_113806`, `demo_20261227_113857`, `demo_20261227_114101`). | `raw_logs/03_RESET_CYCLE2_REAL.txt` |
| **F03-D1** | `scripts/reset-demo-data.sh` **(Fault Injection #1 — Rollback SUCCESS)** | `1` | Forced Step 9 candidate failure (`CASMS_EXPECTED_PRISTINE_ROWS=999999`) after quiesce/backup/restore; rollback restored `.env`, re-pinned `PREV_IMAGE_ID`, recreated `casms-backend` on `casms_be01a_data03_demo_20261227_114101`, verified `ROLLBACK_RECOVERY=VERIFIED_PASS`, cleared `maintenance.active`, and confirmed live HTTP 200. | `raw_logs/04_FAULT_INJECTION_ROLLBACK_SUCCESS_REAL.txt` |
| **F03-D2** | `scripts/reset-demo-data.sh` **(Fault Injection #2 — Recovery FAIL Fail-Closed)** + `deploy.sh` + `reset-demo-data.sh` + `provision --mode=preflight` | `1` / `1` / `1` / `0` | Forced candidate failure + rollback timeout (`CASMS_READY_TIMEOUT_SECONDS=1`); `maintenance.active` RETAINED + `recovery-failed-*.report` written; subsequent real `deploy.sh` (`rc=1`) and `reset-demo-data.sh` (`rc=1`) BLOCKED fail-closed; read-only `provision-clean-core.sh --mode=preflight` SUCCEEDED (`rc=0`). | `raw_logs/05_FAULT_INJECTION_RECOVERY_FAIL_CLOSED_REAL.txt`, `raw_logs/06_POST_FAILURE_MUTATOR_BLOCKS_REAL.txt` |
