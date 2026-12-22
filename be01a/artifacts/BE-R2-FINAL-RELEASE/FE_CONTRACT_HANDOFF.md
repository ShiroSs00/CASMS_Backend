# Frontend Contract Handoff (`BE-R2-FINAL-RELEASE`)

- **Backend Target Base URL (after AWS release):** `https://fcraft.io.vn/api` (currently still running pre-P02/V44/R2 `source_digest=40889090...`; wait for `BE_ONLINE_GO = PASS` before switching FE).
- **Zero FE Edits Made in This Release.** No duplicate P02/P02-C01 endpoints or fields introduced.

## 1. `GET /api/cruises/summary` (Ready for `CruisesListPage.tsx`)
- **Authorized Roles:** `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER` (`PASSENGER`, `SUPPLIER`, `ADMIN` -> `403`).
- **Query Params:**
  - `q` (optional, max 100 chars): Vietnamese accent-insensitive (`NFC`, `Đ`/`đ`, `%`/`_` escaped) match across `cruise.code`, `cruise.title`, AND `ship.name`.
  - `status` (optional): `DRAFT | PENDING_APPROVAL | APPROVED | IN_PROGRESS | COMPLETED | CANCELLED` (invalid -> `400`).
  - `saleState` (optional): `NOT_YET_OPEN | OPEN | SUSPENDED | CLOSED` — exact canonical internal semantics matching `CruiseDetail.saleState` (public-only `SOLD_OUT` or unknown -> `400`).
  - `shipId` (optional UUID), `departureFrom` / `departureTo` (optional `YYYY-MM-DD`, inclusive ICT `Asia/Ho_Chi_Minh` date boundaries; `from > to` -> `400`).
  - `sort` (default `DEPARTURE_DESC`): `DEPARTURE_DESC | DEPARTURE_ASC | ACTIONABLE` (invalid -> `400`).
  - `page` (default `0`, `>= 0`), `size` (default `20`, `1..100`; invalid -> `400`).
- **Response (`CruiseSummaryPage`):**
  ```json
  {
    "items": [{
      "id": "uuid", "code": "CR-001", "title": "...",
      "shipId": "uuid", "shipName": "...",
      "departureAt": "ISO-8601", "returnAt": "ISO-8601",
      "status": "APPROVED", "saleState": "OPEN",
      "saleOpenAt": "ISO-8601", "saleCloseAt": "ISO-8601",
      "maxPassengers": 100, "revision": 3, "updatedAt": "ISO-8601"
    }],
    "total": 1, "page": 0, "size": 20
  }
  ```
- **Legacy `GET /api/cruises`:** Preserved 100% unchanged.

## 2. Other R2 & IAM-R01 Contracts
- **IAM-R01 (`PUT /api/admin/users/{id}/role`):** Rejects changing `PASSENGER` to any other role and changing internal/partner roles to `PASSENGER` with HTTP `409 Conflict` (`PASSENGER_ROLE_IMMUTABLE`). (Verified `RbacAdminApi` `@PutMapping`.)
- **Supplier Analytics (`GET /api/supplier/me/analytics`, `GET /api/internal/suppliers/{id}/dashboard`):** `activeMenus` now counts `status = 'ACTIVE'` menus within `[effective_from, effective_to]` (ICT today).
- **Search (`BE-S01`):** Vietnamese accent-insensitive + `code`/`name` search on `/api/ships`, `/api/supplier/me/offerings`, `/api/supplier/me/products`, `/api/suppliers/{id}/offerings`, `/api/suppliers/{id}/products`; `/api/ports/{id}/destinations` stays `name`-only (P02 T10) with accent folding.
- **Supplier Menus (`BE-S02`):** Lifecycle `DRAFT -> ACTIVE -> RETIRED`; `ACTIVE`/`RETIRED` menus are immutable (use `POST /versions` for new editable `DRAFT`).
- **Supplier Kind UI Gate (`BE-S03.A`):** Hide crew-team creation CTAs when `supplier.kind !== 'CREW'` (BE blocks cross-kind writes with `409`).
