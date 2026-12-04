# PUT /cruises/{cruiseId}/preparation/economics-assumption

```mermaid
sequenceDiagram
    actor User
    participant API as CruisePreparationController
    participant Service as CruisePreparationService
    participant DB as PostgreSQL
    User->>API: PUT với JWT
    API->>Service: saveForecastAssumption
    Service->>DB: Khóa chuyến và kiểm người phụ trách, trạng thái, revision
    alt Không đủ quyền hoặc revision cũ
        Service-->>API: 403 hoặc 409
    else Hợp lệ
        Service->>DB: Lưu giả định và audit trước sau trong cùng transaction
        Service-->>API: Giả định mới
    end
    API-->>User: HTTP response
```
