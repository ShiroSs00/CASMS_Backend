# GET /cruises/{cruiseId}/preparation/economics-forecast

```mermaid
sequenceDiagram
    actor Client
    participant API as CruisePreparationController
    participant Service as CruisePreparationService
    participant DB as PostgreSQL
    Client->>API: GET với JWT
    API->>Service: economicsForecast trong transaction chỉ đọc
    Service->>DB: Kiểm tra quyền đọc ngân sách theo chuyến
    alt Sai phạm vi
        Service-->>API: 403
    else Được xem
        Service->>DB: Đọc giả định và revision mới nhất của từng dòng chi phí
        Service-->>API: INCOMPLETE, COMPLETE hoặc NO_FINITE_BREAK_EVEN
    end
    API-->>Client: Phản hồi HTTP
```
