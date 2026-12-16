# CLEAN-03 Maintenance & Time-Based Availability Contract

## 1. Data Model (`casms_core.fleet_maintenance_block`)
- Half-open interval `[starts_at, ends_at)` with `CHECK (ends_at > starts_at)`.
- Scopes: `SHIP` (`ship_cabin_id IS NULL AND ship_area_id IS NULL`), `CABIN` (`ship_cabin_id` composite FK to `ship_cabin(id, ship_id)`), `AREA` (`ship_area_id` composite FK to `ship_area(id, ship_id)`).
- Statuses: `SCHEDULED` -> `CANCELLED` (terminal; records `cancelled_by`, `cancelled_at`).

## 2. Endpoints & RBAC
- `GET /api/ships/{id}/maintenance-blocks?status=SCHEDULED|CANCELLED`: `SHIP_MANAGER` (own ship), `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER` (assigned cruise ship), `FINANCE_OFFICER`.
- `POST /api/ships/{id}/maintenance-blocks`: assigned `SHIP_MANAGER` only.
- `POST /api/ships/{id}/maintenance-blocks/{blockId}/cancel`: assigned `SHIP_MANAGER` only.

## 3. Concurrency & Committed Cruise Protection
- Acquires `pg_advisory_xact_lock(hashtextextended('casms-cruise-ship-schedule:' || ship_id, 0))` — identical lock key and lock ordering as `guard_cruise_schedule_and_freeze()`.
- Blocks (`409 MAINTENANCE_OVERLAPS_COMMITTED_CRUISE` with `blockers[]` listing affected cruise IDs and codes):
  - `SHIP` block overlapping `PENDING_APPROVAL`/`APPROVED`/`IN_PROGRESS` cruise.
  - `CABIN` block overlapping `APPROVED`/`IN_PROGRESS` cruise with that cabin in `cruise_cabin`.
  - `AREA` block overlapping `APPROVED`/`IN_PROGRESS` cruise with an `offering_window` in that area.
- Never auto-cancels cruises or mutates booking snapshots.
- Ship decommission is blocked while any `SCHEDULED` maintenance block exists.
