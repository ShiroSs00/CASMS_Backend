# DATA-04 HF03 Pre-Cutover Approval Checklist (`HF03-PRE-03`)

| Gate | Requirement | Status | Evidence |
|---|---|---|---|
| G1 | HF03 Pristine Import & Restore Parity (107 tables, 196,105 pristine rows, 197/197 ACL, 9/9 Ed25519, 2/2 GLB) | **PASS** | `DATA-03-V47-HF03-FINAL-VERIFY/` + `raw_logs/*_RAW.txt` + `RAW_LOG_INDEX.md` |
| G2 | Enriched 1,346-column Field Matrix, 18-check DQ Trace with real IDs, 234-voyage Finance Parity, 321-op OpenAPI Coverage | **PASS** | `FIELD_MATRIX_ENRICHED.csv`, `DQ_TRACE_ORIGINAL_IDS.csv`, `FINANCE_PARITY_EXTENDED.csv`, `OPENAPI_COVERAGE_REAL.csv`, `API_PARITY_EXTENDED.csv` |
| G3 | Hardened `reset-demo-data.sh` (PC-01..PC-03, PC-05): strict Python `.env` parser/rewriter, container JSON inspect, quiesced backup+restore verify, full health/DB/image gate, fail-closed rollback retaining `maintenance.active` | **PASS** | `scripts/reset-demo-data.sh` + `scripts/test-reset-hardening.sh` (18/18 PASS) + `ROLLBACK_CANDIDATE_FAILURE_LOG.txt` + `RECOVERY_FAILURE_FAIL_CLOSED_LOG.txt` |
| G4 | `provision-clean-core.sh` & `CASMS-ProvisionCleanCoreDemo.json` (PC-04): restore-only `--mode=stage-candidate`, no hardcoded `--db-name` override | **PASS** | `scripts/provision-clean-core.sh`, `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json`, `.github/workflows/provision-clean-core-demo.yml` |
| G5 | Real PG17 Reset-Twice & Quiesced Backup-Restore Drill with 60MB HF03 dump + Live JAR | **PASS** | `RESET_TWICE_ACTUAL.md`, `BACKUP_RESTORE_ACTUAL.md`, `RESET_TEST_MATRIX.csv` |
| G6 | PR #143 CI (`BE01A Clean Core CI`) GREEN including `test-reset-hardening.sh` | **PENDING_PUSH** | Updated in `CI_STATUS.md` after push |
| G7 | AWS Owner Minimal Handoff (dump stage + SSM doc versions + 2 SSM doc ARNs) | **PENDING_OWNER** | `OWNER_MINIMAL_HANDOFF.md`, `AWS_CAPABILITY_MATRIX.csv`, `SSM_DOCUMENT_VERSION_MATRIX.csv` |
| G8 | Provider Payment E2E (SePay live/sandbox) & Full FE/Mobile/POS UI E2E | **NOT_RUN** | Explicitly out of scope for Backend pre-cutover hardening |
| G9 | PR #143 Merge, CodeCommit Sync & Online DB Cutover | **HELD** | Awaits explicit PO/Owner approval after CI GREEN & AWS Owner handoff |
