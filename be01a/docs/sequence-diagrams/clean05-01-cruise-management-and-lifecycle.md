# CLEAN-05 — Cruise Management, Precondition Integrity & Lifecycle Flows

```mermaid
sequenceDiagram
    actor CM as Cruise Manager
    actor ASM as Activity & Service Manager
    actor SUP as Supplier
    actor OPS as Operations Manager
    participant API as CruiseApi / ItineraryApi / ReportingApi
    participant SVC as CruisePlanningService / ItineraryService
    participant DB as PostgreSQL (casms_core V30)

    Note over CM,DB: 1. Template Lifecycle & Draft Metadata Update (Mandatory If-Match)
    CM->>API: PATCH /api/cruise-templates/{id} (revision)
    API->>SVC: updateTemplate()
    SVC->>DB: UPDATE cruise_template WHERE revision = ?
    CM->>API: POST /api/cruise-templates/{id}/retire
    CM->>API: POST /api/cruise-templates/{id}/versions/{versionId}/retire
    CM->>API: PATCH /api/cruises/{id} (If-Match: "<rev>")
    API->>SVC: patchCruiseDraft()
    SVC->>DB: SELECT cruise FOR UPDATE + verify If-Match -> UPDATE metadata
    API-->>CM: 200 OK (X-Cruise-Revision, ETag)

    Note over CM,DB: 2. Ship Replacement Preview/Commit & Cabin Reconcile
    CM->>API: POST /api/cruises/{id}/ship-replacement/preview
    API-->>CM: 200 OK (impact analysis, no revision bump)
    CM->>API: POST /api/cruises/{id}/ship-replacement (If-Match: "<rev>")
    API->>SVC: replaceShip()
    SVC->>DB: Rebuild cruise_cabin + drop orphaned prices + sync ship_inspection
    CM->>API: POST /api/cruises/{id}/cabins/reconcile (If-Match: "<rev>")
    API-->>CM: 200 OK (CabinReconcileResult + X-Cruise-Revision)

    Note over CM,DB: 3. Pricing, Rental Teams & Cruise Regulations
    CM->>API: DELETE /api/cruises/{id}/cabin-prices/{cabinTypeId} (If-Match)
    API-->>CM: 204 No Content (X-Cruise-Revision, ETag)
    CM->>API: DELETE /api/cruises/{id}/teams/{teamRole} (If-Match)
    SVC->>DB: DELETE cruise_team + derived TEAM:* cruise_cost
    API-->>CM: 204 No Content (X-Cruise-Revision, ETag)
    CM->>API: GET /api/cruises/{id}/regulations

    Note over SUP,DB: 4. Unified Shore Confirmation & Revocation (F03-F05)
    SUP->>API: POST /api/cruises/{id}/shore-confirmations
    SVC->>DB: Lock cruise FOR UPDATE + validate DRAFT/stop/port/rate/capacity -> INSERT
    SUP->>API: POST /api/cruises/{id}/shore-confirmations/{confirmationId}/revoke
    SVC->>DB: Mark REVOKED + verify no window loses sole availability support

    Note over OPS,DB: 5. Enriched Dashboards
    CM->>API: GET /api/dashboards/cruise-manager
    OPS->>API: GET /api/dashboards/operations?status=&shipId=&blockerCategory=
```
