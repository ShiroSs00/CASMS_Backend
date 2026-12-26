# 13 — Frontend / Mobile / POS Contract Handoff (Read-Only Scope)

- **Client Modifications in This Phase:** **NONE** (strictly Backend + DB + Deployment).
- **Total Runtime HTTP Operations:** **321** (unchanged from V47; OpenAPI `be01a/docs/BE03_OPENAPI.json` & `BE03_API_INVENTORY.md` 100% in sync).

## Key Backend Contracts Ready for FE / Mobile / POS Integration

1. **WebAdmin Fleet Provisioning:**
   - Query `GET /api/ship-models` -> filter `STANDARD_APPROVED` (`BHAYA_SOUL`, `CAPELLA_CRUISE`).
   - `POST /api/ships` auto-materializes all `20`/`29` cabins and `7`/`11` areas in a single transaction; legacy models return `409 STANDARD_CATALOG_MODEL_REQUIRED` once strict catalog mode is enabled.
   - `GET /api/cabin-types?modelVersionId={mvId}&activeOnly=true` returns strictly the 4 Bhaya or 8 Capella canonical cabin types.
2. **WebAdmin Cutover Workflow:**
   - `POST /api/ships/{id}/model-cutover/dry-run` -> returns exact `blockers[]` + object-fingerprinted `planHash`.
   - `POST /api/ships/{id}/model-cutover/apply` -> requires `planHash`, CAS `revision`, `confirmation = APPLY_SHIP_MODEL_CUTOVER`, and `reason`.
   - `GET /api/ships/{id}/model-bindings` -> returns `CURRENT` and `HISTORICAL` bindings.
   - `GET /api/ships/{id}/cabins` defaults to current generation only (`?includeHistorical=true` for audit view); `PATCH` on historical cabins returns `409 HISTORICAL_CABIN_IMMUTABLE`.
3. **Passenger Mobile App:**
   - Existing `GET /api/ship-models/{id}/versions/{versionId}/asset` (binary GLB + ETag) and passenger workspace endpoints remain 100% backward compatible for both historical (legacy) and new (standard) voyages.
   - Real-device WebP texture QA remains `CLIENT_TEST_PENDING`.
