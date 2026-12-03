# POST /servicepackage/requests/{id}/reschedule

```mermaid
sequenceDiagram
    participant Guest as Hành khách
    participant Security
    participant Controller as ServicepackageController
    participant Service as ServiceRequestService
    participant Repository
    participant DB as PostgreSQL
    Guest->>Security: POST /api/servicepackage/requests/{id}/reschedule
    Security->>Controller: JWT + SERVICE_REQUEST_CREATE
    Controller->>Service: reschedule(requestId, actorId, expectedScheduleId, scheduleId, quantity, key)
    Service->>Repository: Khóa ServiceRequest, kiểm chủ yêu cầu
    Repository->>DB: SELECT FOR UPDATE
    Service->>Repository: Claim IdempotencyRecord theo actor, operation, key
    Repository->>DB: INSERT ON CONFLICT DO NOTHING
    alt Key đã dùng
        Service->>Repository: Đọc hash đã ghi
        alt Payload khớp
            Service-->>Controller: Kết quả lần đầu
        else Payload khác
            Service-->>Controller: 409 IDEMPOTENCY_CONFLICT
        end
    else Claim mới
        Service->>Repository: Khóa Service, rồi khóa lượt hiện tại và lượt đích theo UUID
        Repository->>DB: Kiểm booking, scope, phase, cửa sổ, quota, entitlement và tổng chỗ đang giữ
        alt Yêu cầu chưa đủ điều kiện, stale hoặc hết chỗ
            Service-->>Controller: 403, 404, 409 hoặc 422, rollback gồm cả key
        else Hợp lệ
            Service->>Repository: Đổi lịch và số lượng trên ServiceRequest
            Repository->>DB: Commit thay đổi và key
            Service-->>Controller: requestId, scheduleId, quantity
        end
    end
    Controller-->>Guest: HTTP / ApiResponse
```

Xem [contract đổi lượt và xử lý retry](../FIXED-SERVICE-RESERVATION-SLOTS.md#đổi-lượt-hoặc-số-lượng-của-yêu-cầu-đang-chờ). JWT hoặc validation không hợp lệ trả 401/403 hoặc 400 trước transaction.
