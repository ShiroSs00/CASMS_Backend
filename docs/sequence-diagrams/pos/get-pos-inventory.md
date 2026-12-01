# GET /pos/inventory

```mermaid
sequenceDiagram
    actor Client as POS Manager
    participant Auth as Spring Security / method security
    participant API as PosInventoryController
    participant Service as PosInventoryService
    participant JDBC as JdbcTemplate
    participant DB as PostgreSQL
    Client->>Auth: GET /pos/inventory?page=0&size=20
    alt Inactive principal, missing POS_MANAGE or invalid identity
        Auth-->>Client: 401 / 403; inventory service is not invoked
    else Enabled principal with POS_MANAGE
        Auth->>API: Validate page >= 0 and size 1..100
        API->>Service: list(page, size)
        Service->>JDBC: Read-only transaction; bind limit and offset
        JDBC->>DB: SELECT inventory and optional service category
        Note over DB: V11/V161 remove unused synthetic seed rows before inventory reads
        DB-->>JDBC: Ordered inventory rows
        JDBC-->>Service: Map non-secret inventory fields
        Note over Service,DB: No terminal is created, assigned, enabled or given credentials by this route.
        Service-->>API: Page entries, including status and nullable terminal ID
        API-->>Client: 200 ApiResponse<List<InventoryItem>>
    end
```

`READY_UNASSIGNED` is inventory only. A separate approved POS provisioning flow must validate the ship, published physical area, account, permissions and credentials before creating or enabling a terminal.
