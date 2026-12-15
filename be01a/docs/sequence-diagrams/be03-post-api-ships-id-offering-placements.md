# POST /api/ships/{id}/offering-placements

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and current account
    participant API as FleetApi
    participant Service as locations.placeOnboard
    participant DB as PostgreSQL casms_core
    Client->>Security: POST /api/ships/{id}/offering-placements
    alt Invalid or stale session
        Security-->>Client: 401
    else Valid session
        Security->>API: Invoke placeOnboard
        API->>Service: Request DTO and authenticated actor
        Note over Service,DB: One service transaction. IAM serialization precedes fleet mutation
        Service->>DB: Close current history and open successor atomically
        alt Permission, scope or lifecycle failure
            DB-->>Service: Missing row or constraint failure
            Service-->>Client: 400, 403, 404, 409 or 422
        else Authorized operation
            DB-->>Service: Scoped result or committed change
            Service-->>API: Typed result
            API-->>Client: 201
        end
    end
```
