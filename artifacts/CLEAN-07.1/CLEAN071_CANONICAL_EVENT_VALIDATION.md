# CLEAN-07.1 Canonical Event Validation, Reprocessing & Idempotency Contract (R03, R04, R05, R07)

## 1. Shared Canonical Execution & Reprocessing (R03 & R04)
- Both `syncOfflineBatch()` and `resolveOfflineReview(APPROVE_REPROCESS)` execute `executeCanonicalEvent()`, enforcing identical domain invariants for `SERVICE_USAGE`, `ACTIVITY_ATTENDANCE`, and `CHECK_IN`:
  - Original actor RBAC & cruise scope.
  - Temporal intersection: `occurredAt <= now + 30s`, `captureValidFrom <= occurredAt <= captureValidUntil`, `snapFrom <= occurredAt <= snapUntil`, `occurredAt <= actualReturnAt`, `occurredAt >= actualDepartureAt` (for `SERVICE_USAGE`), and pre-departure check-in window (`departureAt - 12h` for `CHECK_IN`).
  - Historical POS credential validity at `occurredAt` and historical `pos_placement` at `occurredAt`.
  - Fail-closed onboard area resolution (`targetAreaId == null -> 422`).
  - Snapshot authorization: verifies offering presence, passenger entitlement, and snapshot menu items (preserving legitimate historical usage even if live entitlement/menu/QR changes afterward).
  - Historical QR validity at `occurredAt` (`issued_at <= occurredAt < expires_at`, `revoked_at` after `occurredAt`).
- Review approval (`APPROVE_REPROCESS`) **cannot** override intrinsically invalid timestamps, unauthorized offerings, wrong historical placement, invalid products, or legacy V34 rows without payload (`LEGACY_V34_UNRECOVERABLE_PAYLOAD`).

## 2. Unified Canonical Fingerprint (R05)
- `OfflineEventFingerprint` hashes `(eventType, clientEventId, cruiseId, actorType, deviceId, actorUserId, occurredAt, cruiseOfferingId, offeringWindowId, bookingPassengerId, qrTokenHash, canonicalItems, normalizedNote)` with SHA-256.
- Deliberately omits `sessionId` and `snapshotId` so repeated uploads across renewed sessions/snapshots remain idempotent `DUPLICATE`s.
- Serialized under `pg_advisory_xact_lock('casms-offline-ev:' || clientEventId)` across `offline_event_inbox`, `service_usage_event`, and `activity_attendance`, preventing cross-type collisions (`EVENT_TYPE_COLLISION`), cross-source data disclosure (`403` / `CROSS_SOURCE_REPLAY_REJECTED`), and payload mutations (`409` / `IDEMPOTENCY_PAYLOAD_CONFLICT`).
