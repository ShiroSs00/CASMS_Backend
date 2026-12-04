# PUT /cruises/{cruiseId}/preparation/cost-lines

```mermaid
sequenceDiagram
    actor User
    participant API as CruisePreparationController
    participant Service as CruisePreparationService
    participant DB as PostgreSQL
    User->>API: PUT với JWT
    API->>Service: saveCostLine
    Service->>DB: Khóa chuyến trước khi kiểm phạm vi và trạng thái
    alt Revision cũ hoặc thiếu quyền
        Service-->>API: 403 hoặc 409
    else Ghi hợp lệ
        Service->>DB: Lưu dòng mới hoặc thay revision, giữ dòng trước
        Service-->>API: Dòng vừa lưu, kể cả estimatedVnd
    end
    API-->>User: HTTP response
```
