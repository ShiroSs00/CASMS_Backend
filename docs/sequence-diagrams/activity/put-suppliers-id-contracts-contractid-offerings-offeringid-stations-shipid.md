# PUT /suppliers/{id}/contracts/{contractId}/offerings/{offeringId}/stations/{shipId}

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: PUT với JWT
    API->>Service: saveStation
    Service->>DB: Khóa nhà cung cấp, hợp đồng và POS, kiểm phạm vi vị trí rồi lưu theo revision
    alt Quyền, phạm vi hoặc revision không hợp lệ
        Service-->>API: Lỗi và rollback nếu ghi
    else Hợp lệ
        Service-->>API: Station với placementReady
    end
    API-->>Ops: HTTP response
```
