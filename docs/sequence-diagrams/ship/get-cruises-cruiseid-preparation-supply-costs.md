# GET /cruises/{cruiseId}/preparation/supply-costs

```mermaid
sequenceDiagram
    actor Staff
    participant API as CruisePreparationController
    participant Service as CruisePreparationService
    participant DB as PostgreSQL
    Staff->>API: GET với JWT
    API->>Service: supplyCosts
    Service->>DB: Kiểm phạm vi của ngân sách
    Service->>DB: Cộng lượng nhân giá vốn snapshot theo tiền tệ và thành phần, bỏ bản đã hủy
    Service-->>API: Tổng và số dòng còn thiếu căn cứ
    API-->>Staff: HTTP response
```
