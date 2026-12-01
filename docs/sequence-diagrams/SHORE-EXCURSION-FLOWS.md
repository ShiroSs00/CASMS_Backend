# Shore excursion catalog and scheduling

[Source picker and response contract](trip/get-trip-planning-catalogs-sources-excursions.md)

```mermaid
sequenceDiagram
    actor Planner
    participant Security
    participant Controller as ItineraryProgramController
    participant Service as ItineraryProgramService
    participant Repository as ShoreExcursionRepository and JDBC
    participant DB as PostgreSQL
    Planner->>Security: Assign definition and stop with If-Match
    Security->>Controller: Require CRUISE_MANAGER and CRUISE_UPDATE_DRAFT
    Controller->>Service: Assign in one transaction
    Service->>Repository: Lock cruise, draft itinerary, stop and eligible source
    Repository->>DB: Check revision, mapped port, planned destination and source status
    alt Invalid scope, source, destination or duration
        Service-->>Planner: Business error and rollback
    else Valid
        Service->>Repository: Insert DRAFT snapshot and increment revision
        Repository->>DB: Write occurrence with its source link and empty schedule
        Controller-->>Planner: 201 with occurrence and new revision
    end
    Planner->>Controller: Schedule occurrence with If-Match
    Controller->>Service: Validate persisted duration, call window and currency
    Service->>Repository: Update occurrence and revision in one transaction
    Controller-->>Planner: 200 with revision
```

The snapshot contains source ID, name, description, destination, call port, supplier, estimate, meeting point, participant bounds, staffing count, price, currency and notes. The same definition can produce independent occurrences across cruises. Editing an occurrence writes its own fields.

Direct [creation from definition](activity/post-shore-excursions-from-definition.md) and [operational materialization](ship/post-cruise-cruiseid-sync-operational-programs.md) use the shared eligible-definition check. Direct creation takes explicit time fields and validates the current stop. Cruise creation materializes times from the published trip schedule. [Trip version validation](trip/post-trip-schedule-versions-versionid-validate.md) checks the trip entry's source, stop, destination and supplier before operational materialization.
