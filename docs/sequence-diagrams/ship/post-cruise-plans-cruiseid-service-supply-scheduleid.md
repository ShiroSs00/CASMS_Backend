# POST /cruise-plans/{cruiseId}/service-supply/{scheduleId}

```mermaid
sequenceDiagram
    actor Staff
    participant API as CruiseServiceSupplyController
    participant Service as CruiseServiceSupply
    participant DB as PostgreSQL
    Staff->>API: POST với JWT
    API->>Service: select
    Service->>DB: Khóa chuyến, kiểm lịch, hợp đồng, giới hạn và station rồi lưu lựa chọn DRAFT
    alt Không hợp lệ
        Service-->>API: Lỗi và rollback nếu ghi
    else Hợp lệ
        Service-->>API: Snapshot hoặc xác nhận hủy
    end
    API-->>Staff: HTTP response
```
