# P03: Cruise Planning Studio Completion (CF-09, Mandatory Template, Program/Package/Cost CRUD & Review History)

```mermaid
sequenceDiagram
    actor CRUISE_MANAGER
    actor ASM
    actor OPS
    participant ItineraryApi
    participant CruiseApi
    participant PostgreSQL

    CRUISE_MANAGER->>ItineraryApi: GET /api/cruise-templates/{id}
    CRUISE_MANAGER->>ItineraryApi: GET /api/cruise-templates/{id}/versions
    CRUISE_MANAGER->>ItineraryApi: GET /api/cruise-templates/{id}/versions/{versionId}
    ItineraryApi-->>CRUISE_MANAGER: 200 Template + TemplateVersionView

    CRUISE_MANAGER->>CruiseApi: POST /api/cruises (mandatory templateId + templateVersionId)
    CruiseApi->>PostgreSQL: atomic cruise + itinerary + cabins + regulations + owner
    CruiseApi-->>CRUISE_MANAGER: 201 CruiseDetail

    ASM->>CruiseApi: GET /api/cruises/{id}/offerings
    ASM->>CruiseApi: GET /api/cruises/{id}/offerings/{offeringId}
    ASM->>CruiseApi: PATCH /api/cruises/{id}/offerings/{offeringId}
    ASM->>CruiseApi: DELETE /api/cruises/{id}/offerings/{offeringId}
    ASM->>CruiseApi: GET /api/cruises/{id}/windows
    ASM->>CruiseApi: PATCH /api/cruises/{id}/windows/{windowId}
    ASM->>CruiseApi: DELETE /api/cruises/{id}/windows/{windowId}
    ASM->>ItineraryApi: GET /api/offerings/{offeringId}/shore-terms
    ASM->>CruiseApi: GET /api/cruises/{id}/packages
    ASM->>CruiseApi: GET /api/cruises/{id}/packages/{packageId}
    ASM->>CruiseApi: PATCH /api/cruises/{id}/packages/{packageId}
    ASM->>CruiseApi: DELETE /api/cruises/{id}/packages/{packageId}
    CruiseApi->>PostgreSQL: CF-09 coverage + sweep-line shared area + repricing
    CruiseApi-->>ASM: 200/204

    CRUISE_MANAGER->>CruiseApi: GET /api/cruises/{id}/costs
    CRUISE_MANAGER->>CruiseApi: GET /api/cruises/{id}/costs/{costId}
    CRUISE_MANAGER->>CruiseApi: PATCH /api/cruises/{id}/costs/{costId}
    CRUISE_MANAGER->>CruiseApi: DELETE /api/cruises/{id}/costs/{costId}
    CruiseApi-->>CRUISE_MANAGER: 200/204 (MANUAL only; 409 derived)

    CRUISE_MANAGER->>CruiseApi: POST /api/cruises/{id}/submit
    CruiseApi->>PostgreSQL: insert cruise_review_event (SUBMITTED)
    OPS->>CruiseApi: POST /api/cruises/{id}/reject (reason required)
    CruiseApi->>PostgreSQL: insert cruise_review_event (RETURNED + reason)
    CRUISE_MANAGER->>CruiseApi: GET /api/cruises/{id}/review-history
    CruiseApi-->>CRUISE_MANAGER: 200 List<CruiseReviewEventView>
```
