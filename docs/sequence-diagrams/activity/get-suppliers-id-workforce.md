# GET /suppliers/{id}/workforce

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: GET với JWT
    API->>Service: Kiểm quyền OPS và DTO
    Service->>DB: Xác thực nhà cung cấp và lọc roster theo trạng thái
    alt Không hợp lệ
        Service-->>API: Lỗi nghiệp vụ và rollback khi ghi
    else Hợp lệ
        Service-->>API: Kết quả roster
    end
    API-->>Ops: HTTP response
```
