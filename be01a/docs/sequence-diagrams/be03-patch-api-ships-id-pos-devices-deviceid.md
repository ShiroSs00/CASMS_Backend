# PATCH /api/ships/{id}/pos-devices/{deviceId}

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and current account
    participant API as FleetApi
    participant Service as devices.setStatus
    participant DB as PostgreSQL casms_core
    Client->>Security: PATCH /api/ships/{id}/pos-devices/{deviceId}
    alt Invalid or stale session
        Security-->>Client: 401
    else Valid session
        Security->>API: Invoke changeDeviceStatus
        API->>Service: Request DTO and authenticated actor
        Note over Service,DB: One service transaction. IAM serialization precedes fleet mutation
        Service->>DB: Check current actor, capability, scope and resource invariants
        alt Permission, scope or lifecycle failure
            DB-->>Service: Missing row or constraint failure
            Service-->>Client: 400, 403, 404, 409 or 422
        else Authorized operation
            DB-->>Service: Scoped result or committed change
            Service-->>API: Typed result
            API-->>Client: 200
        end
    end
```
