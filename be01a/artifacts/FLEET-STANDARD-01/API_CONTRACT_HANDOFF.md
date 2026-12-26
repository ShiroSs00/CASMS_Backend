# CASMS — FLEET-STANDARD-01 API & FE Contract Handoff (Docs Only)

> **Scope Notice:** No Frontend (`CASMS_WebAdmin`, `CASMS_WebBooking`), Mobile, or POS code was modified.

## 1. Backward-Compatible Query Extensions
- **`GET /api/cabin-types?modelVersionId={uuid}&activeOnly={true|false}`:**
  - When `modelVersionId` is supplied, returns ONLY cabin types mapped in `ship_model_cabin_profile` or `ship_model_cabin_type_allowance` for that model version (prevents selecting legacy or cross-model cabin types).
  - When omitted, preserves existing global list (with optional `activeOnly=true`).
- **`GET /api/ships/{shipId}/cabins?includeHistorical={false|true}`:**
  - Default `includeHistorical=false` returns ONLY the ship's **current** `model_version_id` generation cabins (zero double-counting).
  - `includeHistorical=true` returns both current and retired historical generation cabins for audit views.

## 2. New Standard Model Profile & Versioned Cutover Endpoints
- **`GET /api/ship-models/{id}/versions/{versionId}/cabin-profiles`:** Lists all cabin profiles (`deckCode`, `modelCabinCode`, `defaultCabinTypeId`, `displayRoomLabel`, `marketedAreaM2`, `physicalBays`, `approvedMinOccupancy`, `approvedMaxOccupancy`, `approvalStatus`, `provenance`).
- **`PUT /api/ship-models/{id}/versions/{versionId}/cabin-profiles`** (`FLEET_MODEL_VERSION` capability / `ADMIN`): Upserts & approves model cabin profiles + optional `allowedCabinTypeIds`.
- **`POST /api/ships`** (existing route): When the chosen `modelVersionId` has cabin profiles, ALL model cabins must have `APPROVED` profiles; provisioning atomically materializes all physical cabins (20 Bhaya / 29 Capella) + areas (7 / 11) in 1 transaction. Rejects with `409 CABIN_PROFILE_UNAPPROVED` or `409 CAPACITY_EXCEEDS_STANDARD_MODEL` if invalid.
- **`POST /api/ships/{shipId}/cabins`** (existing route): On standardized models, enforces `422 MODEL_CABIN_REQUIRED`, `422 CABIN_PROFILE_UNAPPROVED`, `422 CABIN_TYPE_MODEL_MISMATCH`, and `409 MODEL_CABIN_ALREADY_BOUND`.
- **`GET /api/ships/{id}/model-bindings`:** Lists the ship's `CURRENT` and `HISTORICAL` model bindings.
- **`POST /api/ships/{id}/model-cutover/dry-run`** (`OPERATIONS_MANAGER`, `ADMIN`): Body `{targetModelVersionId, targetOperatingCapacity}` → returns `{eligible, blockers[], planHash, shipRevision, targetModelCabins, targetModelAreas}`.
- **`POST /api/ships/{id}/model-cutover/apply`** (`OPERATIONS_MANAGER`, `ADMIN`): Body `{targetModelVersionId, targetOperatingCapacity, revision, planHash, confirmation: "APPLY_SHIP_MODEL_CUTOVER", reason}` → atomically switches binding, retires old generation cabins/areas (`INACTIVE`, never deleted), materializes new generation cabins/areas, and preserves ship UUID + manager + historical voyages.
