# Shore excursion catalog and scheduling

[Source picker and response contract](trip/get-trip-planning-catalogs-sources-excursions.md)

An active call port sets timing, return deadlines and the occurrence port. A transfer to an active destination can be planned on that call regardless of directory mapping. The selected destination must be explicitly planned on that exact call. Directory mappings remain port-only catalogue suggestions.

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
    Repository->>DB: Check revision, active call port, planned destination and source status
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

## Schedule a tour in a trip template

```mermaid
sequenceDiagram
    actor Planner
    participant Security as JWT and method security
    participant Controller as TripScheduleVersionController
    participant Service as TripScheduleVersionService
    participant Repository as JPA repositories
    participant DB as PostgreSQL
    Planner->>Security: PUT draft content with source ID, call and start time
    Security->>Controller: Check trip ownership, CRUISE_MANAGER and TRIP_PLAN_WRITE
    Controller->>Service: Save with expected revision
    Service->>Repository: Load draft, catalog source and call destination references
    Repository->>DB: Read version, source, active call port and planned visit
    Service->>Service: Resolve source defaults and derive omitted end from duration
    alt Ineligible source, invalid revision or interval outside call
        Service-->>Planner: Business error and rollback
    else Eligible draft and time
        Service->>Repository: Persist resolved trip entry and revision
        Repository->>DB: Write draft aggregate
        Controller-->>Planner: 200 with resolved entry
    end
```
