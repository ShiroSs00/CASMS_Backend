# GET /api/itinerary/route-network/provenance-audit

```mermaid
sequenceDiagram
    participant Client
    participant API as MaritimeRoutePreviewApi
    participant Svc as MaritimeRoutePreviewService
    participant DB as PostgreSQL (casms_core)

    Client->>API: GET /api/itinerary/route-network/provenance-audit
    API->>Svc: auditLegacyRouteProvenance(actor)
    Svc->>DB: SELECT route_leg_version JOIN port (read-only)
    Svc-->>API: LegacyRouteProvenanceAuditResponse (countsBySourceQuality + items)
    API-->>Client: 200 OK
```
