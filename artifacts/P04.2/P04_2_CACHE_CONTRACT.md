# CASMS P04.2 — Read-Only Cache Metadata Contract (CF-12 Pre-Work)

- **Metadata Returned (`TripCacheMetadata` on `/trips/{bookingId}` and `/ship-map`):**
  - `cruiseId`, `shipId`, `modelVersionId`, `manifestSha256`, `assetSha256`, `assetAvailability`, `generatedAt`.
- **3D GLB Caching Headers (`/ship-map/asset`):**
  - `ETag: "<sha256>"`
  - `X-Asset-Sha256: <sha256>`
  - `Cache-Control: private, max-age=3600`
- **Scope Boundary:** P04.2 provides deterministic read-only cache validation metadata and ETags. Full mobile offline write queue / offline QR verification / conflict resolution (`CF-12`) remains deferred to **CLEAN-07**.
