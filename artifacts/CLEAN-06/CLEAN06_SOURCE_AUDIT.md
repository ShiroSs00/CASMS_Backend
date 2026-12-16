# CASMS CLEAN-06 — Source & Data Audit

Audited all financial services, controllers, DTOs, and SQL migrations (`V13`, `V21`, `V30`):
- **`ReportingSettlementService.java`:**
  - Found & fixed `C06-F01`/`C06-F03`: `toEndInstant(LocalDate)` omitted `.plusDays(1)` (exclusive same-day empty range bug) and `normalizeDateBasis` echoed arbitrary strings while SQL hardcoded `c.departure_at`.
  - Found & fixed `C06-F02`: `financeDashboard` computed `verifiedReceipts = totalRoomRev + totalPkgGross` instead of reading `casms_core.verified_bank_transaction`, and queried nonexistent enum literals `'OVERPAYMENT'`/`'LATE_PAYMENT'` instead of V13 canonical `'OVERPAID'`/`'LATE_AFTER_EXPIRY'`.
  - Found & fixed `C06-F04`/`C06-F05`: `generateCruiseSettlements` did not validate all 4 mandatory cost types or open cruise payment reconciliations; `finalizeSettlement` did not re-evaluate readiness.
  - Found & fixed `C06-F06`/`C06-F07`: `recordSettlementPayment` only checked `settlement_id` for `clientPaymentId` replay (missing `amountVnd`, `paymentDate`, `evidenceRef` payload check) and allowed future dates; `addSettlementAdjustment` permitted mutations on `FINALIZED` settlements.
  - Found & fixed `C06-F08`/`C06-F09`/`C06-F10`: `supplierFinancialStatement` mixed period dashboard metrics with all-time settlements; `supplierPayables` lacked filters and hid negative discrepancies via `Math.max(0, ...)`.
  - Found & fixed `C06-F11`: `submitActualCost` did not reject `DRAFT` cruises or concurrent overwrites on `SUBMITTED` without `revision`; added `GET /api/internal/finance/costs` queue and `GET /api/cruises/{cruiseId}/costs/{costId}/history`.
- **`V31__clean06_finance_settlement_guards.sql`:** Froze `adjustment_amount_vnd` & `approved_amount_vnd` on `FINALIZED`/`PAID` settlements, added `BEFORE INSERT` payment bounds trigger on `supplier_settlement_payment`, froze `VERIFIED` `cruise_cost` rows, and added append-only trigger on `cruise_cost_history`.
