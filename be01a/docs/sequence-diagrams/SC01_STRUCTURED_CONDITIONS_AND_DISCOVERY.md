# SC-01 Structured Operational Conditions & Scoped Discovery

## GET /api/supplier/me/shore-confirmation-cruises
```mermaid
sequenceDiagram
    participant Supplier
    participant ItineraryApi
    participant ItineraryService
    participant PostgreSQL
    Supplier->>ItineraryApi: GET /api/supplier/me/shore-confirmation-cruises
    ItineraryApi->>ItineraryService: listSupplierScopedCruises(actor, status, q, page, size)
    ItineraryService->>PostgreSQL: Query cruises with verified supplier supply context
    PostgreSQL-->>ItineraryService: Scoped cruises, stops, own offerings, confirmations
    ItineraryService-->>Supplier: 200 SupplierScopedCruiseDiscoveryPage
```

## GET /api/cruises/{id}/stops/{stopId}/shore-confirmation-candidates
```mermaid
sequenceDiagram
    participant ASM
    participant ItineraryApi
    participant ItineraryService
    participant PostgreSQL
    ASM->>ItineraryApi: GET /api/cruises/{id}/stops/{stopId}/shore-confirmation-candidates
    ItineraryApi->>ItineraryService: listShoreConfirmationCandidates(actor, cruiseId, stopId)
    ItineraryService->>PostgreSQL: Verify cruise assignment & load port shore offerings
    PostgreSQL-->>ItineraryService: Candidate offerings with confirmationRequired flag
    ItineraryService-->>ASM: 200 List<ShoreConfirmationCandidateView>
```

## GET /api/admin/suppliers/lookup
```mermaid
sequenceDiagram
    participant Admin
    participant RbacAdminApi
    participant AccountService
    participant PostgreSQL
    Admin->>RbacAdminApi: GET /api/admin/suppliers/lookup
    RbacAdminApi->>AccountService: lookupSuppliersForAdmin(actor, q, status, kind, page, size)
    AccountService->>PostgreSQL: Select minimal supplier id, name, kind, status
    PostgreSQL-->>AccountService: Minimal IAM supplier projection
    AccountService-->>Admin: 200 SupplierLookupPage
```

## GET /api/ships/{id}/model-cabin-candidates
```mermaid
sequenceDiagram
    participant ShipManager
    participant FleetApi
    participant FleetShips
    participant PostgreSQL
    ShipManager->>FleetApi: GET /api/ships/{id}/model-cabin-candidates
    FleetApi->>FleetShips: modelCabinCandidates(actor, shipId)
    FleetShips->>PostgreSQL: Left join ship_model_cabin with ship_cabin bindings
    PostgreSQL-->>FleetShips: ModelCabinCandidate list
    FleetShips-->>ShipManager: 200 List<ModelCabinCandidate>
```

## GET /api/pos-device-types
```mermaid
sequenceDiagram
    participant Manager
    participant FleetApi
    participant FleetDevices
    Manager->>FleetApi: GET /api/pos-device-types
    FleetApi->>FleetDevices: deviceTypeReferences(actor)
    FleetDevices-->>Manager: 200 List<DeviceTypeReference>
```

## SC-BE07 Maritime Route Distance & Travel-Time Estimation
- POST /api/route-legs/estimate

## SC-BE08 Weather Forecast Monitoring, Official Bulletins, OPS Alerts & Reschedule Preview
- POST /api/ops/weather-monitoring/run
- GET /api/ops/weather-bulletins
- POST /api/ops/weather-bulletins
- POST /api/ops/weather-bulletins/{id}/retract
- GET /api/ops/weather-alerts
- POST /api/ops/weather-alerts/{id}/acknowledge
- POST /api/cruises/{id}/weather-reschedule-preview
- \GET /api/ops/weather-alerts/{id}/history\n- \POST /api/ops/weather-alerts/{id}/review\n

## SC01-F — Cruise Manager Planning ETA & Staff Manager Port Operations (V42)
- `PATCH /api/ships/{id}/planning-speed`
- `POST /api/itinerary/legs/preview`
- `GET /api/cruises/{id}/operational-timeline`
- `POST /api/cruises/{id}/timing-incidents`
- `PATCH /api/cruises/{id}/timing-incidents/{incidentId}`
- `POST /api/cruises/{id}/operational-estimates/preview`
- `POST /api/cruises/{id}/operational-estimates`
