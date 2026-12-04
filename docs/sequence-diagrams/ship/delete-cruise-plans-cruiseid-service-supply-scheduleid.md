# DELETE /cruise-plans/{cruiseId}/service-supply/{scheduleId}

```mermaid
sequenceDiagram
    actor Staff
    participant API as CruiseServiceSupplyController
    participant Service as CruiseServiceSupply
    participant DB as PostgreSQL
    Staff->>API: DELETE với JWT
    API->>Service: cancel
    Service->>DB: Khóa chuyến, kiểm giai đoạn và chuyển lựa chọn DRAFT sang CANCELLED
    alt Không hợp lệ
        Service-->>API: Lỗi và rollback nếu ghi
    else Hợp lệ
        Service-->>API: Snapshot hoặc xác nhận hủy
    end
    API-->>Staff: HTTP response
```
