# Frontend Contract Handoff (OPS & Supplier R2)

No Frontend code was modified in this Backend PR. Below are the exact Backend contracts ready for WebAdmin integration after deployment:

1. **`GET /api/cruises/summary` (NEW — BE-O01):**
   - Replaces heavy `GET /api/cruises` on paginated OPS / Cruise Manager / Ship Manager list views.
   - Query params: `q` (<=100 chars, Vietnamese accent-insensitive across `code`, `title`, `ship.name`), `status`, `shipId`, `departureFrom`, `departureTo`, `sort` (`DEPARTURE_DESC` | `DEPARTURE_ASC` | `ACTIONABLE`), `page` (>=0), `size` (1..100).
   - Response: `{ items: CruiseSummaryItem[], total: number, page: number, size: number }`.
   - Legacy `GET /api/cruises` remains unchanged.
2. **Vietnamese Accent-Insensitive & Code Search (ENHANCED — BE-S01):**
   - `GET /api/ships?q=...`, `GET /api/supplier/me/offerings?q=...`, `GET /api/supplier/me/products?q=...`, `GET /api/suppliers/{id}/offerings?q=...`, `GET /api/suppliers/{id}/products?q=...` now match both `code` and `name` with Vietnamese diacritic & `Đ`/`đ` folding.
   - `GET /api/suppliers?q=...` and `GET /api/ports?q=...` retain `name` + `code` with Vietnamese diacritic folding.
   - `GET /api/ports/{id}/destinations?q=...` retains `name`-only (P02 T10) with Vietnamese diacritic folding.
3. **Supplier Dashboard `activeMenus` (FIXED — BE-S04):**
   - `GET /api/supplier/me/analytics` and `GET /api/internal/suppliers/{id}/dashboard` now return accurate `activeMenus` (count of `ACTIVE` menus whose `[effective_from, effective_to]` includes today in `Asia/Ho_Chi_Minh`).
4. **Supplier Kind UI Gating (FE ACTION — BE-S03.A):**
   - Backend already blocks `SERVICE_ACTIVITY` suppliers from `POST /api/supplier/me/teams` with `409 Conflict` and `CREW` suppliers from products/offerings/menus with `409 Conflict`. FE should hide crew-proposal CTAs when `supplier.kind !== 'CREW'`.
5. **Supplier Shore Confirmation Cruises (EXISTING CONTRACT — BE-S03.B):**
   - `GET /api/supplier/me/shore-confirmation-cruises` returns only cruises supplied by the authenticated supplier (`cruise_offering`, `shore_trip_confirmation`, or `cruise_team`). Onboard F&B suppliers see their own cruises with empty `confirmations: []` and `actions: []` — not a data leak.
6. **Supplier Menus (EXISTING CONTRACT — BE-S02):**
   - Use `revision` from latest response on `PATCH`, `PUT /items`, `POST /publish`, `POST /retire`; `ACTIVE`/`RETIRED` menus require `POST /versions` to create a new editable `DRAFT`.
