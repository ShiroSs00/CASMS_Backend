# CASMS — UI V1 BE Hardening Follow-Up (UI-V1-BE-FIX-01.1)

## 1. Executive Summary
- **PR:** `ShiroSs00/CASMS_Backend#160` (`fix/ui-v1-be-business-hardening`)
- **Previous HEAD:** `9a14f9690b8a73b2e5d196d518de08f443eb13cc`
- **Scope:** Remediate all 5 review findings (**R01–R05**) before merge/FE handoff. No merge, no AWS deploy, no FE/Mobile/APK/online DB/SePay changes.
- **Result:** All 5 items (**R01–R05**) implemented and verified on real PostgreSQL 17 (fresh B40..V50 + real restored `CASMS_DATA03_V47_HF03_FINAL.dump` upgraded V47 → V50).

---

## 2. R01 — Canonical Grain Enum Fix (P0 Double-Counting)
- **Root Cause:** `ReportingSettlementService.computeCanonicalObligationGrains()` emitted `'COMMERCIAL_OFFERING'::text AS settlement_type` in CTE `comm_base`, whereas `casms_core.supplier_settlement.settlement_type` uses `'COMMERCIAL'`. As a result, `FULL OUTER JOIN` failed to match `COMMERCIAL` settlements against `comm_base` snapshots, double-counting **547 commercial grains** worth **4,399,304,500 VND** (`41 FINALIZED = 325,583,500` + `506 PAID = 4,073,721,000`) on HF03.
- **Fix:** Unified CTE `comm_base` in `ReportingSettlementService.java` to `'COMMERCIAL'::text AS settlement_type` (verified zero remaining occurrences of `COMMERCIAL_OFFERING` across `be01a/`).

## 3. R02 — Single Canonical Settlement Readiness Source of Truth
- **Root Cause:** `computeCanonicalObligationGrains()` previously maintained duplicated SQL CTEs (`sync_block`, `review_block`, `recon_block`, `cost_block`) that omitted `cruise_sync_source` (expected offline sources), `ZERO_SOURCES_NOT_CONFIRMED`, and `MANDATORY_COST_TYPES`.
- **Fix:** Removed duplicated readiness CTEs from `computeCanonicalObligationGrains()` and reused `evaluateSettlementReadinessInternal(UUID cruiseId)` with per-cruise memoization (`Map<UUID, SettlementReadinessView> readinessCache`) for unsettled `COMPLETED` grains. Sync blockers (`MISSING_EXPECTED_OFFLINE_SOURCES`, `MISSING_SYNC_STATE`, `ZERO_SOURCES_NOT_CONFIRMED`, `VOYAGE_SYNC_NOT_CLOSED`) map to `AWAITING_SYNC`; review/reconciliation/cost blockers (`OPEN_OFFLINE_REVIEWS`, `OPEN_PAYMENT_RECONCILIATIONS`, `UNVERIFIED_COSTS`, `MISSING_MANDATORY_COST`) map to `REVIEW_BLOCKED`; zero blockers map to `ELIGIBLE_UNSETTLED`.

## 4. R03 — Real HF03 PostgreSQL 17 → V50 Parity Verification
- **Dump:** `CASMS_DATA03_V47_HF03_FINAL.dump` (`SHA-256: b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`)
- **Procedure:** Restored pristine dump (`pg_restore` rc=0) into disposable PG17 database `casms_be01a_hf03`, booted compiled `casms-be01a-0.0.1-SNAPSHOT.jar` with `--spring.jpa.hibernate.ddl-auto=validate`, executed real Flyway upgrade `V47 → V48 → V49 → V50` (`V50` checksum `477277486`, `success=t`, `107` base tables), and verified live HTTP APIs (`/api/internal/finance/supplier-payables`, `/api/internal/finance/suppliers/{id}/statement`, `/api/internal/finance/settlements`).

### Baseline Target Parity (Zero-Dong Delta)
| Metric | HF03 Target (VND) | Live API Actual (VND) | Delta | Status |
|---|---:|---:|---:|---|
| Settlements Total | 913 (844 PAID / 69 FINALIZED) | 913 (844 PAID / 69 FINALIZED) | 0 | **EXACT_MATCH** |
| Paid (`totalPaidVnd`) | 9,047,621,000 | 9,047,621,000 | 0 | **EXACT_MATCH** |
| Finalized Outstanding (`totalFinalizedOutstandingVnd`) | 725,283,500 | 725,283,500 | 0 | **EXACT_MATCH** |
| Unsettled + Committed (`planned + inProgress + pending`) | 1,834,312,000 | 1,834,312,000 | 0 | **EXACT_MATCH** |
| Total Open Obligation (`totalOpenObligationVnd`) | 2,559,595,500 | 2,559,595,500 | 0 | **EXACT_MATCH** |
| Cross-Supplier Statement Parity | 26 suppliers, 0 mismatches | 26/26 suppliers, 1,083 grains, 0 mismatches | 0 | **EXACT_MATCH** |

### Grain Breakdown on HF03 @ V50
| `settlement_type` | `cruise_status` | `stl_status` | Grains | Base (VND) | Approved (VND) | Paid (VND) |
|---|---|---|---:|---:|---:|---:|
| `COMMERCIAL` | `APPROVED` | `NO_SETTLEMENT` | 23 | 98,649,000 | 0 | 0 |
| `COMMERCIAL` | `IN_PROGRESS` | `NO_SETTLEMENT` | 6 | 65,180,500 | 0 | 0 |
| `COMMERCIAL` | `COMPLETED` | `NO_SETTLEMENT` | 63 | 526,682,500 | 0 | 0 |
| `COMMERCIAL` | `COMPLETED` | `FINALIZED` | 41 | 325,583,500 | 325,583,500 | 0 |
| `COMMERCIAL` | `COMPLETED` | `PAID` | 506 | 4,073,721,000 | 4,073,721,000 | 4,073,721,000 |
| `CREW_RENTAL` | `APPROVED` | `NO_SETTLEMENT` | 32 | 469,900,000 | 0 | 0 |
| `CREW_RENTAL` | `IN_PROGRESS` | `NO_SETTLEMENT` | 4 | 67,500,000 | 0 | 0 |
| `CREW_RENTAL` | `COMPLETED` | `NO_SETTLEMENT` | 42 | 606,400,000 | 0 | 0 |
| `CREW_RENTAL` | `COMPLETED` | `FINALIZED` | 28 | 399,700,000 | 399,700,000 | 0 |
| `CREW_RENTAL` | `COMPLETED` | `PAID` | 338 | 4,973,900,000 | 4,973,900,000 | 4,973,900,000 |
| **TOTAL** | | | **1,083** | **11,607,216,500** | **9,772,904,500** | **9,047,621,000** |

## 5. R04 — Shore Confirmation Discovery Alignment & Real Integration Test
- Extracted shared helper `isShoreConfirmationRevocable(cruiseId, confirmationId, stopId, offeringId)` and overloaded `validateOfferingWindowRules(..., UUID excludeConfirmationId)` in `ItineraryService.java`.
- Both `GET /api/supplier/me/shore-confirmation-cruises` (`CAN_REVOKE`) and `POST /api/cruises/{cruiseId}/shore-confirmations/{id}/revoke` now execute the exact same rule engine (checking `shore_offering_terms` general availability + `confirmed_capacity`, alternative `CONFIRMED` confirmations with `id <> confirmationId` + interval + `confirmed_capacity >= window.capacity`, and duration/buffer rules).
- Aligned `CAN_CONFIRM` date-window calculation with `createShoreConfirmation()` (`allAboardDeadlineAt.minusNanos(1000)`, non-empty interval, positive offering capacity, covering active contract + approved rate).
- Added end-to-end integration test `be04_shoreConfirmationDiscoveryAlignedWithCreateAndRevoke` covering all 7 transitions.

## 6. R05 — Commercial Rate Successor & Historical Immutability Tests
- Expanded `be02_directRateCreateEditSuccessorAndSqlGuards` to verify:
  - Referenced rate (used by `APPROVED` cruise `cruise_offering`, `CONFIRMED` `booking_offering_snapshot`, and `FINALIZED` `supplier_settlement`) and `LEGACY_APPROVAL` rate both preserve historical rows immutable and create bounded future `DIRECT` `APPROVED` successors (`edit_mode="SUCCESSOR_CREATED"`, `predecessor_rate_id=oldRateId`).
  - Overlapping future range rejected with `409 RATE_EDIT_CONFLICT` + `blockers`; stale revision rejected with `409`.
  - Original rate `price_vnd`, booking snapshot `supplier_payable_total_vnd`, and settlement `approved_amount_vnd` verified unchanged.
- Preserved BE-03 auto-code generation and crew team capability limits unchanged (`be03_teamCapabilityPrechecksAndAutoCodeGeneration` PASS).

## 7. Regression & CI
- Local PG17 `PostgresUiV1BeBusinessHardeningTest`: **4/4 PASS** (`be01`, `be02`, `be03`, `be04`).
- Full GitHub Actions `BE01A Clean Core CI` (196 tests, fresh B40..V50, `verify-clean-core-db.sh --require-version=50`, upgrade lineages `V34..V46 -> V50`, JAR & deployment scripts): pending push of this commit (verified before final verdict).
