# CLEAN-07 Offline QR Validation Contract

- **Capture-Time Verification (Offline Client):**
  - Client hashes scanned QR token with SHA-256 and matches against `qrTokenHash` in the signed `offline_operational_snapshot`, verifying `occurredAt` falls inside `[captureValidFrom, captureValidUntil]`.
  - Offline clients never store plaintext QR tokens in local snapshots.
- **Upload-Time Verification (Backend `OfflineSyncService`):**
  - Resolves QR record by `SHA-256(qrToken)` against `casms_core.passenger_qr`.
  - Evaluates validity **at `occurredAt`** (NOT upload time):
    - QR expired after `occurredAt` (e.g., voyage completed before sync) -> **VALID** (`ACCEPTED`).
    - QR revoked **before** `occurredAt` -> **`NEEDS_REVIEW`** with `reasonCode = QR_REVOKED_BEFORE_OCCURRENCE`.
    - Unknown/invalid QR or passenger not on cruise -> **`REJECTED`**.
  - Raw QR token is **NEVER** persisted in `offline_event_inbox.normalized_payload` and **NEVER** returned in review APIs.
