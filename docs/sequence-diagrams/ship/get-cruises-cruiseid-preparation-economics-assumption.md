# GET /cruises/{cruiseId}/preparation/economics-assumption

```mermaid
sequenceDiagram
    actor User
    participant API as CruisePreparationController
    participant Service as CruisePreparationService
    participant DB as PostgreSQL
    User->>API: GET với JWT
    API->>Service: forecastAssumption
    Service->>DB: Kiểm phạm vi đọc ngân sách và đọc giả định
    Service-->>API: Giả định hoặc revision 0 nếu chưa có
    API-->>User: HTTP response
```
