# CASMS CLEAN-06 — Final Release & Acceptance Report

## 1. Release Metadata
- **Repository**: `ShiroSs00/CASMS_Backend`
- **Module**: `be01a/` (`com.casms:casms-be01a`, Java 21, Spring Boot 3.3.4, PostgreSQL 17.12)
- **Base `main` SHA**: `57025643d57d9807e5052938c3c6328cf590b332` (CLEAN-05 PR #105)
- **Working Branch**: `clean/06-finance-settlement`
- **Migration Lineage**: `V1–V31` (V1–V30 bytes & checksums unchanged)
- **New Migration**: `V31__clean06_finance_settlement_guards.sql`
  - **Flyway Checksum**: `1254601291`
  - **Success**: `true`
- **Base Tables (`casms_core`)**: `87`
- **Runtime HTTP Operations**: `263` (`+6` new Finance workspace endpoints; `263/263` OpenAPI & sequence-diagram inventory parity)
- **Canonical HumanRoles**: `9` (unchanged)
- **Production JAR SHA-256**: `41C9840E3DFB389F023EF4BB9C72E72FA852B85575BC7CB19CF3677FBD2B38FE`

## 2. Verification Evidence
| Gate | Command / Environment | Result |
|---|---|---|
| Fresh `V1–V31` PostgreSQL 17 | `mvn -f be01a/pom.xml -B clean test` (`casms_be01a_c06_fresh`) | **100/100 PASS** (0 failures, 0 errors, 0 skipped) |
| Upgrade `V30 -> V31` PostgreSQL 17 | Seeded at `57025643` -> upgraded & tested at HEAD (`casms_be01a_c06_upgrade`) | **100/100 PASS** (0 failures, 0 errors, 0 skipped) |
| Golden Financial Acceptance | `PostgresClean06FinanceSettlementTest#goldenFinancialAcceptanceAndFullSettlementLifecycle` | **PASS** (exact actual profit `47,800,000 VND`) |
| Multi-Threaded Concurrency | `PostgresClean06FinanceSettlementTest#concurrentSettlementGenerationAndPaymentBounds` | **PASS** (1 settlement per supplier; overpayment blocked) |
| OpenAPI & Sequence Parity | `PostgresFleetTest` (11/11) | **PASS** (`263/263` ops) |
| Flyway Checksum Lock (`V1–V30`) | `public.flyway_schema_history` | **PASS** (`V30=207159248`, `V29=-911092722`, `V28=30138144`, `V31=1254601291`) |
| JAR Package Build | `mvn -f be01a/pom.xml -B package -DskipTests` | **PASS** |
| Deployment Safety | `.github/workflows/sync-codecommit.yml` | **PASS** (manual `workflow_dispatch` only; zero automatic AWS triggers) |

## 3. Closed Findings Summary (`C06-F01` -> `C06-F12`)
- **C06-F01**: Inclusive `Asia/Ho_Chi_Minh` upper bound (`to.plusDays(1)`), `from > to -> 400`, `java.sql.Timestamp` JDBC binding.
- **C06-F02**: `verifiedReceiptsVnd` sourced from `verified_bank_transaction`; canonical V13 enum literals (`OVERPAID`, `LATE_AFTER_EXPIRY`); explicit `confirmedBookingValueVnd`, `matchedReceiptsVnd`, `unallocatedReceiptsVnd`, `overpaymentExcessVnd`, `underpaidAmountVnd`.
- **C06-F03**: Strict `dateBasis` allowlists (`FINANCE_DATE_BASES` 4 values, `SUPPLIER_DATE_BASES` 2 values; invalid -> `400`) with real SQL filtering.
- **C06-F04**: Unified 5-gate `evaluateSettlementReadiness()` enforced on both `generate` and `finalize` + diagnostic endpoint `GET /api/internal/finance/cruises/{cruiseId}/settlement-readiness`.
- **C06-F05**: Approved `0 VND` settlement transitions immediately to `PAID` on `finalize`.
- **C06-F06**: Reject future `paymentDate` (`400`), row-lock `FOR UPDATE`, strict 4-field `clientPaymentId` replay validation (`409` on mismatch), V31 trigger `supplier_settlement_payment_bounds_guard`.
- **C06-F07**: Block adjustments on `FINALIZED`/`PAID` settlements in service (`409`) and V31 SQL trigger `guard_supplier_settlement_immutability`.
- **C06-F08**: Cohort completeness fields (`completeCruiseCount`, `incompleteCruiseCount`, `completedRealizedProfitSubtotalVnd`) + `realizedProfitVnd = null` when full cohort incomplete.
- **C06-F09**: `supplierFinancialStatement` filters settlements strictly to `(from, to, dateBasis)` cruise cohort.
- **C06-F10**: `supplierPayables` supports `supplierKind`, `settlementStatus`, `q` filters and exposes `unsettledAccruedVnd` & `discrepancyVnd`.
- **C06-F11**: Actual cost guards (`IN_PROGRESS`/`COMPLETED` only, revision check on `SUBMITTED` overwrite, Maker != Checker, V31 immutable `VERIFIED` + append-only `cruise_cost_history`).
- **C06-F12**: **`DECISION_REQUIRED`** — outbound customer refund/recovery disbursement policy documented in `CLEAN06_PAYMENT_RECONCILIATION_CONTRACT.md`; manual reconciliation resolution preserved.

## 4. Acceptance Status Flags
- `CLEAN06_FINANCIAL_FORMULA_PASS`: **PASS**
- `CLEAN06_DATE_BASIS_PASS`: **PASS**
- `CLEAN06_RECEIPTS_PASS`: **PASS**
- `CLEAN06_RECONCILIATION_PASS`: **PASS**
- `CLEAN06_COST_VERIFICATION_PASS`: **PASS**
- `CLEAN06_PAYABLES_PASS`: **PASS**
- `CLEAN06_SETTLEMENT_PASS`: **PASS**
- `CLEAN06_PAYMENT_IDEMPOTENCY_PASS`: **PASS**
- `CLEAN06_ADJUSTMENT_PASS`: **PASS**
- `CLEAN06_FINANCE_DASHBOARD_PASS`: **PASS**
- `CLEAN06_CONTRACT_REVIEW_PASS`: **PASS**
- `CLEAN06_RBAC_PASS`: **PASS**
- `CLEAN06_UI_API_COVERAGE_PASS`: **PASS**
- `CLEAN06_REGRESSION_PASS`: **PASS**
- `CLEAN06_CORE_PASS`: **PASS**
- `CLEAN06_MAIN_MERGED`: **PENDING_PR_MERGE** (updated upon PR merge)
- `P04_DEP_01_DEFERRED`: **DEFERRED_TO_P04**
