# CLEAN-07.1 POS Client Integration Handoff

1. **Public Key Pinning / Refresh:** Call `GET /api/offline/snapshots/public-key` with `X-Pos-Device-Token` to cache the `Ed25519` X.509 SPKI public key (`keyId`).
2. **Header-Only Session Token:** Always pass `X-Offline-Session-Token` in HTTP headers when calling `GET /api/offline/snapshots/current` (never in URL query parameters).
3. **Offline Snapshot Verification:**
   - Compute `SHA-256(rawPayloadJson)` and assert equality with `payloadChecksum`.
   - Build canonical envelope `snapshotId|cruiseId|shipId|actorType|deviceId|actorUserId|posPlacementId|snapshotVersion|issuedAt|captureValidFrom|captureValidUntil|payloadChecksum|signingKeyId`.
   - Verify `serverSignature` (Base64) using `Ed25519` public key.
4. **Minimized Passenger Display:** Use `displayInitials` + `bookingPassengerId` + `qrTokenHash` (raw `fullName` and `bookingId` are no longer included).
5. **Exact Bidirectional Manifest:** `POST /api/offline/sources/acknowledge` must declare the **exact** set of all `clientEventId`s recorded by this device on this cruise (both online and offline). Retrying an identical acknowledgment after voyage closure is safe (`200 OK`).
