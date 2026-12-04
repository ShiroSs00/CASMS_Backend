# POST /suppliers/{id}/contracts/{contractId}/offerings

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: POST với JWT
    API->>Service: createOffering
    Service->>DB: Khóa nhà cung cấp và hợp đồng nháp, kiểm năng lực và đối tượng, lưu giá vốn
    alt Không hợp lệ hoặc ngoài phạm vi
        Service-->>API: Lỗi nghiệp vụ
    else Hợp lệ
        Service-->>API: Kết quả của transaction
    end
    API-->>Ops: HTTP response
```
