# BE → FE Handoff API Contract (UI V1)

**API Ready for FE:** `YES` (`BE_READY_FOR_FE`, PR #160 CI GREEN, pending merge)

---

## 1. Canonical Supplier Payables & Obligations (BE-01 / UI-06)

### Endpoints Updated (100% Backward-Compatible Additive Fields)
- `GET /api/supplier/me/analytics` (`SUPPLIER`)
- `GET /api/internal/suppliers/{supplierId}/dashboard` (`ACTIVITY_SERVICE_MANAGER`)
- `GET /api/internal/finance/suppliers/{supplierId}/statement` (`FINANCE_OFFICER`, own `SUPPLIER`)
- `GET /api/internal/finance/supplier-payables` (`FINANCE_OFFICER`)
- `GET /api/internal/finance/settlements` & `GET /api/internal/finance/settlements/{id}` (`FINANCE_OFFICER`, `OPERATIONS_MANAGER`, own `SUPPLIER`)

### Additive & Canonical Fields
- On `SupplierDetailedDashboard` (`GET /api/supplier/me/analytics`, `GET /api/internal/suppliers/{supplierId}/dashboard`):
  - `plannedCommittedVnd` (`long`): Cam kết chuyến `APPROVED` (chưa khởi hành, chưa phải nợ thanh toán)
  - `inProgressVnd` (`long`): Đang thực hiện chuyến `IN_PROGRESS` (chưa chốt phiếu)
  - `pendingSettlementVnd` (`long`): Chuyến `COMPLETED` chưa chốt phiếu + phiếu `DRAFT`/`READY_FOR_REVIEW`
  - `finalizedApprovedVnd` (`long`): Tổng giá trị phiếu đã chốt (`FINALIZED`/`PAID`, đã tính điều chỉnh)
  - `settledPaidVnd` (`long`): Đã thanh toán
  - `outstandingFinalizedVnd` (`long`): **Công nợ đã chốt chờ thanh toán** (chỉ số dư này được phép ghi nhận thanh toán)
  - `totalOpenObligationVnd` (`long`): `plannedCommittedVnd + inProgressVnd + pendingSettlementVnd + outstandingFinalizedVnd`
  - `adjustmentVnd` (`long`), `discrepancyVnd` (`long`)
  - `obligationBreakdown` (`List<SupplierObligationGrain>`): chi tiết theo từng grain `(supplierId, cruiseId, settlementType)` (`settlementType` = `"COMMERCIAL"` hoặc `"CREW_RENTAL"`) gồm `obligationStatus`, `paymentProgressStatus`, `canRecordPayment`, `readinessBlocker` (dùng chung trực tiếp `evaluateSettlementReadinessInternal`).
- On `SupplierFinancialStatement` (`GET /api/internal/finance/suppliers/{supplierId}/statement`) & `SupplierPayableSummaryRow` (item của `GET /api/internal/finance/supplier-payables`):
  - `approvedSettlementVnd` (`long`): Tổng giá trị phiếu đã chốt (`FINALIZED`/`PAID`, đã tính điều chỉnh)
  - `paidVnd` (`long`): Đã thanh toán
  - `plannedCommittedVnd`, `inProgressVnd`, `pendingSettlementVnd`, `outstandingFinalizedVnd`, `totalOpenObligationVnd`, `adjustmentVnd`, `discrepancyVnd` (cùng ngữ nghĩa 100% với `SupplierDetailedDashboard`, đối chiếu khớp tuyệt đối 0 đồng trên 26/26 NCC HF03).
  - `SupplierFinancialStatement` có thêm `obligationBreakdown` (`List<SupplierObligationGrain>`).
- On `SupplierPayablesPage`: `totalFinalizedApprovedVnd`, `totalFinalizedOutstandingVnd`, `totalPendingSettlementVnd`, `totalPlannedCommittedVnd`, `totalInProgressVnd`, `totalOpenObligationVnd`, `totalDiscrepancyVnd`.
- On `SupplierSettlementView`: `obligationStatus` (`ZERO_OBLIGATION`, `FINALIZED_UNPAID`, `FINALIZED_PARTIALLY_PAID`, `FINALIZED_PAID`, `SETTLEMENT_DRAFT`, `SETTLEMENT_READY_FOR_REVIEW`), `canRecordPayment` (`boolean`). Zero-obligation `PAID` settlement now returns `paymentProgressStatus="PAID"` (never `"UNPAID"`).

### Enum → Vietnamese UI Label Mapping
| `obligationStatus` | Suggested VN Label | `canRecordPayment` |
|---|---|---|
| `PLANNED_COMMITMENT` | Cam kết chuyến sắp chạy | `false` |
| `IN_PROGRESS_COMMITMENT` | Đang thực hiện chuyến | `false` |
| `AWAITING_SYNC` | Chờ đồng bộ kết thúc chuyến | `false` |
| `REVIEW_BLOCKED` | Chờ đối soát / xác minh chi phí | `false` |
| `ELIGIBLE_UNSETTLED` | Đủ điều kiện lập phiếu quyết toán | `false` |
| `SETTLEMENT_DRAFT` | Phiếu nháp (chưa chốt) | `false` |
| `SETTLEMENT_READY_FOR_REVIEW` | Phiếu chờ duyệt chốt | `false` |
| `FINALIZED_UNPAID` | Đã chốt — Chưa thanh toán | `true` |
| `FINALIZED_PARTIALLY_PAID` | Đã chốt — Thanh toán một phần | `true` |
| `FINALIZED_PAID` | Đã thanh toán đủ | `false` |
| `ZERO_OBLIGATION` | Không phát sinh công nợ (0 VND) | `false` |

### Date Semantics (UI-01 / UI-03 / UI-04)
- `from` & `to` (`YYYY-MM-DD`, timezone `Asia/Ho_Chi_Minh`): `from` inclusive (`00:00:00+07:00`), `to` inclusive day implemented as `< (to + 1 day) 00:00:00+07:00`.
- Operations dashboard `windowFrom` / `windowToExclusive`: ISO-8601 UTC instants (`[windowFrom, windowToExclusive)`).

---

## 2. Direct Commercial Rate CREATE & EDIT (BE-02 / UI-07)

### `POST /api/supplier/me/contracts/{contractId}/rates` (`SUPPLIER`, `201 Created`)
- Request (unchanged): `{ "offeringId": "uuid", "priceVnd": 500000, "commissionRate": 0.15, "effectiveFrom": "2026-12-30", "effectiveTo": "2027-01-31" }`
- Behavior: Immediately active (`status="APPROVED"`, `activation_mode="DIRECT"`, `direct_activated_by`, `direct_activated_at`, `approved_by=null`, `eligible=true`, `edit_mode="DIRECT_CREATED"`). **No Finance approval required.**
- Rejects `DRAFT` contract with `409 CONTRACT_NOT_ACTIVE`, overlapping active rate with `409 RATE_DATE_OVERLAP` (+ `blockers`).

### `PATCH /api/supplier/me/contracts/{contractId}/rates/{rateId}` (`SUPPLIER`, `200 OK`)
- Request: `{ "priceVnd": 520000, "commissionRate": 0.18, "effectiveFrom": "2026-12-30", "effectiveTo": "2027-02-15", "revision": 0 }`
- Behavior:
  - Unreferenced `DIRECT` rate -> updated in-place (`edit_mode="IN_PLACE"`, incremented `revision`).
  - Referenced or `LEGACY_APPROVAL` rate -> preserves old rate immutable; creates bounded future `DIRECT` successor (`edit_mode="SUCCESSOR_CREATED"`, `predecessor_rate_id=oldRateId`) if non-overlapping, or returns `409 RATE_EDIT_CONFLICT` with `blockers`.

---

## 3. Crew Team Permissions & Optional Auto-Code (BE-03 / UI-05, UI-08)

- `GET /api/suppliers/{id}` (accessible to internal roles and the authenticated `SUPPLIER` for its own `supplierId`) now includes:
  - `allowed_team_types`: `["SHIP_CREW"]` / `["HOUSEKEEPING_CREW"]` / `[]` (fail-closed unless `ACTIVE` `CREW`)
  - `can_create_team`: `boolean`
- `POST /api/supplier/me/teams` & `POST /api/suppliers/{id}/teams`: returns `409 TEAM_SUPPLIER_INELIGIBLE` or `409 TEAM_CAPABILITY_REQUIRED` (field `teamType`) when ineligible.
- **Optional `code` on Create** (omitted, `null`, or blank -> server generates collision-safe uppercase code, returned in response; explicit valid code still accepted; `PATCH` keeps `code` immutable):
  - `POST /api/supplier/me/products` -> `PRD-XXXXXXXXXX`
  - `POST /api/supplier/me/offerings` -> `OFF-XXXXXXXXXX`
  - `POST /api/internal/ship-activities` -> `ACT-XXXXXXXXXX`
  - `POST /api/supplier/me/teams` & `POST /api/suppliers/{id}/teams` (new team only, `previousTeamId == null`) -> `TEAM-XXXXXXXXXX`

---

## 4. Shore Tour Discovery Actions & Blockers (BE-04 / UI-02)

- `GET /api/supplier/me/shore-confirmation-cruises`: each `SupplierScopedCruiseDiscoveryItem` now includes `actionBlockers` (`List<String>`) alongside `allowedActions` (`CAN_CONFIRM`, `CAN_REVOKE`).
- `CAN_CONFIRM` is only advertised when `DRAFT` + supplier `ACTIVE` + `SHORE_ACTIVITY` capability + eligible shore stop window + covering `APPROVED` rate on `ACTIVE` contract.
- `CAN_REVOKE` is computed via the exact same `validateOfferingWindowRules` helper as `POST .../revoke` — accurately accounting for `shore_offering_terms` general availability (`availability_windows_json` + `confirmed_capacity`), alternative `CONFIRMED` confirmations (`id <> confirmationId` + interval + `confirmed_capacity >= window.capacity`), and duration/buffer rules.
- Possible `actionBlockers`: `SUPPLIER_NOT_ACTIVE`, `SHORE_ACTIVITY_CAPABILITY_REQUIRED`, `NO_ELIGIBLE_SHORE_STOP`, `NO_COVERING_APPROVED_RATE`, `REVOKE_BLOCKED_BY_OFFERING_WINDOW`.
