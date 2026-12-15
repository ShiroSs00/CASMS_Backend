# POST /api/ship-models/import-bundle

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and current account
    participant API as FleetApi
    participant Service as models.provisionFromBundle
    participant DB as PostgreSQL casms_core
    Client->>Security: POST /api/ship-models/import-bundle
    alt Invalid or stale session
        Security-->>Client: 401
    else Valid session
        Security->>API: Invoke importModelBundle
        API->>Service: Multipart ZIP/GLB bundle and authenticated actor
        Note over Service,DB: Compute binary SHA-256, parse GLB 2.0 nodes, cross-check manifest, persist in one transaction
        Service->>DB: Provision ship model and immutable version 1
        alt Capability, checksum, GLB or manifest validation failure
            DB-->>Service: Missing row or constraint failure
            Service-->>Client: 400, 403 or 409
        else Authorized operation
            DB-->>Service: Committed model and version with verified assetSha256
            Service-->>API: Model
            API-->>Client: 201
        end
    end
```
