# GET /trip-planning/catalogs/sources/excursions

Requires `TRIP_READ`. The picker returns HTTP 200 with `ApiResponse.data` as a list. Missing or malformed authorization returns 401 or 403 as applicable. An invalid UUID returns 400. A non-serving, inactive or unknown port returns an empty list.

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and method security
    participant Controller as TripCatalogController
    participant Repository as ShoreExcursionRepository and PortRepository
    participant DB as PostgreSQL
    Client->>Security: GET with optional portId, destinationId and keyword
    Security->>Controller: Verify TRIP_READ and bind UUIDs
    Controller->>Repository: Read active port coverage for the supplied filters
    Repository->>DB: SELECT PortDestinationAccess joined to active Port
    Controller->>Repository: Read selectable definitions and references
    Repository->>DB: SELECT stop-null PLANNED, ACTIVE definitions with active destination and verified active supplier
    DB-->>Controller: Definition and coverage query results
    Controller->>Controller: Require mapped destination and apply keyword
    Controller-->>Client: 200 ApiResponse containing list
```

`excursionId` and `sourceExcursionId` identify the same definition. Each row carries its code, name, description, meeting point, destination, supplier, price and currency. With a port filter, the port fields identify the selected port. Otherwise they describe the definition's default port when that port is active and serves the destination. A destination can be served by several ports. Clients should pass the stop's port UUID and the chosen visit's destination UUID when offering tours for a specific call.

The management endpoint `GET /shore-excursions/definitions` requires `EXCURSION_READ` and returns `ApiResponse.data.content` plus pagination metadata. It includes catalog lifecycle states beyond the selectable subset.

The response includes `estimatedDurationMinutes` from the catalog definition for start-time previews. `destinationId` identifies the actual attraction; for Sài Gòn, the seeded tours use Dinh Độc Lập, Chợ Bến Thành and Địa đạo Củ Chi.
