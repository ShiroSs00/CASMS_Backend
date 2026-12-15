# RBAC-R2 Assignment & Candidate Directory Contract

## 1. Ship Manager Assignment
- **Initial Provision (`POST /api/ships`):** `SHIP_MANAGER` only. Server sets `manager_user_id = actor.id()`, `assigned_by = actor.id()`, `assignment_status = 'ACTIVE'` in one transaction. Client passing another `managerUserId` -> `403 Forbidden`.
- **Handoff (`POST /api/ships/{id}/manager/reassign`):** `OPERATIONS_MANAGER` (with `SHIP_MANAGER_REASSIGN`). Closes prior row (`CLOSED`) and inserts new `ACTIVE` row atomically.

## 2. Cruise Role Assignment (`PUT /api/cruises/{id}/manager`)
- `CRUISE_MANAGER`: Auto-assigned on `POST /api/cruises`; handed off by `OPERATIONS_MANAGER`.
- `ACTIVITY_SERVICE_MANAGER`: Assigned/reassigned ONLY by the cruise's active `CRUISE_MANAGER` owner (on editable cruises).
- `STAFF_MANAGER`: Assigned/reassigned ONLY by `OPERATIONS_MANAGER`.

## 3. Scoped Candidate Directory (`GET /api/assignments/candidates`)
- Query params: `role` (required), `q` (optional username filter), `page` (default `0`), `size` (`1..100`, default `20`).
- Access rules:
  - `CRUISE_MANAGER` -> `role = ACTIVITY_SERVICE_MANAGER` ONLY (all other roles -> `403`).
  - `OPERATIONS_MANAGER` -> `role IN {CRUISE_MANAGER, SHIP_MANAGER, STAFF_MANAGER}` ONLY (all other roles -> `403`).
  - All other roles -> `403`.
- Response: `{ items: [{ id, username, role, eligible }], total, page, size }` (zero credentials/PII).
