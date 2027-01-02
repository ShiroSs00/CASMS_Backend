# POST /api/itinerary/route-network/preview

```mermaid
sequenceDiagram
    participant Client
    participant API as MaritimeRoutePreviewApi
    participant Svc as MaritimeRoutePreviewService
    participant Engine as MaritimeRouteNetworkEngine
    participant DB as PostgreSQL (casms_core)

    Client->>API: POST /api/itinerary/route-network/preview
    API->>Svc: previewRouteNetwork(actor, request)
    Svc->>DB: SELECT origin/dest ports, ship speed, confirmed route_leg_version
    Svc->>Engine: straightLineLowerBoundNm + computeTravelTime + classifyLegacySourceReference
    Engine-->>Svc: RouteNetworkPreviewResponse (read-only, eligibleForAutoConfirmation=false)
    Svc-->>API: 200 OK
    API-->>Client: JSON preview with provenanceQuality & advisories
```
