# CASMS — `BE-R2-FINAL-RELEASE` Final Report

## 1. Completed Gates
- **Gate 0 (Baseline & Ancestry):** Verified `origin/main` (`6363b79f`), PR #130 (`978dfb62`) direct ancestor of PR #133 (`8d2b7da2`), `sync-codecommit.yml` strictly `workflow_dispatch`.
- **Gate 1 (B1 + B2 + B3 Final Hotfix on PR #133):**
  - **B1 (`R2_FINAL_CONTRACT_PASS = PASS`):** Unified `JOIN casms_core.ship s` in count + page queries and added `s.name` Vietnamese accent-insensitive search. Verified `size=1` vs `size=20` execute identical JDBC statement counts.
  - **B2 (`SALE_FILTER_COMPATIBILITY = PASS`):** Added exact canonical internal `saleState` (`NOT_YET_OPEN | OPEN | SUSPENDED | CLOSED`) projection and server-side query filter in `GET /api/cruises/summary` using `clock.now()` with zero N+1, zero readiness aggregation, and bit-for-bit parity against `GET /api/cruises/{id}`.
  - **B3:** Updated OpenAPI, sequence diagram, `OPS-SUPPLIER-R2` artifacts, and added `beR2Final_cruiseSummaryShipNameSearchAndCanonicalSaleStateParity` -> **CI Run `51154814441` PASS (142/142 Fresh/V40/V37, V36/V35/V34 targeted, 315 HTTP ops)**.
- **Gate 3 Step 1 (`IAM_R01_MAIN_GO = PASS`):** Merged PR #130 into `main` (`c89f3900e9eacb073732758524ce3020b2749095`); post-merge `main` CI Run `51154956282` **PASS (136/136)**.
- **Gate 3 Step 2 (`BE_R2_MAIN_GO = PASS`):** Merged PR #133 cleanly on top of `c89f3900` into `main` (`65bb09acee5ffa10c28796613a71eb6c0a2f04b8`, zero duplicate V44); final post-merge `main` CI Run `51161938261` (Job `158009238968`, 15m46s) **PASS (142/142 Fresh/V40/V37, V36/V35/V34 targeted)**.

## 2. Explicit Gate 2 / Gate 4 Blocker (Why AWS Deploy Is Withheld)
- **Live AWS Provenance Verified (Run `51153901740` & `51155044001`):** `casms-backend` is running pre-V44 `source_digest=40889090...`, `casms_be01a_demo` is on PG 17.12, Flyway V43 (4/4), 186/186 ACL, live data `users=4904, cruises=241, bookings=3029, inspections=241`.
- **Critical Rollback Finding:** Old pre-V44 image has `validate-on-migrate: true` without `*:missing` ignore; once V44 runs on `casms_be01a_demo`, rolling back to the pre-V44 image alone will fail Flyway startup validation.
- **Required Single AWS Owner Action (`DB_V44_DEPLOY_READY = ACCESS_REQUIRED`):** Take a live `pg_dump -Fc` backup of `casms_be01a_demo` (exact command in `V44_BACKUP_ROLLBACK_GATE.md`), confirm backup SHA-256 & `pg_restore --list`, then authorize `Sync main to AWS CodeCommit`.
