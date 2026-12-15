# RBAC-R2 End-to-End Operational Flow

1. **Technical Fleet Model (`ADMIN`):** `POST /api/ship-models` or `POST /api/ship-models/import-bundle` -> immutable `ACTIVE` version + verified GLB asset.
2. **Ship Self-Provision (`SHIP_MANAGER`):** Browse `GET /api/ship-models` -> `POST /api/ships` -> auto-assigned `ACTIVE` ship manager -> configure cabins/areas/POS.
3. **Supplier & Commercial Setup (`ASM` + `SUPPLIER` + `FINANCE_OFFICER`):**
   - `ASM` creates supplier, capabilities, contract draft, and submits contract.
   - `FINANCE_OFFICER` approves contract (`ACTIVE`).
   - `SUPPLIER` creates offerings/products/menus & proposes commercial rates -> `FINANCE_OFFICER` approves rates.
   - `SUPPLIER`/`ASM` proposes crew packages (`SHIP_CREW`/`HOUSEKEEPING_CREW`) -> `ASM` approves crew packages.
4. **Cruise Planning & Assignment (`CRUISE_MANAGER` + `ASM` + `OPERATIONS_MANAGER`):**
   - `CRUISE_MANAGER` creates draft cruise (auto-owner), looks up ASM via `GET /api/assignments/candidates?role=ACTIVITY_SERVICE_MANAGER`, assigns ASM via `PUT /api/cruises/{id}/manager`.
   - `CRUISE_MANAGER` configures ports, cabin prices, crew teams, commercial offerings, packages, and submits cruise (`PENDING_APPROVAL`).
   - `OPERATIONS_MANAGER` approves cruise (`APPROVED`), opens sale, and assigns `STAFF_MANAGER`.
5. **Booking, Trip Execution & Settlement:** Unchanged (`PASSENGER` booking/SePay, `STAFF_MANAGER` check-in/QR/POS/offline sync, `FINANCE_OFFICER` cost verification & supplier settlement).
