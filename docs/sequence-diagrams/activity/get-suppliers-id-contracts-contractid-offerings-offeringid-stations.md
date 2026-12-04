# GET /suppliers/{id}/contracts/{contractId}/offerings/{offeringId}/stations

```mermaid
sequenceDiagram
    actor Ops as Operations Manager
    participant API as SupplierController
    participant Service as SupplierService
    participant DB as PostgreSQL
    Ops->>API: GET với JWT
    API->>Service: stations
    Service->>DB: Kiểm phạm vi hợp đồng rồi đọc station và đối chiếu POS hiện tại
    alt Quyền, phạm vi hoặc revision không hợp lệ
        Service-->>API: Lỗi và rollback nếu ghi
    else Hợp lệ
        Service-->>API: Station với placementReady
    end
    API-->>Ops: HTTP response
```
