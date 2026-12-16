# CLEAN-07 Offline Session Contract

- **Endpoint:** `POST /api/cruises/{cruiseId}/offline-sessions`
- **Principals:**
  - `POS_DEVICE` (`X-Pos-Device-Token` header; device must be `ACTIVE`, placed on the cruise's ship, and within credential expiry)
  - `STAFF_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `OPERATIONS_MANAGER` (JWT Bearer; assigned to cruise or OPS)
- **Lifetime Windows (Multi-Day Safe):**
  - `captureValidFrom = cruise.departureAt - 12h`
  - `captureValidUntil = min(cruise.returnAt + 6h, captureValidFrom + 30d)` (eliminates legacy 72h cap for 5–14 day voyages)
  - `uploadValidUntil = captureValidUntil + 7d` (post-voyage upload grace window)
- **Snapshot Binding:** Creating an offline session automatically issues or reuses the latest `offline_operational_snapshot` for that `(cruiseId, principal)` and registers/updates the corresponding `cruise_sync_source` (`EXPECTED`) and `cruise_sync_state` (`COLLECTING` / `AWAITING_SYNC`).
- **Revocation:** Sessions with `revoked_at IS NOT NULL` or past `uploadValidUntil` are rejected (`401`/`409`).
