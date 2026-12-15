# GET /api/ship-models/{id}/versions/{versionId}/asset

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and current account
    participant API as FleetApi
    participant Service as models.versionAsset
    participant DB as PostgreSQL casms_core
    Client->>Security: GET /api/ship-models/{id}/versions/{versionId}/asset
    alt Invalid or stale session
        Security-->>Client: 401
    else Valid session
        Security->>API: Invoke modelVersionAsset
        API->>Service: Model id, version id and authenticated actor
        Note over Service,DB: Revision-scoped authorization; SHIP_MANAGER restricted to currently assigned pinned revision
        Service->>DB: Fetch immutable GLB binary blob by model_version_id
        alt Unauthorized, cross-model or metadata-only version
            DB-->>Service: Forbidden or missing binary asset
            Service-->>Client: 403 or 404
        else Verified binary asset found
            DB-->>Service: model/gltf-binary bytes, byte_length and sha256 ETag
            Service-->>API: BinaryAsset
            API-->>Client: 200
        end
    end
```
