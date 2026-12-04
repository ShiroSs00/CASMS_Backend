# GET /cruise-plans/{cruiseId}/service-supply/{scheduleId}/options

```mermaid
sequenceDiagram
    actor ASM
    participant API as CruiseServiceSupplyController
    participant Service as CruiseServiceSupply
    participant DB as PostgreSQL
    ASM->>API: GET với JWT
    API->>Service: options
    Service->>DB: Kiểm ASM đang xử lý chuyến
    Service->>DB: Lọc hợp đồng theo lịch và kiểm station theo tàu
    Service-->>API: Các offering và selectable
    API-->>ASM: HTTP response
```
