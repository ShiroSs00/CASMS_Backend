# GET /api/ships/{id}/offering-placement-candidates

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and current account
    participant API as FleetApi
    participant Service as locations.onboardCandidates
    participant DB as PostgreSQL casms_core
    Client->>Security: GET /api/ships/{id}/offering-placement-candidates
    alt Invalid or stale session
        Security-->>Client: 401
    else Valid session
        Security->>API: Invoke onboardPlacementCandidates
        API->>Service: shipId, modelVersionId, shipAreaId, filters and authenticated actor
        Note over Service,DB: Authorize ACTIVITY_SERVICE_MANAGER and validate ship/version/area before query
        Service->>DB: Check active ship, matching modelVersionId, active area, and query eligible candidates
        alt Permission, scope, validation or lifecycle failure
            DB-->>Service: Missing row or invariant failure
            Service-->>Client: 400, 403, 404, 409 or 422
        else Authorized operation
            DB-->>Service: Paginated candidate list (SHIP_INCLUDED + active SERVICE_ACTIVITY suppliers)
            Service-->>API: Page of OfferingPlacementCandidate
            API-->>Client: 200
        end
    end
```
