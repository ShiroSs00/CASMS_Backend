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
        API->>Service: actor, q, status, saleState, shipId, departureFrom, departureTo, sort, page, size
        Note over Service,DB: Authorize internal roles (OPS, CM, SM, ASM, STAFF, FINANCE) with exact same role scope as GET /api/cruises
        Service->>DB: Query 1: COUNT(*) joining ship with role scope, accent-insensitive q (code/title/ship.name), status, canonical saleState
        Service->>DB: Query 2: Bounded page SELECT joining ship with canonical saleState projection (no N+1)
        alt Invalid filter, page/size or unauthorized role
            Service-->>Client: 400 or 403
        else Authorized operation
            DB-->>Service: CruiseSummaryPage (items with saleState, total, page, size)
            Service-->>API: CruiseSummaryPage
            API-->>Client: 200
        end
    end
```
