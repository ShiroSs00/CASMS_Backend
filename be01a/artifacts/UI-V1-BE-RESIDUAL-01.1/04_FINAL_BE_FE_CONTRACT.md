# 04 — Final BE-to-FE API Contract & Deployment Sequencing (F04 + F05)

## 1. Canonical OpenAPI Specification
- Updated tracked spec: `be01a/docs/BE03_OPENAPI.json`
- Route count: **326 operations before / 326 operations after** (zero endpoints added or removed; verified by `PostgresFleetTest.be03RecordsCoreRuntimeContractAndRetainsKnownRoutes`).

## 2. Exact Wire Contracts

### A. Settlement Finalization (`POST /api/internal/finance/settlements/{id}/finalize`, `FINANCE_OFFICER`)
- **Request:**
  ```json
  { "revision": 0, "dueDate": "2027-01-15" }
  ```
  - `dueDate` (`String`, strict `YYYY-MM-DD`): **required** (`>= finalized_at` VN date) when `approvedAmountVnd > 0`; must be `null` or omitted when `approvedAmountVnd == 0`.
  - **Breaking-change note for old FE clients:** Positive finalization without `dueDate` now returns `400 SETTLEMENT_DUE_DATE_REQUIRED` (`field: "dueDate"`). Malformed/datetime/past `dueDate` or `dueDate` on zero-obligation returns `400 SETTLEMENT_DUE_DATE_INVALID` (`field: "dueDate"`).
- **Response additive fields (Settlement, Grain, Dashboard, Statement, Payables):**
  - `dueDate`: `"YYYY-MM-DD"` or `null`
  - `dueDateStatus`: `"UNKNOWN"` | `"NOT_APPLICABLE"` | `"NOT_DUE"` | `"DUE_TODAY"` | `"OVERDUE"`
  - `isOverdue`: `true` | `false` | `null` (`null` ONLY when `dueDateStatus == "UNKNOWN"`; FE must NEVER render `UNKNOWN` as on-time)
  - `overdueDays`: `integer >= 0` | `null` (`null` ONLY when `dueDateStatus == "UNKNOWN"`)
  - Aggregates: `overdueFinalizedVnd` (sum of remaining `outstandingAmountVnd` of known-overdue finalized settlements), `unknownDueDateOutstandingVnd` (sum of remaining `outstandingAmountVnd` of legacy `due_date IS NULL` finalized settlements).

### B. Commercial Rate Supersession (`PATCH /api/supplier/me/contracts/{contractId}/rates/{rateId}`, `SUPPLIER`)
- **Wire snake_case metadata keys** (list own/internal/planning & mutation responses):
  - `is_referenced` (`boolean`), `can_edit_in_place` (`boolean`), `can_supersede` (`boolean`), `edit_mode` (`"DIRECT_CREATED"` | `"IN_PLACE"` | `"SUCCESSOR_CREATED"`), `original_effective_to` (`"YYYY-MM-DD"` | `null`), `superseded_at` (ISO-8601 | `null`), `superseded_by` (UUID | `null`).
- **Errors:** `409 RATE_EDIT_CONFLICT` (superseded predecessor, gap-creating successor edit/retire, retroactive/same-day, reference overlap), `409 RATE_DATE_OVERLAP`, `409 REVISION_CONFLICT`.

### C. Shore Confirmation Row Permissions (`GET/POST /api/cruises/{id}/shore-confirmations`)
- Per-row `ShoreTripConfirmationView`: `canRevoke` (`boolean`) and `revokeBlocker` (`string | null`, e.g. `"NO_ELIGIBLE_SHORE_OFFERING"`).

### D. Live Supplier Auth Metadata (`GET /api/auth/me`)
- Additive fields (live DB read, no JWT reissue, backward-compatible for 8 non-SUPPLIER roles):
  - `supplierKind` (`"SERVICE_ACTIVITY"` | `"CREW"` | `"COMBINED"` | `null`)
  - `supplierStatus` (`string | null`)
  - `supplierCapabilities` (`string[]`)
  - `allowedTeamTypes` (`("SHIP_CREW" | "HOUSEKEEPING")[]`)
  - `canCreateTeam` (`boolean`)

### E. Auto-Code Scope (PO Approved — Exactly 4 Groups)
- `PRD-` (`POST /api/supplier/me/products`)
- `OFF-` (`POST /api/supplier/me/offerings`)
- `ACT-` (`POST /api/internal/ship-activities`, `ASM` only; `SUPPLIER` → `403`)
- `TEAM-` (`POST /api/supplier/me/teams` and `POST /api/suppliers/{id}/teams`; when `previousTeamId != null` and `code` is omitted/blank, automatically reuses `predecessor.code` and increments `version`).
- Zero expansion to supplier/contract/menu/port/ship/cabin/cruise.

## 3. Online Deployment Sequencing & Hardcoded Version Inventory
- `scripts/verify-clean-core-db.sh`: supports `--require-version=43..52`, checks exact Flyway checksums (`V50=477277486`, `V51=689198119`, `V52=739898129`) and 198 ACL objects (`CLEAN_CORE_V52_ACL_BASELINE.tsv`).
- `scripts/deploy.sh` & `scripts/reset-demo-data.sh`: use dynamic `TARGET_FLYWAY_VERSION` / `POST_BOOT_FLYWAY_VERSION` (no hardcoded V48/V50 block).
- **Coordinated Release Prerequisite:** Online DB version must be confirmed via read-only preflight + backup/restore proof before additive Flyway upgrade (`current -> V52`, zero DB reset). Coordinate FE deployment with mandatory Finance `dueDate` date picker to prevent BE/FE version skew on positive finalization.
