# POST /api/ship-models/{id}/versions/import-bundle

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and current account
    participant API as FleetApi
    participant Service as models.newVersionFromBundle
    participant DB as PostgreSQL casms_core
    Client->>Security: POST /api/ship-models/{id}/versions/import-bundle
    alt Invalid or stale session
        Security-->>Client: 401
    else Valid session
        Security->>API: Invoke importModelVersionBundle
        API->>Service: Multipart ZIP/GLB bundle, model id and authenticated actor
        Note over Service,DB: Compute binary SHA-256, parse GLB 2.0 nodes, cross-check manifest, persist immutable version
        Service->>DB: Insert next immutable model version without mutating existing ship bindings
        alt Capability, checksum, GLB or lifecycle failure
            DB-->>Service: Missing row or constraint failure
            Service-->>Client: 400, 403, 404 or 409
        else Authorized operation
            DB-->>Service: Committed version with verified assetSha256
            Service-->>API: ModelVersion
            API-->>Client: 201
        end
    end
```
