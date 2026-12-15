# GET /api/ships/{id}/pos-placements/{placementId}

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and current account
    participant API as FleetApi
    participant Service as devices.placement
    participant DB as PostgreSQL casms_core
    Client->>Security: GET /api/ships/{id}/pos-placements/{placementId}
    alt Invalid or stale session
        Security-->>Client: 401
    else Valid session
        Security->>API: Invoke placement
        API->>Service: Ship id, placement id and authenticated actor
        Note over Service,DB: Read-only lookup of immutable historical or active POS placement
        Service->>DB: Select placement scoped to ship
        alt Scope or missing placement failure
            DB-->>Service: Not found or forbidden
            Service-->>Client: 403 or 404
        else Authorized operation
            DB-->>Service: Immutable Position row
            Service-->>API: Position
            API-->>Client: 200
        end
    end
```
