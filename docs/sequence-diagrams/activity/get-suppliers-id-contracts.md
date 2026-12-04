# GET /suppliers/{id}/contracts

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: GET với JWT
    API->>Service: contracts
    Service->>DB: Kiểm nhà cung cấp bên ngoài và đọc các phiên bản hợp đồng
    alt Không hợp lệ hoặc ngoài phạm vi
        Service-->>API: Lỗi nghiệp vụ
    else Hợp lệ
        Service-->>API: Kết quả của transaction
    end
    API-->>Ops: HTTP response
```
