# CASMS P04.2 — Passenger-Safe 3D Model Asset Contract (`GET /api/passenger/me/trips/{bookingId}/ship-map/asset`)

- **Fail-Closed Security Gate (V34):**
  - `casms_core.ship_model_version_asset.passenger_safe boolean NOT NULL DEFAULT false`.
  - If no asset exists for `cruise.model_version_id` -> `404 NOT FOUND`.
  - If asset exists with `passenger_safe = false` -> `409 CONFLICT` (never exposes unscreened internal technical CAD/GLB models to passengers!).
  - If `passenger_safe = true` -> `200 OK` streaming exact binary payload from `ship_model_asset_blob`.
- **HTTP Headers:**
  - `Content-Type: model/gltf-binary`
  - `ETag: "<sha256>"`
  - `X-Asset-Sha256: <sha256>`
  - `Cache-Control: private, max-age=3600`
- **Operational Note:** Production models must be explicitly audited/optimized and marked `passenger_safe = true` by Admin before Mobile 3D rendering activates; otherwise Mobile falls back cleanly to 2D deck/area map (`PASSENGER_SAFE_ASSET_PENDING`).
