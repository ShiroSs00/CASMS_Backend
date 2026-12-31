# 03 — QA Fixtures & Real HF03 @ V52 Parity Report (R4 / R7)

## 1. Pristine HF03 Restore & Flyway V47 → V52 Verification
- **Source Dump:** `CASMS_DATA03_V47_HF03_FINAL.dump` (`SHA-256: b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`) — untouched.
- **Disposable DB:** `casms_be01a_hf03` on isolated local PostgreSQL 17.12 (`127.0.0.1:55434`, `casms_be01a_ddl` / `casms_be01a_runtime`).
- **Flyway Upgrade Result:** `V47 → V48 → V49 → V50 (477277486) → V51 (-266935726) → V52 (501282928)` — all `success=t`, `107` base tables, Hibernate `ddl-auto=validate` PASS.
- **Legacy Settlement Preservation:** `913` total settlements (`844 PAID`, `69 FINALIZED`), `0` non-null `due_date` values (zero synthetic backfill!).
- **Live HTTP Parity (`/api/internal/finance/supplier-payables` + `/api/internal/finance/suppliers/{id}/statement` across 26/26 suppliers, 1,083 grains, 0 mismatches):**
  - `totalPaidVnd`: `9,047,621,000 VND` (delta `0`)
  - `totalFinalizedApprovedVnd`: `9,772,904,500 VND` (delta `0`)
  - `totalFinalizedOutstandingVnd`: `725,283,500 VND` (delta `0`)
  - `unsettledAndCommittedVnd`: `1,834,312,000 VND` (`planned 568,549,000` + `inProgress 132,680,500` + `pending 1,133,082,500`, delta `0`)
  - `totalOpenObligationVnd`: `2,559,595,500 VND` (delta `0`)
  - `totalOverdueFinalizedVnd`: `0 VND` (delta `0`)
  - `totalUnknownDueDateOutstandingVnd`: `725,283,500 VND` (delta `0`)
  - `totalDiscrepancyVnd`: `0 VND`

## 2. Reproducible Disposable QA Fixtures (R4)
- Implemented in automated PostgreSQL 17 integration suites (`PostgresUiV1BeResidual20261231Test.r4r5_financeSelectedDueDateValidationOverdueAndLegacyUnknown` and `PostgresUiV1BeBusinessHardeningTest.be01_canonicalPayableAmountsAdjustmentsPartialZeroAndDualGrain`) using real Finance HTTP endpoints (`generate` → `adjustments` → `finalize` with `dueDate` → `payments` with `clientPaymentId` & `QA-R4-*` evidence):
  - **COMMERCIAL partial settlement:** `1,000,000 VND` finalized with `dueDate = TODAY` (`DUE_TODAY`), paid `400,000 VND` → `PARTIALLY_PAID` / `FINALIZED_PARTIALLY_PAID`, remaining `600,000 VND`; idempotent replay verified; overpayment (`700,000 > 600,000`) rejected (`409`).
  - **COMMERCIAL adjusted + partial settlement:** `1,000,000 + 200,000 - 50,000 = 1,150,000 VND` finalized with `dueDate = TODAY+15`, paid `400,000 VND` → remaining `750,000 VND`.
  - **CREW_RENTAL zero-obligation settlement:** `1,000,000 - 1,000,000 = 0 VND` finalized without `dueDate` → auto `PAID`, `ZERO_OBLIGATION`, `dueDateStatus=NOT_APPLICABLE`.
- **Online Guard:** Zero records created on online DB; online demo remains unmodified.
