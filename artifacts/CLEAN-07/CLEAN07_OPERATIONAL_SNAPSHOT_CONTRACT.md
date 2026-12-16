# CLEAN-07 Operational Snapshot Contract

- **Endpoint:** `GET /api/offline/snapshots/current?cruiseId={uuid}`
- **Principals:** `POS_DEVICE` (`X-Pos-Device-Token`), `STAFF_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `OPERATIONS_MANAGER`.
- **Immutability & Integrity:**
  - Persisted in `casms_core.offline_operational_snapshot` (append-only via `guard_be05_append_only()`).
  - Signed with HMAC-SHA256 (`serverSignature`) over canonical envelope + `payloadChecksum` (SHA-256 of canonical `payloadJson`).
- **Data Minimization (Security Guarantee):**
  - Contains ONLY operational validation data needed offline: cruise window, ship areas/offerings/menus/products (for POS scope), confirmed passenger IDs, cabin/package entitlements, and **SHA-256 hashes of active passenger QR tokens** (`qrTokenHash`).
  - **NEVER** contains plaintext QR tokens, password hashes, email addresses, phone numbers, identity documents, supplier contract rates, or financial totals.
