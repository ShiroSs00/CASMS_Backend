# FLEET-STANDARD-01 — Model Cabin Profiles & Versioned Ship Model Cutover

Routes:
- `GET /api/ship-models/{id}/versions/{versionId}/cabin-profiles`
- `PUT /api/ship-models/{id}/versions/{versionId}/cabin-profiles`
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
    Svc->>DB: Upsert ship_model_cabin_profile + ship_model_cabin_type_allowance
    DB-->>API: 200 ModelCabinProfileView[]

    Admin->>API: GET /api/ship-models/{id}/versions/{versionId}/cabin-profiles
    API->>Svc: cabinProfiles
    Svc->>DB: Query ship_model_cabin_profile
    DB-->>API: 200 ModelCabinProfileView[]

    Admin->>API: GET /api/ships/{id}/model-bindings
    API->>Svc: bindingHistory
    Svc->>DB: Query ship_model_binding (CURRENT + HISTORICAL)
    DB-->>API: 200 ShipModelBindingHistoryEntry[]

    Admin->>API: POST /api/ships/{id}/model-cutover/dry-run
    API->>Svc: dryRunModelCutover
    Svc->>DB: Evaluate committed/draft cruises, maintenance, profiles & capacity
    DB-->>API: 200 ShipModelCutoverDryRun (planHash + blockers)

    Admin->>API: POST /api/ships/{id}/model-cutover/apply
    API->>Svc: applyModelCutover (planHash + CAS + APPLY_SHIP_MODEL_CUTOVER)
    Svc->>DB: Lock ship -> HISTORICAL old binding -> CURRENT new binding -> materialize cabins/areas
    DB-->>API: 200 ShipModelCutoverResult
```
