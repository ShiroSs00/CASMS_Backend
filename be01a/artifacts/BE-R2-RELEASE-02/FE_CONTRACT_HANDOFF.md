# Frontend Contract Handoff (`BE-R2-RELEASE-02`, Verified Against `main` `65bb09ac`)

- **Backend Merged Revision:** `65bb09acee5ffa10c28796613a71eb6c0a2f04b8` (`BE_R2_MAIN_GO = PASS`, CI `51161938261`).
- **Online Status:** `BE_ONLINE_GO = PENDING` (live `https://fcraft.io.vn/api` still runs pre-P02/V44/R2 `40889090...`; do NOT point FE to R2-only endpoints until `BE_ONLINE_GO = PASS`).

## Confirmed Contracts (Zero Code Drift)
1. **IAM-R01 (`PUT /api/admin/users/{id}/role`):**
   - Exact HTTP method: **`PUT`** (`RbacAdminApi` `@PutMapping`), NOT `PATCH`.
   - Rejects changing `PASSENGER` -> any other role and internal/partner -> `PASSENGER` with HTTP `409 Conflict` (`PASSENGER_ROLE_IMMUTABLE`).
2. **Paginated Internal Cruise Summary (`GET /api/cruises/summary`):**
   - Response: `{ items: CruiseSummaryItem[], total, page, size }`.
   - `q` (<=100 chars): Vietnamese accent-insensitive (`NFC`, `Đ`/`đ`, `%`/`_` escaped) across `code`, `title`, and `ship.name`.
   - `saleState` (response field & optional query filter): Canonical internal enum `NOT_YET_OPEN | OPEN | SUSPENDED | CLOSED` (matches `CruiseDetail.saleState`; do NOT pass public-only `SOLD_OUT` -> `400`).
   - `status`, `shipId`, `departureFrom`/`departureTo` (inclusive ICT `Asia/Ho_Chi_Minh` dates), `sort` (`DEPARTURE_DESC` | `DEPARTURE_ASC` | `ACTIONABLE`), `page` (>=0), `size` (1..100).
   - Authorized roles: `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER` (`PASSENGER`, `SUPPLIER`, `ADMIN` -> `403`).
   - **Legacy Clean Core Compatibility:** `GET /api/cruises` (`List<CruiseDetail>`) remains 100% intact for existing clients.
3. **Supplier Analytics (`GET /api/supplier/me/analytics`, `GET /api/internal/suppliers/{id}/dashboard`):**
   - `activeMenus` counts only `status = 'ACTIVE'` menus whose `[effective_from, effective_to]` includes today (ICT).
4. **Search (`BE-S01`):**
   - Vietnamese accent-insensitive + `code`/`name` on `/api/ships`, `/api/supplier/me/offerings`, `/api/supplier/me/products`, `/api/suppliers/{id}/offerings`, `/api/suppliers/{id}/products`, `/api/suppliers`, `/api/ports`.
   - `/api/ports/{id}/destinations` remains `name`-only (P02 T10) with accent folding.
5. **Menus & Kind Gating (`BE-S02` / `BE-S03`):**
   - `ACTIVE`/`RETIRED` menus cannot be edited directly (`409`); use `POST /api/supplier/me/menus/{id}/versions` to create a new editable `DRAFT`.
   - Hide crew-team creation CTAs when `supplier.kind !== 'CREW'` (BE blocks cross-kind writes with `409`).
