# GET /suppliers/classifications

```mermaid
sequenceDiagram
    actor User
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    User->>API: GET với JWT
    API->>Service: classifications
    Service->>DB: Lọc năng lực và loại cung ứng, bỏ nguồn hệ thống
    Service-->>API: Danh sách phân loại
    API-->>User: HTTP response
```
