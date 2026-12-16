# CLEAN-07.1 Snapshot Integrity, Asymmetric Ed25519 Verification & PII Audit (R08)

## 1. Asymmetric Ed25519 Signing & Offline Verification
- **Public Key Endpoint:** `GET /api/offline/snapshots/public-key` (accessible via `X-Pos-Device-Token` or authorized staff JWT). Returns `{ keyId, algorithm: "Ed25519", format: "X.509-SPKI-DER-BASE64", publicKeyBase64 }`.
- **Private Key Isolation:** Ed25519 private key (`coreiam.offline.snapshot-signing-private-key`, PKCS#8 Base64) remains strictly server-side; `prod` profile fails closed at startup if unconfigured.
- **Deterministic Canonical Payload:** Serialized with sorted map keys and deterministic SQL ordering, persisted verbatim in `offline_operational_snapshot.canonical_payload` (`TEXT`) alongside `payload_json` (`JSONB`) so PostgreSQL `jsonb` reformatting can never invalidate `SHA-256(payloadJson) == payloadChecksum`.
- **Signed Envelope:** `snapshotId|cruiseId|shipId|actorType|deviceId|actorUserId|posPlacementId|snapshotVersion|issuedAt|captureValidFrom|captureValidUntil|payloadChecksum|signingKeyId`.
- **Session Token Handling:** `GET /api/offline/snapshots/current` accepts `X-Offline-Session-Token` header ONLY; `?sessionToken=` query parameter is rejected (`400 Bad Request`).

## 2. PII Minimization Audit
- Removed raw `fullName` and internal `bookingId` from `SnapshotPassengerEntry`.
- Retained fields strictly necessary for offline counter service delivery: `bookingPassengerId`, `displayInitials` (e.g., `N.V.A.`), `checkinStatus`, `qrTokenHash` (SHA-256 only), `qrIssuedAt`, `qrExpiresAt`, `eligibleCruiseOfferingIds`.
- Zero raw names, emails, phone numbers, dates of birth, identity numbers, plaintext QR tokens, or supplier costs appear in snapshots.
