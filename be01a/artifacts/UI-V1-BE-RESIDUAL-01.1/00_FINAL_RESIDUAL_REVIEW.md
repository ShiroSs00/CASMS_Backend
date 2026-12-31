# 00 — Final Residual Review Matrix (UI-V1-BE-RESIDUAL-01.1)

- **Date:** 2026-12-31
- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **PR:** `#162` (`fix/ui-v1-be-residual-20261231`)
- **Verified `origin/main` Base SHA:** `a49845eb4e5be466fa8f44e28c183195bfb000c5` (unchanged since PR #160)
- **Previous Reviewed PR HEAD:** `60b11f8d8bb40f517d62118e9283ae1f1e210a1e` (CI `52928090850`)
- **Scope Guardrails:** Backend Java/SQL/DB gate/OpenAPI/tests/docs only. Zero changes to FE, WebBooking, Mobile, APK, AWS/SSM/IAM, SePay, SMTP, OTP, online DB, or historical migrations `B40..V50`.

## F01–F05 Findings & Resolution Matrix

| ID | Priority | Finding / Requirement | Status | Exact Files & Lines | Reproducible Evidence |
|---|---|---|---|---|---|
| **F01** | **P0** | Close rate supersession chain holes: successor UPDATE/DELETE/retire gap creation, superseded predecessor in-place edit bypass, cross-contract `predecessor_rate_id`, A→B→C chain support, snake_case metadata parity, 2-connection concurrency | **FIXED & VERIFIED** | `V51__atomic_rate_supersession_and_history_guards.sql` (`guard_rate`, `guard_rate_supersession_commit` WITH RECURSIVE chain + `AFTER UPDATE OR DELETE`), `CommercialCatalog.java` (`listRates`, `editRate`, `enrichRateView`, `rateTransition`) | `PostgresUiV1BeResidual011AcceptanceTest.f01_rateSupersessionChainCoverageImmutabilityAndConcurrency` (PG17 PASS) + `01_RATE_CHAIN_AND_RACE_EVIDENCE.md` |
| **F02** | **P1** | Complete QA partial fixtures for BOTH `COMMERCIAL` and `CREW_RENTAL` + adjustment + zero-obligation + idempotency/overpay/stale-revision/cross-surface SQL-HTTP parity | **FIXED & VERIFIED** | `PostgresUiV1BeResidual011AcceptanceTest.f02_fullPartialSettlementFixturesCommercialAndCrewRental` | Local PG17 PASS + `02_PARTIAL_DUE_DATE_ACCEPTANCE.csv` & `.md` |
| **F03** | **P1** | Controllable `BookingClock` due-date transitions (`D-1` NOT_DUE, `D 00:00 VN` DUE_TODAY, `D+1`/`D+5` OVERDUE), strict `YYYY-MM-DD` rejecting datetime strings, partial overdue balance (not approved), full-paid clearance, runtime-role SQL negative guards (`INSERT` finalized/paid without `finalized_at`/`finalized_by`/ledger, `FINALIZED -> PAID` without ledger) | **FIXED & VERIFIED** | `ReportingSettlementDtos.java` (`String dueDate`), `ReportingSettlementService.java` (`^\d{4}-\d{2}-\d{2}$` validation), `V52__supplier_settlement_due_date.sql` (`guard_supplier_settlement_immutability`), `PostgresUiV1BeResidual011AcceptanceTest.f03_dueDateClockTransitionsBoundariesAndSqlNegatives` | Local PG17 PASS + `02_PARTIAL_DUE_DATE_ACCEPTANCE.md` |
| **F04** | **P2** | R2/R3/R6 completeness: TEAM successor with omitted `code` reuses `predecessor.code` & increments `version`; complete 4-group (`PRD-`/`OFF-`/`ACT-`/`TEAM-`) auto-code matrix including concurrency; shore per-row `canRevoke`/`revokeBlocker` and live `/api/auth/me` supplier metadata | **FIXED & VERIFIED** | `CommercialCatalog.java:685` (TEAM successor omitted-code reuse), `PostgresUiV1BeResidual011AcceptanceTest.f04_autoCodeFourGroupMatrixAndTeamSuccessorOmittedCode`, `PostgresUiV1BeResidual20261231Test.r2_*`/`r3_*`/`r6_*` | Local PG17 PASS + `04_FINAL_BE_FE_CONTRACT.md` |
| **F05** | **P1** | Canonical OpenAPI update (`BE03_OPENAPI.json`, 326 ops unchanged), reusable sanitized HF03 parity verifier (`scripts/verify-hf03-v52-parity.py`), pristine HF03 V47→V52 live HTTP parity across Finance/ASM/Supplier/pagination/search/detail (26 suppliers / 1,083 grains / 0 delta), updated V51/V52 Flyway CRC32 checksums in `verify-clean-core-db.sh` | **FIXED & VERIFIED** | `be01a/docs/BE03_OPENAPI.json`, `scripts/verify-hf03-v52-parity.py`, `scripts/verify-clean-core-db.sh` (V51=`689198119`, V52=`739898129`) | `03_HF03_PRISTINE_PARITY.csv` & `.md`, `05_CI_AND_RELEASE_GATE.md` |

## Migration Policy & Checksum Proof
- `B40..V50` are **100% untouched** (`V50` CRC32 remains `477277486`).
- `V51` and `V52` exist **only** on unmerged PR #162 (`fix/ui-v1-be-residual-20261231`); verified zero persistent/shared/online DB has applied them (online DB is V48; `main` is V50).
- Updated in-place on PR #162 and rebuilt from pristine disposable PG17:
  - `V51__atomic_rate_supersession_and_history_guards.sql`: CRC32 **`689198119`**
  - `V52__supplier_settlement_due_date.sql`: CRC32 **`739898129`**
- ACL parity remains **198/198 objects** (`CLEAN_CORE_V51_ACL_BASELINE.tsv` & `CLEAN_CORE_V52_ACL_BASELINE.tsv`), owned by `casms_be01a_ddl`, zero superuser `SECURITY DEFINER`, zero trigger bypasses.
