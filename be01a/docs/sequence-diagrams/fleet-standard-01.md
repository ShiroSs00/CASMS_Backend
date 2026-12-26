# FLEET-STANDARD-01 — Model Cabin Profiles & Versioned Ship Model Cutover

Routes:
- `GET /api/ship-models/{id}/versions/{versionId}/cabin-profiles`
- `PUT /api/ship-models/{id}/versions/{versionId}/cabin-profiles`
- `POST /api/ship-models/{id}/versions/{versionId}/standard-eligibility`
- `GET /api/ships/{id}/model-bindings`
- `POST /api/ships/{id}/model-cutover/dry-run`
- `POST /api/ships/{id}/model-cutover/apply`

```mermaid
sequenceDiagram
    participant Admin as ADMIN / OPS
    participant API as FleetApi
    participant Svc as FleetModels / FleetShips
    participant DB as PostgreSQL 17 (casms_core)

    Admin->>API: PUT /api/ship-models/{id}/versions/{versionId}/cabin-profiles
    API->>Svc: upsertCabinProfiles
    Svc->>DB: Upsert ship_model_cabin_profile + ship_model_cabin_profile_allowed_type (APPROVED only)
    DB-->>API: 200 ModelCabinProfileView[]

    Admin->>API: POST /api/ship-models/{id}/versions/{versionId}/standard-eligibility
    API->>Svc: updateStandardEligibility (STANDARD_APPROVED / LEGACY_RESTRICTED)
    Svc->>DB: Verify all physical cabins have APPROVED profiles -> update standard_eligibility
    DB-->>API: 200 StandardEligibilityView

    Admin->>API: GET /api/ship-models/{id}/versions/{versionId}/cabin-profiles
    API->>Svc: cabinProfiles
    Svc->>DB: Query ship_model_cabin_profile + per-profile allowed types
    DB-->>API: 200 ModelCabinProfileView[]

    Admin->>API: GET /api/ships/{id}/model-bindings
    API->>Svc: bindingHistory
    Svc->>DB: Query ship_model_binding (CURRENT + HISTORICAL, read-only for runtime)
    DB-->>API: 200 ShipModelBindingHistoryEntry[]

    Admin->>API: POST /api/ships/{id}/model-cutover/dry-run
    API->>Svc: dryRunModelCutover
    Svc->>DB: Evaluate cruises, maintenance, POS, offerings, offline sync, open settlements, profiles
    DB-->>API: 200 ShipModelCutoverDryRun (planHash + blockers)

    Admin->>API: POST /api/ships/{id}/model-cutover/apply
    API->>Svc: applyModelCutover (planHash + CAS + APPLY_SHIP_MODEL_CUTOVER)
    Svc->>DB: SECURITY DEFINER execute_authorized_ship_model_cutover -> HISTORICAL old -> CURRENT new
    DB-->>API: 200 ShipModelCutoverResult
```
