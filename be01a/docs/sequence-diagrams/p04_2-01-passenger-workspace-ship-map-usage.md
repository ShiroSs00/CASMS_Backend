# P04.2-01 — Passenger Home, Scoped Trip Detail, Ship Map, Passenger-Safe 3D Asset & Activation Resend

```mermaid
sequenceDiagram
    actor Pax as Passenger (Mobile App)
    participant Auth as PassengerIdentityApi
    participant Ws as PassengerWorkspaceApi
    participant Svc as PassengerWorkspaceService
    participant DB as PostgreSQL (casms_core V34)

    Pax->>Auth: POST /api/auth/activate-passenger/resend
    Auth-->>Pax: 200 GenericRecoveryResponse (throttled, zero enumeration)

    Pax->>Ws: GET /api/passenger/me/home
    Ws->>Svc: home(actor)
    Svc->>DB: Load profile + IN_PROGRESS currentTrip + nearest APPROVED trip + counts
    Svc-->>Pax: 200 PassengerHomeView

    Pax->>Ws: GET /api/passenger/me/trips/{bookingId}
    Ws->>Svc: tripDetail(actor, bookingId)
    Svc->>DB: Authorize ACTIVE link or booker -> itinerary + V32 entitlements + menus + companions + non-reversed usage/attendance
    Svc-->>Pax: 200 PersonalTripDetailView (zero booker payment for non-booker, zero other PII)

    Pax->>Ws: GET /api/passenger/me/trips/{bookingId}/ship-map
    Ws->>Svc: shipMap(actor, bookingId)
    Svc->>DB: Read pinned cruise.model_version_id decks/areas + own cabin marker + V34 frozen service locations + shore activities
    Svc-->>Pax: 200 ShipMapView

    Pax->>Ws: GET /api/passenger/me/trips/{bookingId}/ship-map/asset
    Ws->>Svc: shipMapAsset(actor, bookingId)
    Svc->>DB: Verify passenger_safe = true on ship_model_version_asset
    Svc-->>Pax: 200 model/gltf-binary (ETag, SHA-256, private cache) OR 409/404 if pending/absent
```
