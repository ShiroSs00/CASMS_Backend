# CLEAN04-03 & CLEAN04-04 — Commercial Offering & SHIP_INCLUDED Lifecycle

## 1. Commercial Offerings (`source_type = 'SUPPLIER'`)
- Owned strictly by the Supplier tenant (`store.own(actor)` / `store.lockOwn(actor)`). Cross-tenant access returns `404`/`403`.
- Lifecycle: `DRAFT` -> `ACTIVE` -> `RETIRED`.
- Retirement blocked with `409 OPERATIONAL_BLOCKER` when referenced by any `APPROVED` or `IN_PROGRESS` cruise.
- Never hard-deleted when referenced by approved cruises, bookings, usage history, or settlements.

## 2. Ship-Included Activities (`source_type = 'SHIP_INCLUDED'`)
- Managed exclusively by `ACTIVITY_SERVICE_MANAGER`; readable by `ACTIVITY_SERVICE_MANAGER`, `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`.
- Endpoints: `GET /api/internal/ship-activities`, `GET /api/internal/ship-activities/{id}` (added in CLEAN-04), `POST /api/internal/ship-activities`, `PATCH /api/internal/ship-activities/{id}`, `POST /api/internal/ship-activities/{id}/activate`, `POST /api/internal/ship-activities/{id}/retire`.
- Requires no commercial supplier, contract, or rate; `pricePerPassengerVnd = 0`; generates zero commercial supplier payable; does not create a fake internal supplier.
