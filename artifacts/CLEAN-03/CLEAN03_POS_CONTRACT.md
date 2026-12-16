# CLEAN-03 POS Device Lifecycle Contract

## 1. Role Separation
- **SHIP_MANAGER (assigned):** Registers devices (`POST /api/ships/{id}/pos-devices`), manages status (`PATCH`), moves placements (`POST .../placements`), provisions/revokes device credentials.
- **ACTIVITY_SERVICE_MANAGER:** Read-only device visibility + manages offering scope (`PUT /api/ships/{shipId}/pos-devices/{deviceId}/offering-scope`) strictly constrained to `ONBOARD` offerings placed in the device's current `ship_area_id` (`422` otherwise).
- **STAFF_MANAGER (assigned cruise ship):** Read-only operational overview of devices and placements on their assigned cruise's ship.
- **DEVICE (principal, not HumanRole):** Authenticates via SHA-256 hashed `pos_device_credential` to record service usage only — ZERO retail pricing, ZERO payment charges, ZERO inventory sale ledger.

## 2. Lifecycle & Concurrency Invariants
- One active placement per device (`one_current_pos_placement`), non-overlapping intervals, same-ship composite FK `(ship_area_id, ship_id)`.
- Moving a device (`POST /api/ships/{id}/pos-devices/{deviceId}/placements`) atomically closes the prior placement, inserts the new placement, and prunes any `pos_device_offering_scope` rows for offerings not placed in the new `ship_area_id`.
- Transitioning a device to `INACTIVE` or `RETIRED` atomically closes the active placement, revokes active `pos_device_credential`, revokes active `offline_session` for that `device_id`, and clears `pos_device_offering_scope` on `RETIRED`.
- Historical `service_usage_event` references `(pos_placement_id, device_id, ship_id)` via V8 `pos_placement_ref_key` immutably; past placements are never rewritten.
- Plaintext credentials are returned once on issuance and never exposed in list/detail endpoints.
