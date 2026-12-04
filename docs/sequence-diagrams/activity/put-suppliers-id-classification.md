# PUT /suppliers/{id}/classification

```mermaid
sequenceDiagram
    actor User
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    User->>API: PUT với JWT
    API->>Service: classify
    Service->>DB: Khóa Supplier bên ngoài trong transaction
    alt Supplier không hợp lệ
        Service-->>API: 404 hoặc 422
    else Phân loại hợp lệ
        Service->>DB: Lưu loại cung ứng và thay tập năng lực
        Service-->>API: Phân loại mới
    end
    API-->>User: HTTP response
```
