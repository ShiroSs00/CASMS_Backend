# GET /cruises/{cruiseId}/preparation/cost-lines

```mermaid
sequenceDiagram
    actor User
    participant API as CruisePreparationController
    participant Service as CruisePreparationService
    participant DB as PostgreSQL
    User->>API: GET với JWT
    API->>Service: costLines
    Service->>DB: Kiểm phạm vi ngân sách và đọc revision cuối của mỗi dòng
    Service-->>API: Danh sách dòng chi phí
    API-->>User: HTTP response
```
