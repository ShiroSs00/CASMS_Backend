# POST /suppliers/{id}/workforce

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: POST với JWT
    API->>Service: Kiểm quyền OPS và DTO
    Service->>DB: Khóa Supplier, kiểm năng lực và chứng chỉ, ghi PENDING với mã duy nhất
    alt Không hợp lệ
        Service-->>API: Lỗi nghiệp vụ và rollback khi ghi
    else Hợp lệ
        Service-->>API: Kết quả roster
    end
    API-->>Ops: HTTP response
```
