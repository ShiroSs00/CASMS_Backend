# CLEAN-01 Frontend Handoff — Admin Account Management

## Scope
- **Backend Only:** Zero FE/Mobile files modified in this release.
- **Runtime API Total:** `205` operations (`CLEAN01_OPENAPI.json`).

## New & Hardened Endpoints (ADMIN only)
1. **`GET /api/admin/users`**
   - Query params: `q` (username substring), `role` (9 canonical roles), `status` (`PENDING|ACTIVE|DISABLED`), `page` (`>=0`, default `0`), `size` (`1..100`, default `20`), `sort` (`username|role|status,asc|desc`).
   - Response (`AdminUserPage`): `{ items: [{ id, username, role, status, supplierId, supplierStatus, activeShipAssignmentCount, activeCruiseAssignmentCount }], total, page, size }`.
2. **`POST /api/admin/users/{id}/disable`**
   - `200 OK`: `{ id, username, role, status: "DISABLED", supplierId }` (idempotent).
   - `409 Conflict`: `code = "LAST_ACTIVE_ADMIN"` or `code = "OPERATIONAL_BLOCKER"` with `blockers[]` to display handoff links (`SHIP` -> Fleet Manager Reassign, `CRUISE` -> Cruise Manager Assignment).
3. **`POST /api/admin/users/{id}/enable`**
   - `200 OK`: `{ id, username, role, status: "ACTIVE", supplierId }` (idempotent; user must login again).
   - `409 Conflict`: `ACCOUNT_PENDING_ACTIVATION`, `CREDENTIAL_REQUIRED`, or `SUPPLIER_INACTIVE`.
4. **`PUT /api/admin/users/{id}/role`** (hardened)
   - Now returns `409 Conflict` (`LAST_ACTIVE_ADMIN`, `OPERATIONAL_BLOCKER` with `blockers[]`, or `ACCOUNT_DISABLED`) instead of silently revoking active cruise assignments.

## UI Integration Guidance
- Show `activeShipAssignmentCount` and `activeCruiseAssignmentCount` badges in the user table.
- When disable or role-change returns `409 OPERATIONAL_BLOCKER`, render the `blockers[]` table with `entityCode`, `assignmentType`, `entityStatus`, and `reason`, directing OPS to complete handoff before retrying.
- Keep `CLEAN-02..CLEAN-12` items untouched (outside CLEAN-01 scope).
