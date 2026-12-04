# PUT /suppliers/{id}/workforce/{memberId}

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: PUT với JWT
    API->>Service: Kiểm quyền OPS và DTO
    Service->>DB: Khóa Supplier, đối chiếu memberId và revision, kiểm điều kiện rồi cập nhật
    alt Không hợp lệ
        Service-->>API: Lỗi nghiệp vụ và rollback khi ghi
    else Hợp lệ
        Service-->>API: Kết quả roster
    end
    API-->>Ops: HTTP response
```
