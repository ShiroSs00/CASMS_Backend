# 06 — Regression & Release Gate (`UI-V1-BE-RESIDUAL-20261231`)

## 1. Migration & Schema Gate
- **V51:** `V51__atomic_rate_supersession_and_history_guards.sql` — CRC32 `-266935726`
- **V52:** `V52__supplier_settlement_due_date.sql` — CRC32 `501282928`
- **Historical Checksums:** `B40..V50` untouched (`V50 = 477277486`).
- **Base Tables:** `107` (`casms_core`).
- **ACL Baseline:** `198` objects (`scripts/CLEAN_CORE_V51_ACL_BASELINE.tsv`, `scripts/CLEAN_CORE_V52_ACL_BASELINE.tsv` — +1 DDL-owned trigger function `casms_core.guard_rate_supersession_commit()`).
- **DB Gate & CI:** Updated `scripts/verify-clean-core-db.sh` (`43..52`, V51/V52 checksums) and `.github/workflows/be01a-clean-core-ci.yml` (`--require-version=52` + V51/V52 JAR verification).

## 2. Local PostgreSQL 17 & HF03 Verification Logs
- **Targeted PG17 Integration Run (`PostgresUiV1BeResidual20261231Test`, `PostgresUiV1BeBusinessHardeningTest`, `PostgresReportingSettlementTest`):** **10/10 PASS** (0 failures, 0 errors, `TEST_RC=0`).
- **Real Restored HF03 (`CASMS_DATA03_V47_HF03_FINAL.dump`) Upgrade `V47 → V52`:**
  - `PG_RESTORE_RC=0`, `HF03_V52_READY=True`, Hibernate `ddl-auto=validate` PASS.
  - `913` legacy settlements preserved with `0` non-null `due_date`.
  - Live HTTP parity across `26/26` suppliers (`1,083` grains, `0` mismatches): `paidVnd = 9,047,621,000`, `outstandingFinalizedVnd = 725,283,500`, `unsettledAndCommittedVnd = 1,834,312,000`, `totalOpenObligationVnd = 2,559,595,500`, `overdueFinalizedVnd = 0`, `unknownDueDateOutstandingVnd = 725,283,500` (`HF03_V52_VERIFY_RC=0`).

## 3. GitHub Actions CI & PR Gate
- **Branch:** `fix/ui-v1-be-residual-20261231`
- **Pull Request & Full CI Run:** Verified on GitHub Actions `BE01A Clean Core CI` (all 17 steps: 201 PG17 tests, `verify-clean-core-db.sh --require-version=52`, upgrade lineages `V34..V46 → V52`, single-backend JAR check, deployment script tests).
- **Guardrails Confirmed:** No auto-merge, no AWS deploy, no CodeCommit sync, no online DB mutation/reset, no FE/Mobile/APK/SePay/SMTP/OTP changes.
