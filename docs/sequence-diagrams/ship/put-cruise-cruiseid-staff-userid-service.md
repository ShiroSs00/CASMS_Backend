# PUT /cruise/{cruiseId}/staff/{userId}/service

```mermaid
sequenceDiagram
    actor Client
    participant Auth as Spring Security
    participant Controller as CruiseStaffWorkController
    participant Service as CruiseStaffWorkService
    participant Repository as JdbcTemplate
    participant DB as PostgreSQL
    Client->>Auth: PUT /cruise/{cruiseId}/staff/{userId}/service
    alt Unauthorized
        Auth-->>Client: 401 or 403
    else CRUISE_STAFF_ASSIGN
        Auth->>Controller: Authorized request
        Controller->>Service: assignService in transaction
        Service->>Repository: Validate service on ship and check overlap before ending previous service and writing new duty
        Repository->>DB: Execute bound SQL
        DB-->>Service: Result or constraint violation
        Service-->>Controller: Return or map business error
        Controller-->>Client: 204; 422 service unavailable; 409 overlap or invalid staff
    end
```

See the [shared work scheduling flow](../ITINERARY-PROGRAM-FLOWS.md#dịch-vụ-và-ca-hoạt-động).

## HR assignment lifecycle

The target user lock excludes Admin accounts. Existing service, qualification and overlap rules continue to apply. See [assignment lifecycle](../ITINERARY-PROGRAM-FLOWS.md#một-chuyến-đang-hiệu-lực-cho-mỗi-nhân-viên).

## Bàn giao trực tiếp theo vai trò

Khi khóa chuyến và nhân viên, từ chối STAFF_VOYAGE_SERVICE_CONFLICT nếu nhân viên đang có nhiệm vụ dịch vụ khác trên cùng chuyến. Cùng dịch vụ vẫn giữ hành vi lặp lại an toàn. Kiểm tra xung đột thời gian với hoạt động vẫn áp dụng.

[Sơ đồ bàn giao](../SHIP-STAFFING-HANDOFF.md).
