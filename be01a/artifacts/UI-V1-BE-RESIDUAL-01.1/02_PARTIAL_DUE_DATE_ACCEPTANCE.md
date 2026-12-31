# 02 — Partial Settlement Fixtures & Due-Date Runtime Acceptance (F02 + F03)

## 1. Reproducible QA Fixture Runner (Disposable PG17 Only)
Target integration test class: `PostgresUiV1BeResidual011AcceptanceTest`
- Method F02: `f02_fullPartialSettlementFixturesCommercialAndCrewRental`
- Method F03: `f03_dueDateClockTransitionsBoundariesAndSqlNegatives`

Exact invocation (against a disposable `casms_be01a_*` PG17 database):
```bash
COREIAM_DATABASE_NAME=casms_be01a_test \
COREIAM_JDBC_URL=jdbc:postgresql://127.0.0.1:5432/casms_be01a_test \
COREIAM_DDL_USER=casms_be01a_ddl COREIAM_DDL_PASSWORD=<disposable_ddl_pw> \
COREIAM_RUNTIME_USER=casms_be01a_runtime COREIAM_RUNTIME_PASSWORD=<disposable_rt_pw> \
COREIAM_TOKEN_SECRET=<base64_32_byte_disposable_secret> \
mvn -B -f be01a/pom.xml test -Dtest=PostgresUiV1BeResidual011AcceptanceTest
```

## 2. F02 — Partial Settlement Fixtures (Both `COMMERCIAL` & `CREW_RENTAL`)
- **COMMERCIAL partial:** `payable=1,000,000`, finalized with valid `dueDate`, partial payment `400,000` → `status=FINALIZED`, `paymentProgressStatus=PARTIALLY_PAID`, `obligationStatus=FINALIZED_PARTIALLY_PAID`, `outstanding=600,000`.
- **CREW_RENTAL partial:** `payable=2,000,000`, finalized with valid `dueDate`, partial payment `750,000` → `status=FINALIZED`, `paymentProgressStatus=PARTIALLY_PAID`, `obligationStatus=FINALIZED_PARTIALLY_PAID`, `outstanding=1,250,000`; subsequently paid remaining `1,250,000` → `status=PAID`, `outstanding=0`, `dueDateStatus=NOT_APPLICABLE`, original `dueDate` preserved.
- **COMMERCIAL adjustment + partial:** `payable=1,000,000`, pre-finalize adjustment `+150,000` (`approved=1,150,000`), post-finalize adjustment rejected (`409`), partial pay `400,000` → `outstanding=750,000`.
- **CREW_RENTAL zero-obligation:** `payable=2,000,000`, adjustment `-2,000,000` (`approved=0`), finalized without `dueDate` → `status=PAID`, `dueDateStatus=NOT_APPLICABLE`, `0` rows in `supplier_settlement_payment`.
- **Negative & Parity Checks:** Idempotent replay (`201`), same `clientPaymentId` with altered payload (`409`), overpayment (`409`), future `paymentDate` (`400`), cross-surface parity across Finance Statement, Finance Payables (`?q=`), Supplier Dashboard (`0` delta).

## 3. F03 — Due-Date Clock Transitions, Validation & DB Integrity
- **Strict Format Validation (Fixed in 01.1):** `SettlementFinalizeRequest.dueDate` changed to `String` validated against `^\d{4}-\d{2}-\d{2}$` + `LocalDate.parse()` so datetime strings (e.g. `2027-06-15T10:00:00Z`) and invalid dates (`2027-13-99`) return structured `400 SETTLEMENT_DUE_DATE_INVALID` (`field="dueDate"`) with zero mutation.
- **Controllable `BookingClock` Transitions (`dueDate = 2027-06-15` VN):**
  - `2027-06-14T16:59:59Z` (`2027-06-14 23:59:59` VN = `D-1`): `NOT_DUE`, `isOverdue=false`, `overdueDays=0`, `overdueFinalizedVnd=0`.
  - `2027-06-14T17:00:00Z` (`2027-06-15 00:00:00` VN = `D`, while UTC is still June 14): `DUE_TODAY`, `isOverdue=false`, `overdueDays=0`, `overdueFinalizedVnd=0`.
  - `2027-06-15T17:00:00Z` (`2027-06-16 00:00:00` VN = `D+1`): `OVERDUE`, `isOverdue=true`, `overdueDays=1`.
  - Partial pay `400,000` then advance to `D+5` (`2027-06-20` VN): `OVERDUE`, `isOverdue=true`, `overdueDays=5`, `overdueFinalizedVnd=600,000` (outstanding balance, NOT approved `1,000,000`).
  - Final payment `600,000`: `status=PAID`, `dueDateStatus=NOT_APPLICABLE`, `isOverdue=false`, `overdueDays=0`, `overdueFinalizedVnd=0`, `dueDate=2027-06-15` preserved.
- **Hardened V52 Runtime-Role SQL Negative Guards:**
  - `DRAFT`/`READY_FOR_REVIEW` with non-null `due_date` → `23514` rejected.
  - `INSERT` `FINALIZED`/`PAID` without `finalized_at` or `finalized_by` → `23514` rejected.
  - `INSERT` positive `PAID` directly (bypassing payment ledger) → `23514` rejected.
  - `UPDATE` `DRAFT -> PAID` directly for positive settlement → `23514` rejected.
  - `UPDATE` `FINALIZED -> PAID` when `SUM(supplier_settlement_payment.amount_vnd) <> approved_amount_vnd` → `23514` rejected (while preserving legitimate legacy `due_date IS NULL` payments).
  - `UPDATE` `due_date` on `FINALIZED`/`PAID` → `23514` rejected.
- **RBAC & Isolation:** `OPS`/`ASM`/`PASSENGER` finalize → `403`; `SUPPLIER B` reading `SUPPLIER A` settlement → `403`/`404`.
