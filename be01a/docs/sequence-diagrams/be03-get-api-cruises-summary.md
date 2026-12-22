# GET /api/cruises/summary

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and current account
    participant API as CruiseApi
    participant Service as CruisePlanningService.listCruiseSummaries
    participant DB as PostgreSQL casms_core
    Client->>Security: GET /api/cruises/summary
    alt Invalid or stale session
        Security-->>Client: 401
    else Valid session
        Security->>API: Invoke listCruiseSummaries
        API->>Service: actor, q, status, shipId, departureFrom, departureTo, sort, page, size
        Note over Service,DB: Authorize internal roles (OPS, CM, SM, ASM, STAFF, FINANCE) with exact same role scope as GET /api/cruises
        Service->>DB: Query 1: COUNT(*) with role scope and validated filters (accent-insensitive q)
        Service->>DB: Query 2: Bounded page SELECT joining ship, cruise_manager, stop/offering/team counts
        alt Invalid filter, page/size or unauthorized role
            Service-->>Client: 400 or 403
        else Authorized operation
            DB-->>Service: CruiseSummaryPage (items, total, page, size, totalPages)
            Service-->>API: CruiseSummaryPage
            API-->>Client: 200
        end
    end
```
