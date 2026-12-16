# CLEAN-07 POS Client Integration Handoff

## Workflow
1. **Pre-Departure:** Call `POST /api/cruises/{cruiseId}/offline-sessions` with `X-Pos-Device-Token` to open session (valid up to 30d + 7d upload grace) and bind to latest snapshot.
2. **Fetch Signed Snapshot:** Call `GET /api/offline/snapshots/current?cruiseId={cruiseId}` with `X-Pos-Device-Token`. Verify `serverSignature` and `payloadChecksum`. Store locally; note snapshot contains only `qrTokenHash` (SHA-256), never plaintext QR or PII.
3. **Offline Capture:** Scan passenger QR, compute `SHA-256(qrToken)`, validate against snapshot `qrTokenHash` and `[captureValidFrom, captureValidUntil]`, generate unique UUID `clientEventId` per event, queue locally.
4. **Post-Voyage / Online Sync:** Upload batches via `POST /api/offline/sync-batches` with `X-Pos-Device-Token` and `sessionToken`. Handle per-item statuses (`ACCEPTED`, `DUPLICATE_IGNORED`, `NEEDS_REVIEW`, `REJECTED`).
5. **Source Manifest Acknowledgment:** Once all queued events are uploaded (including `0` events if none occurred), call `POST /api/offline/sources/acknowledge` with `{ sessionToken, declaredEventCount, declaredEventIds }`. Repeat safely on network retry (idempotent).
