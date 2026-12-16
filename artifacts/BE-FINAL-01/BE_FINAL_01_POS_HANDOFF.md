# BE-FINAL-01 POS Client Handoff (Contract Freeze)

- **Device Auth:** `X-Pos-Device-Token` header (never human JWT on POS endpoints).
- **Session & Snapshot Retrieval:**
  1. `POST /api/offline/sessions` -> returns `sessionToken`, `snapshotId`, `captureValidFrom/Until` (up to 30d), `uploadValidUntil` (+7d).
  2. `GET /api/offline/snapshots/public-key` -> fetch & pin Ed25519 X.509 SPKI public key (`keyId`).
  3. `GET /api/offline/snapshots/current` with `X-Offline-Session-Token` header ONLY (query param `?sessionToken=` is rejected `400`).
  4. Verify `SHA-256(payloadJson) == payloadChecksum` and Ed25519 signature over canonical envelope offline.
- **Capture & Sync:**
  - Online: `POST /api/pos/service-usage`, `POST /api/pos/service-usage/{id}/reverse` (blocked after voyage closure).
  - Offline: `POST /api/offline/sync-batch` (per-event `SAVEPOINT`, `clientEventId` idempotent across renewed sessions).
  - Final Reconciliation: `POST /api/offline/sources/acknowledge` with exact bidirectional set of all `clientEventId`s (online + offline, supports `0` events if truly zero).
- **PII Minimization:** Snapshots contain `displayInitials`, `bookingPassengerId`, and `qrTokenHash` (SHA-256) only — zero raw `fullName` or `bookingId`.
