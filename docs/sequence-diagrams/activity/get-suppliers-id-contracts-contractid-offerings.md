# GET /suppliers/{id}/contracts/{contractId}/offerings

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: GET với JWT
    API->>Service: offerings
    Service->>DB: Kiểm hợp đồng thuộc nhà cung cấp và đọc phạm vi cung ứng
    alt Không hợp lệ hoặc ngoài phạm vi
        Service-->>API: Lỗi nghiệp vụ
    else Hợp lệ
        Service-->>API: Kết quả của transaction
    end
    API-->>Ops: HTTP response
```
