# 05 — BE → FE Handoff API Contract (`UI-V1-BE-RESIDUAL-20261231`)

**Target Schema:** Flyway `V52` (`V51` CRC32 `-266935726`, `V52` CRC32 `501282928`), `107` tables, `198` ACL objects, `324` HTTP operations.
**Canonical Route Correction:** Use `GET /api/suppliers/{id}` (own `SUPPLIER` or scoped internal) and `GET /api/auth/me` (auth metadata). There is **no** `/api/supplier/me` profile alias.

---

## 1. Commercial Rate Atomic Supersession & Metadata (R1 / V51 — `snake_case`)
- **Routes:**
  - `GET /api/supplier/me/contracts/{contractId}/rates` (`SUPPLIER`)
  - `GET /api/suppliers/{id}/contracts/{contractId}/rates` (`ACTIVITY_SERVICE_MANAGER`, `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `FINANCE_OFFICER`)
  - `POST /api/supplier/me/contracts/{contractId}/rates` (`SUPPLIER`, `201 Created`)
  - `PATCH /api/supplier/me/contracts/{contractId}/rates/{rateId}` (`SUPPLIER`, `200 OK`)
- **Additive Read/Mutation Fields (`snake_case`):**
  - `is_referenced` (`boolean`)
  - `can_edit_in_place` (`boolean` — `true` only for `SUPPLIER` on unreferenced unexpired `DIRECT` `APPROVED` rate; `false` for internal read-only roles)
  - `can_supersede` (`boolean` — `true` only for `SUPPLIER` on non-superseded unexpired `APPROVED` rate; `false` for internal read-only roles)
  - `original_effective_to` (`YYYY-MM-DD | null`), `superseded_at` (`ISO-8601 | null`), `superseded_by` (`UUID | null`)
  - On atomic tail supersession response: `edit_mode = "SUCCESSOR_CREATED"`, `predecessor_rate_id`, `previous_effective_to`, `predecessor_cutoff_to`.
- **Error Codes:** `409 RATE_EDIT_CONFLICT` (with `blockers[]` and earliest safe `effectiveFrom` in `message`), `409 RATE_DATE_OVERLAP` (overlap with another active rate), `409 REVISION_CONFLICT`.

---

## 2. Shore Confirmation Per-Row Revoke Permission (R2 — `camelCase`)
- **Routes:**
  - `GET /api/supplier/me/shore-confirmation-cruises` (`existingConfirmations[]` — NOT `confirmations[]`)
  - `GET /api/cruises/{cruiseId}/shore-confirmations`
  - `POST /api/cruises/{cruiseId}/shore-confirmations`
  - `POST /api/cruises/{cruiseId}/shore-confirmations/{confirmationId}/revoke`
- **Additive Fields on each `ShoreTripConfirmationView`:**
  - `canRevoke` (`boolean`)
  - `revokeBlocker` (`String | null`: `"NOT_AUTHORIZED"`, `"CRUISE_NOT_DRAFT"`, `"CONFIRMATION_NOT_CONFIRMED"`, `"REVOKE_BLOCKED_BY_OFFERING_WINDOW"`, or `null`)
- **Discovery `actionBlockers[]`:** now also emits `"NO_ELIGIBLE_SHORE_OFFERING"` when `ownOfferings` is empty on a `DRAFT` cruise.

---

## 3. Server-Derived Supplier Metadata on `GET /api/auth/me` (R3 — `camelCase`)
- **Additive Fields on `Identity`:**
  - `supplierKind` (`"CREW" | "SERVICE_ACTIVITY" | null`)
  - `supplierStatus` (`"ACTIVE" | "DRAFT" | "INACTIVE" | null`)
  - `supplierCapabilities` (`List<String>`)
  - `allowedTeamTypes` (`List<String>`, e.g. `["SHIP_CREW"]`, `["HOUSEKEEPING_CREW"]`, or `[]`)
  - `canCreateTeam` (`boolean`)
- **Non-`SUPPLIER` roles:** `supplierKind = null`, `supplierStatus = null`, `supplierCapabilities = []`, `allowedTeamTypes = []`, `canCreateTeam = false`. Always reflects live DB state without JWT reissue.

---

## 4. Finance-Selected Settlement Due Date & Overdue Metadata (R5 / V52 — `camelCase`)
- **Write Contract (`POST /api/internal/finance/settlements/{id}/finalize`, `FINANCE_OFFICER`):**
  - Request: `{ "revision": 2, "dueDate": "2027-01-15" }` (`dueDate` **required** when `approvedAmountVnd > 0`, must be `>= today` in `Asia/Ho_Chi_Minh`; **must be omitted/null** when `approvedAmountVnd == 0`).
  - Errors: `400 SETTLEMENT_DUE_DATE_REQUIRED` (`field: "dueDate"`), `400 SETTLEMENT_DUE_DATE_INVALID` (`field: "dueDate"`).
- **Additive Read Fields on `SupplierSettlementView` and `SupplierObligationGrain`:**
  - `dueDate` (`YYYY-MM-DD | null`)
  - `dueDateStatus`: `"UNKNOWN"` | `"NOT_APPLICABLE"` | `"NOT_DUE"` | `"DUE_TODAY"` | `"OVERDUE"`
  - `isOverdue` (`Boolean | null` — `null` when `UNKNOWN`, `true` when `OVERDUE`, `false` otherwise)
  - `overdueDays` (`Integer | null` — `null` when `UNKNOWN`, `> 0` when `OVERDUE`, `0` otherwise)
- **Additive Aggregate Fields:**
  - On `SupplierObligationGrain`, `SupplierDetailedDashboard`, `SupplierFinancialStatement`, `SupplierPayableSummaryRow`: `overdueFinalizedVnd`, `unknownDueDateOutstandingVnd`.
  - On `SupplierPayablesPage`: `totalOverdueFinalizedVnd`, `totalUnknownDueDateOutstandingVnd`.
- **Suggested Vietnamese UI Labels:**
  - `UNKNOWN` → *"Chưa có hạn thanh toán"* (KHÔNG hiển thị "Đúng hạn")
  - `NOT_DUE` → *"Chưa đến hạn"*
  - `DUE_TODAY` → *"Đến hạn hôm nay"*
  - `OVERDUE` → *"Quá hạn {overdueDays} ngày"*
  - `NOT_APPLICABLE` → *"—"*

---

## 5. Four Server Auto-Code Endpoints (R6 — Unchanged from V50)
- `POST /api/supplier/me/products` → `PRD-XXXXXXXXXX`
- `POST /api/supplier/me/offerings` → `OFF-XXXXXXXXXX`
- `POST /api/internal/ship-activities` → `ACT-XXXXXXXXXX` (`ACTIVITY_SERVICE_MANAGER` only)
- `POST /api/supplier/me/teams` & `POST /api/suppliers/{id}/teams` → `TEAM-XXXXXXXXXX` (new team only, `previousTeamId == null`)
