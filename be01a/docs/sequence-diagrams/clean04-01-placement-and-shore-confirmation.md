# CLEAN-04 — Offering Placement Lifecycle, SHIP_INCLUDED Detail & Trip-Specific Shore Confirmation

## Endpoints Covered (7 Operations)
- `GET /api/internal/ship-activities/{id}`
- `GET /api/ships/{id}/offering-placements/{placementId}`
- `PATCH /api/ships/{id}/offering-placements/{placementId}`
- `POST /api/ships/{id}/offering-placements/{placementId}/retire`
- `DELETE /api/ships/{id}/offering-placements/{placementId}`
- `GET /api/cruises/{id}/shore-confirmations`
- `POST /api/cruises/{id}/shore-confirmations`

```mermaid
sequenceDiagram
    participant ASM as Activity Service Manager
    participant SUP as Supplier
    participant API as Clean Core BE01A
    participant DB as PostgreSQL 17 (V29)

    ASM->>API: GET /api/internal/ship-activities/{id}
    API->>DB: SELECT offering WHERE source_type='SHIP_INCLUDED'
    API-->>ASM: 200 Ship Activity Detail

    ASM->>API: GET /api/ships/{id}/offering-placements/{placementId}
    API->>DB: SELECT placement + affectedCruiseIds + affectedWindowCount + affectedPosCount
    API-->>ASM: 200 PlacementDetail

    ASM->>API: PATCH /api/ships/{id}/offering-placements/{placementId}
    API->>DB: Check revision & no APPROVED/IN_PROGRESS cruise -> UPDATE operating_conditions
    API-->>ASM: 200 PlacementDetail

    ASM->>API: POST /api/ships/{id}/offering-placements/{placementId}/retire
    API->>DB: Check no APPROVED/IN_PROGRESS cruise -> SET status='RETIRED'
    API-->>ASM: 200 PlacementDetail (RETIRED)

    ASM->>API: DELETE /api/ships/{id}/offering-placements/{placementId}
    API->>DB: Verify 0 cruise_offering & 0 active pos_placement -> DELETE
    API-->>ASM: 204 No Content

    SUP->>API: POST /api/cruises/{id}/shore-confirmations
    API->>DB: INSERT shore_trip_confirmation (cruise_id, cruise_port_id, offering_id, interval, cap)
    API-->>SUP: 201 ShoreTripConfirmationView

    ASM->>API: GET /api/cruises/{id}/shore-confirmations
    API->>DB: SELECT shore_trip_confirmation WHERE cruise_id=?
    API-->>ASM: 200 List<ShoreTripConfirmationView>
```
