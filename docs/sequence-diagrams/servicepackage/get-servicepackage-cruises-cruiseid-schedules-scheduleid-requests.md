# GET /servicepackage/cruises/{cruiseId}/schedules/{scheduleId}/requests

```mermaid
sequenceDiagram
    actor Client
    participant Security as Spring Security
    participant Controller as ServiceRosterController
    participant Service as ServiceRosterService
    participant DB as PostgreSQL
    Client->>Security: GET roster
    Security->>Controller: ADMIN, OPERATIONS_MANAGER hoặc ONBOARD_STAFF và SERVICE_REQUEST_READ
    Controller->>Service: list
    Service->>DB: Kiểm scope và đọc hoặc cập nhật yêu cầu
    Service-->>Client: ApiResponse hoặc domain error
```

Kiểm scope chuyến và schedule. Đọc danh sách có phân trang qua repository trong transaction chỉ đọc.
