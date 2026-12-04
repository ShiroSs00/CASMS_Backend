# POST /servicepackage/cruises/{cruiseId}/schedules/{scheduleId}/requests/{requestId}/no-show

```mermaid
sequenceDiagram
    actor Client
    participant Security as Spring Security
    participant Controller as ServiceRosterController
    participant Service as ServiceRosterService
    participant DB as PostgreSQL
    Client->>Security: POST roster
    Security->>Controller: ADMIN, OPERATIONS_MANAGER hoặc ONBOARD_STAFF và SERVICE_REQUEST_EXECUTE
    Controller->>Service: noShow
    Service->>DB: Kiểm scope và đọc hoặc cập nhật yêu cầu
    Service-->>Client: ApiResponse hoặc domain error
```

Kiểm scope chuyến, lượt và yêu cầu. Service kiểm điều kiện NO_SHOW và lưu trạng thái trong transaction. Lỗi domain trả theo status và code hiện hành.
