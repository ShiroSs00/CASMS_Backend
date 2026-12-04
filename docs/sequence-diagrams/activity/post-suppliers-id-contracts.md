# POST /suppliers/{id}/contracts

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: POST với JWT
    API->>Service: createContract
    Service->>DB: Khóa nhà cung cấp bên ngoài, kiểm ngày, lưu bản nháp duy nhất theo mã
    alt Không hợp lệ hoặc ngoài phạm vi
        Service-->>API: Lỗi nghiệp vụ
    else Hợp lệ
        Service-->>API: Kết quả của transaction
    end
    API-->>Ops: HTTP response
```
