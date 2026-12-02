# GET /trip-planning/catalogs/sources/excursions

Requires `TRIP_READ`. The picker returns HTTP 200 with `ApiResponse.data` as a list. Missing or malformed authorization returns 401 or 403 as applicable. An invalid UUID returns 400. An inactive or unknown port returns an empty list. With an explicit destination, an active port is call context and does not need a directory mapping to that destination. With only a port filter, the list suggests destinations configured for that port.

The repository requires an ACTIVE and VERIFIED supplier. The read request returns HTTP 200 with an empty list when no definition matches.

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and method security
    participant Controller as TripCatalogController
    participant Repository as ShoreExcursionRepository and PortRepository
    participant DB as PostgreSQL
    Client->>Security: GET with optional portId, destinationId and keyword
    Security->>Controller: Verify TRIP_READ and bind UUIDs
    opt Port UUID provided
        Controller->>Repository: Verify active call port
        Repository->>DB: SELECT Port by ID
    end
    opt No destination selected
        Controller->>Repository: Read recommended port coverage
        Repository->>DB: SELECT PortDestinationAccess joined to active Port
    end
    Controller->>Repository: Read selectable definitions and references
    Repository->>DB: SELECT stop-null PLANNED, ACTIVE definitions with active destination and verified active supplier
    DB-->>Controller: Definition and coverage query results
    Controller->>Controller: Use explicit destination or mapped suggestions, and apply keyword
    Controller-->>Client: 200 ApiResponse containing list
```

`excursionId` and `sourceExcursionId` identify the same definition. Each row carries its code, name, description, meeting point, destination, supplier, price and currency. With a port filter, the port fields identify the selected call port. Otherwise they describe the definition's default port when that port is active and serves the destination. Clients should pass the stop's port UUID and chosen visit's destination UUID. The destination selects the tours and the port identifies call context, even when no directory mapping links the pair.

The management endpoint `GET /shore-excursions/definitions` requires `EXCURSION_READ` and returns `ApiResponse.data.content` plus pagination metadata. It includes catalog lifecycle states beyond the selectable subset.

The response includes `estimatedDurationMinutes` from the catalog definition for start-time previews. `destinationId` identifies the actual attraction; for Sài Gòn, the seeded tours use Dinh Độc Lập, Chợ Bến Thành and Địa đạo Củ Chi.
