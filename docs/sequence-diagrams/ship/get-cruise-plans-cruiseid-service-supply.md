# GET /cruise-plans/{cruiseId}/service-supply

```mermaid
sequenceDiagram
    actor Staff
    participant API as CruiseServiceSupplyController
    participant Service as CruiseServiceSupply
    participant DB as PostgreSQL
    Staff->>API: GET với JWT
    API->>Service: list
    Service->>DB: Kiểm phạm vi rồi đọc snapshot theo chuyến
    alt Không hợp lệ
        Service-->>API: Lỗi và rollback nếu ghi
    else Hợp lệ
        Service-->>API: Snapshot hoặc xác nhận hủy
    end
    API-->>Staff: HTTP response
```

Projection nguồn cung dịch vụ và chương trình loại dòng đội nhân sự. Đội nhân sự có contract riêng theo quyền CRM của chuyến.
