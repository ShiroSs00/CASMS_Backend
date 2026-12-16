# CLEAN-06 — Actual Cost Submission, Verification & Audit Contract

## 1. Supported Cost Categories
All 4 mandatory cruise cost types required before settlement readiness passes:
1. `FUEL`
2. `PORT_FEE`
3. `INSURANCE`
4. `OTHER_OPERATIONAL`

## 2. Lifecycle & State Transitions
- `SUBMITTED` -> `VERIFIED` (`POST /api/cruises/{cruiseId}/costs/{costId}/verify`)
- `SUBMITTED` -> `RETURNED` (`POST /api/cruises/{cruiseId}/costs/{costId}/return`, requires `note`)
- `RETURNED` -> `SUBMITTED` (resubmission by `SHIP_MANAGER` / `OPERATIONS_MANAGER`)
- `VERIFIED` is **terminal** (immutable in both service layer and V31 SQL trigger `guard_cruise_cost_verification`).

## 3. Hardened Invariants (C06-F11 & V31)
1. **Cruise Status Guard**: Actual costs may ONLY be submitted when `cruise.status IN ('IN_PROGRESS', 'COMPLETED')`. Submitting on `DRAFT`, `PENDING_APPROVAL`, `APPROVED`, or `CANCELLED` returns **HTTP `409 CONFLICT`**.
2. **Optimistic Concurrency on Resubmit**: Overwriting an existing `SUBMITTED` cost requires matching `revision` (stale or missing revision -> **HTTP `409 CONFLICT`**).
3. **Maker != Checker**: The actor calling `verify` or `return` MUST NOT be the same `accountId` as `submitted_by_account_id` (**HTTP `409 CONFLICT`**).
4. **Immutable Verified Record (SQL V31)**: `guard_cruise_cost_verification()` rejects any direct SQL `UPDATE` to `actual_amount_vnd`, `evidence_ref`, `submitted_by_account_id`, or `verification_status` once `OLD.verification_status = 'VERIFIED'`.
5. **Append-Only Audit Trail (SQL V31)**: `cruise_cost_history_immutable` trigger blocks any `UPDATE` or `DELETE` on `casms_core.cruise_cost_history`.

## 4. Finance Cost Inspection APIs (Added in CLEAN-06)
- `GET /api/internal/finance/costs` — cross-cruise cost verification queue with filters (`cruiseId`, `verificationStatus`, `costType`, `from`, `to`).
- `GET /api/cruises/{cruiseId}/costs/{costId}/history` — full append-only audit trail (`SUBMITTED`, `VERIFIED`, `RETURNED` events with actor, timestamp, amount, evidence, and note).
- RBAC: `FINANCE_OFFICER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER`, `ADMIN` (strictly scoped; `SUPPLIER` / `PASSENGER` -> `403`).
