# CLEAN-03 Cabin Type & Physical Cabin Contract

## 1. Ownership Split
- **`cabin_type` (Global Master Classification):** Created and updated exclusively by **`ADMIN`** (`POST /api/cabin-types`, `PATCH /api/cabin-types/{id}`). Readable by `ADMIN`, `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`.
- **`ship_cabin` (Physical Ship Cabins):** Created and updated exclusively by the assigned **`SHIP_MANAGER`** (`POST /api/ships/{shipId}/cabins`, `PATCH /api/ships/{shipId}/cabins/{cabinId}`). `OPERATIONS_MANAGER` cannot create or mutate physical cabins.
- **Room Pricing (`cruise_cabin_price`):** Remains exclusively with **`CRUISE_MANAGER`** per cabin type per cruise. Fleet endpoints never mutate room prices or booking price snapshots.

## 2. Structural & 3D Integrity
- Composite FK `(ship_id, model_version_id)` -> `ship(id, model_version_id)`.
- Composite FK `(model_version_id, deck_code)` -> `ship_model_deck(model_version_id, code)`.
- Optional 3D binding `model_cabin_code` enforced by composite FK `(model_version_id, deck_code, model_cabin_code)` -> `ship_model_cabin(model_version_id, deck_code, code)` and unique index `(ship_id, model_cabin_code)`.
- Unique `(ship_id, code)`.

## 3. Dependency Protection on Cabin Changes (`PATCH /api/ships/{shipId}/cabins/{cabinId}`)
- Changing `cabinTypeId` is blocked (`409 CABIN_TYPE_CHANGE_BLOCKED_REFERENCED`) if referenced by any `cruise_cabin`.
- Transitioning `ACTIVE` -> `INACTIVE` or `MAINTENANCE` is blocked (`409 CABIN_HAS_ACTIVE_BOOKING` / `CABIN_COMMITTED_IN_CRUISE`) if the cabin is in any `APPROVED`/`IN_PROGRESS` cruise or has a `HELD`/`CONFIRMED` `booking_room`.
- If only `DRAFT` cruises reference the cabin, the update succeeds and returns `affectedDraftCruiseIds[]`; `CruisePlanningService.evaluateReadiness()` surfaces `CABIN_UNAVAILABLE_OR_MAINTENANCE` for review by `CRUISE_MANAGER`.
