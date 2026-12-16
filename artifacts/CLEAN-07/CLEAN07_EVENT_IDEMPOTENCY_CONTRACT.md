# CLEAN-07 Event Idempotency & Cross-Source Replay Contract

- **Canonical Fingerprint:** SHA-256 hex digest computed over normalized `(cruiseId, eventType, passengerId, targetId, occurredAt, canonicalItemsJson)` — identical algorithm for online and offline events.
- **Idempotent Replay:** Same `clientEventId` + same `(actorType, deviceId/actorUserId, cruiseId)` + identical fingerprint -> `DUPLICATE_IGNORED` (HTTP 200, no duplicate domain row).
- **Payload Mutation Attack:** Same `clientEventId` + different fingerprint -> `IDEMPOTENCY_PAYLOAD_CONFLICT` (HTTP 200 per-item `REJECTED` in batch; HTTP 409 online).
- **Cross-Source / Cross-Voyage Replay:** Same `clientEventId` submitted by a different POS device, different user, or against a different cruise -> `CROSS_SOURCE_REPLAY_REJECTED` (batch `REJECTED`; HTTP 403 online).
