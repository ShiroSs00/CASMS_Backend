# CLEAN-07 Service Usage & Attendance Contract

- **Action-Specific RBAC:**
  - `POS_DEVICE`: ONLY `SERVICE_USAGE` (rejected on `CHECK_IN` and `ACTIVITY_ATTENDANCE`).
  - `ACTIVITY_SERVICE_MANAGER`: ONLY `ACTIVITY_ATTENDANCE` (rejected on `CHECK_IN` and `SERVICE_USAGE`).
  - `STAFF_MANAGER` / `OPERATIONS_MANAGER`: `CHECK_IN` and `ACTIVITY_ATTENDANCE`.
  - `PASSENGER`: **ZERO** write access to offline sessions, snapshots, sync batches, usage, or attendance.
- **Service Usage Rules:**
  - Supports both menu-backed offerings (validating item quantities & products in `casms_core.product`) and menu-less included offerings (`menu_id IS NULL` with empty items list).
  - Quantity `<= 0` or invalid product/offering -> `REJECTED` (isolated by `SAVEPOINT`).
  - Online `POST /api/cruises/{id}/service-usage` enforces the same cross-device/cross-voyage replay guard (`403`).
