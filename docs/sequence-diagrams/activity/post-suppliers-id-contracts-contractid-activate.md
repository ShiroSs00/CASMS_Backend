# POST /suppliers/{id}/contracts/{contractId}/activate

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: POST với JWT
    API->>Service: activateContract với DTO đã kiểm tra
    Service->>DB: Khóa nhà cung cấp và hợp đồng trong transaction
    Service->>DB: Kiểm chứng từ, nhà cung cấp, năng lực, offering và trùng hiệu lực rồi kích hoạt
    alt Không hợp lệ
        Service-->>API: 404, 409 hoặc 422 và rollback
    else Hợp lệ
        Service-->>API: Phiên bản hợp đồng vừa lưu
    end
    API-->>Ops: HTTP response
```
