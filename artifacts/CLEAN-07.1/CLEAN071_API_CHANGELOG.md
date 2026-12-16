# CLEAN-07.1 API Changelog (`290 -> 292` HTTP Operations)

## Added Endpoints (+2)
1. `GET /api/offline/snapshots/public-key` — Returns Ed25519 X.509 SPKI public key (`keyId`, `algorithm`, `format`, `publicKeyBase64`) for offline POS signature verification.
2. `POST /api/cruises/{id}/sync/confirm-zero-sources` — Allows `OPERATIONS_MANAGER` to explicitly confirm a zero-POS voyage (`sourceInventoryStatus = VERIFIED_ZERO_SOURCES`) with mandatory audit `note`.

## Breaking Security & Integrity Hardening
- `GET /api/offline/snapshots/current`: Removed `?sessionToken=` query parameter support (now returns `400 Bad Request` if present; requires `X-Offline-Session-Token` header). Added `signatureAlgorithm` (`Ed25519`) and `signingKeyId` to response; replaced raw `fullName` & `bookingId` in `SnapshotPassengerEntry` with `displayInitials`.
- `GET /api/cruises/{id}/sync-status`: Added `sourceInventoryStatus` (`FROZEN`, `VERIFIED_ZERO_SOURCES`, `LEGACY_PRE_V36`, `UNPREPARED`) and `originKind` (`PREPARATION_FROZEN`, `SESSION_REGISTERED`) per source.
- `POST /api/offline/sources/acknowledge`: Enforces exact bidirectional event set equality against server-received online+offline events and rejects unresolved reviews.
- `POST /api/pos/service-usage/{id}/reverse`: Blocked (`409`) after voyage sync closure; verifies actor/device ownership and payload fingerprint before idempotent return.
