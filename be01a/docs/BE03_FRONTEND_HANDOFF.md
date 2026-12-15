# BE03 — Frontend & Downstream API Contract Handoff

- **Module:** `be01a` (`com.casms:casms-be01a`, Spring Boot 3.3.4 / Java 21 / PostgreSQL 17.12)
- **Base Release:** BE02 (`1b784d2d641de74bc4941331c9e00f06c8d7dcdd`)
- **Migrations:** `V1`–`V8` (`V5` Fleet/Models, `V6` Canonical Activity Locations, `V7` POS Devices & Placements, `V8` POS Placement Reference Integrity)
- **Verified Routes:** 95 operations (`docs/BE03_OPENAPI.json`, `docs/sequence-diagrams/BE03_API_INVENTORY.md`)

## 1. Fleet Model & ZIP/GLB Bundle Import
- `GET /api/ship-models`, `GET /api/ship-models/{id}/versions`, `GET /api/ship-models/{id}/versions/{versionId}`
  - `SHIP_MANAGER` is strictly scoped to revisions pinned by currently assigned ships (returns `403` for unassigned revisions).
- `POST /api/ship-models` (`FLEET_MODEL_PROVISION`) / `POST /api/ship-models/{id}/versions` (`FLEET_MODEL_VERSION`)
  - Canonical JSON manifest with affine `worldMatrix` (16 elements, invertible, bottom row `[0,0,0,1]`).
- **New Multipart ZIP/GLB Bundle Endpoints:**
  - `POST /api/ship-models/import-bundle?code=<CODE>&name=<NAME>` (`multipart/form-data`, part `file` = `.zip`) → `201 Created` (`Model`).
  - `POST /api/ship-models/{id}/versions/import-bundle` (`multipart/form-data`, part `file` = `.zip`) → `201 Created` (`ModelVersion`).
  - `GET /api/ship-models/{id}/versions/{versionId}/asset` → `200 OK` (`Content-Type: model/gltf-binary`, `ETag: "<sha256>"`, `Cache-Control: private, immutable, max-age=31536000`). Authenticated OPS/ASM per scope; `SHIP_MANAGER` restricted strictly to currently assigned pinned revision (`403` otherwise); metadata-only versions return `404` and expose `binaryAssetAvailable: false`.
  - ZIP must contain `manifest.json` + referenced `.glb` binary (`assetReference` or legacy `assets.full`). Server persists binary content-addressed in PostgreSQL `BYTEA`, computes real binary SHA-256 (rejects declared checksum mismatch with `400`), validates GLB 2.0 chunk bounds/alignment, rejects external URIs, traverses reachable scene graph from `scenes[].nodes`, rejects duplicate node names, and verifies all manifest deck/area/cabin codes.

## 2. Ship Provisioning, Manager Assignment & Areas
- `POST /api/ships` requires both `SHIP_PROVISION` and `SHIP_MANAGER_ASSIGN` capabilities on `OPERATIONS_MANAGER`.
- `PATCH /api/ships/{id}` & `PATCH /api/ships/{id}/areas/{areaId}`: operational allowlist only (`revision` required for optimistic locking; `modelVersionId` immutable).
- `POST /api/ships/{id}/manager/reassign` (`SHIP_MANAGER_REASSIGN`) & `GET /api/ships/{id}/manager/history`: atomic handover, immediate scope revocation for prior manager, immutable history.
- `POST /api/ships/{id}/decommission` (`SHIP_DECOMMISSION`): requires all ship POS devices to be `RETIRED` first.

## 3. Canonical Activity Locations (Onboard & Onshore)
- `GET/POST /api/ports`, `GET/POST /api/ports/{id}/destinations`
- `GET/PUT /api/supplier/me/offerings/{id}/shore-location`: tenant-bound to supplier owning the `ONSHORE` offering.
- `GET/POST /api/ships/{id}/offering-placements`: returns `422` (`ACTIVITY_AREA_MODEL_MISMATCH`) on wrong ship/model/area; `operationallyEligible` is dynamically recalculated from approved supplier rate and area capacity.

## 4. POS Devices & Immutable Historical Placements (BE06 Handoff)
- `GET/POST /api/ships/{id}/pos-devices`, `GET/PATCH /api/ships/{id}/pos-devices/{deviceId}`
- `GET /api/ships/{id}/pos-devices/{deviceId}/placements` (supports optional `?at=<ISO-8601>` for as-of historical placement resolution via `tstzrange(placed_at, released_at, '[)')`).
- `POST /api/ships/{id}/pos-devices/{deviceId}/placements`: atomic move, closes previous interval, preserves immutable history.
- **New Immutable Lookup Endpoint:** `GET /api/ships/{id}/pos-placements/{placementId}` → returns exact `Position` even after device moves or is `RETIRED`.
- **BE06 Database FK Contract (Zero Fake Transactions in BE03):** `casms_core.pos_placement` exposes `UNIQUE (id, device_id, ship_id)` (`pos_placement_ref_key`) so downstream BE06 usage/consumption tables can enforce immutable composite foreign keys without cross-device or cross-ship drift.

## 5. Supplier Dashboards
- `GET /api/supplier/me/dashboard` (tenant-bound `SUPPLIER`; rejects `supplierId` query override with `400`).
- `GET /api/internal/supplier-dashboards` (`ACTIVITY_SERVICE_MANAGER` only; `403` for all other roles).
