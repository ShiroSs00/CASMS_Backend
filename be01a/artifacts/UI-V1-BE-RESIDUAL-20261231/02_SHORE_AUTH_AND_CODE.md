# 02 — Shore Per-Row Revoke, Auth Metadata & 4-Group Auto-Code (R2, R3, R6)

## 1. R2 — Per-Confirmation Shore Revoke (`ItineraryDtos.java` + `ItineraryService.java`)
- **DTO Extension (Additive camelCase on `ShoreTripConfirmationView`):**
  - `canRevoke` (`boolean`)
  - `revokeBlocker` (`String`, nullable)
- **Surfaces Covered:** `GET /api/supplier/me/shore-confirmation-cruises` (`existingConfirmations[]`), `GET /api/cruises/{cruiseId}/shore-confirmations`, `POST /api/cruises/{cruiseId}/shore-confirmations`, and `POST /api/cruises/{cruiseId}/shore-confirmations/{confirmationId}/revoke`.
- **Shared Decision Helper (`evaluateShoreConfirmationRevoke`):**
  1. Actor authorization (`SUPPLIER` owning `supplierId` OR assigned active `ACTIVITY_SERVICE_MANAGER`; read-only roles like `OPERATIONS_MANAGER` receive `canRevoke=false, revokeBlocker="NOT_AUTHORIZED"`).
  2. Cruise status `DRAFT` (`CRUISE_NOT_DRAFT`).
  3. Confirmation status `CONFIRMED` (`CONFIRMATION_NOT_CONFIRMED`).
  4. Shared `isShoreConfirmationRevocable()` → `validateOfferingWindowRules(..., excludeConfirmationId)` (`REVOKE_BLOCKED_BY_OFFERING_WINDOW`), accounting for general availability, alternative confirmations, and capacity.
- **Aggregate Alignment:** Cruise-level `allowedActions` includes `CAN_REVOKE` iff `existingConfirmations.stream().anyMatch(ShoreTripConfirmationView::canRevoke)`. Empty `ownOfferings` on `DRAFT` emits explicit `NO_ELIGIBLE_SHORE_OFFERING` blocker.
- **Verified:** Two `CONFIRMED` rows on the same cruise (one blocked by dependent `offering_window`, one free) accurately report `canRevoke=false/REVOKE_BLOCKED_BY_OFFERING_WINDOW` vs `canRevoke=true/null`, matching `POST .../revoke` (`409` vs `200`).

## 2. R3 — Server-Derived Supplier Metadata on `GET /api/auth/me` (`CoreApi.java` + `SupplierCatalog.java`)
- **Shared Helper:** `SupplierCatalog.computeAllowedTeamTypes(status, kind, caps)` + `authMetadataForSupplier(supplierId)` (same source of truth as `GET /api/suppliers/{id}` and team mutation checks).
- **Additive camelCase Fields on `CoreApi.Identity`:**
  - `supplierKind` (`String`, nullable)
  - `supplierStatus` (`String`, nullable)
  - `supplierCapabilities` (`List<String>`)
  - `allowedTeamTypes` (`List<String>`)
  - `canCreateTeam` (`boolean`)
- **Live DB Refresh:** Read from PostgreSQL on every `GET /api/auth/me` call (not JWT claims), so capability/status changes reflect immediately without re-login.
- **Non-`SUPPLIER` Roles:** Preserve exact existing fields (`id`, `username`, `role`, `supplierId`, `fleetCapabilities`) with `supplierKind=null`, `supplierStatus=null`, `supplierCapabilities=[]`, `allowedTeamTypes=[]`, `canCreateTeam=false`.
- **Canonical Routes Confirmed:** `GET /api/suppliers/{id}` (own `SUPPLIER` or scoped internal); no redundant `/api/supplier/me` alias added.

## 3. R6 — Exact 4 V50 Auto-Code Groups Verified (PO Approved — No Expansion)
| # | Endpoint | Prefix | Scope & Verified Invariants |
|---|---|---|---|
| 1 | `POST /api/supplier/me/products` | `PRD-XXXXXXXXXX` | Omitted/null/blank auto-generates; explicit valid accepted; duplicate -> `409`; concurrent same-name creates unique; `PATCH` keeps `code` immutable |
| 2 | `POST /api/supplier/me/offerings` | `OFF-XXXXXXXXXX` | Omitted/null/blank auto-generates; `PATCH` keeps `code` immutable |
| 3 | `POST /api/internal/ship-activities` | `ACT-XXXXXXXXXX` | `ACTIVITY_SERVICE_MANAGER` allowed; `SUPPLIER` rejected (`403`) |
| 4 | `POST /api/supplier/me/teams` & `POST /api/suppliers/{id}/teams` | `TEAM-XXXXXXXXXX` | New team (`previousTeamId == null`) auto-generates; successor (`previousTeamId != null`) reuses predecessor code |
- **No Expansion Confirmed:** Suppliers, contracts, menus, ports, ships, cabin types, cruise templates, and cruises remain untouched.
