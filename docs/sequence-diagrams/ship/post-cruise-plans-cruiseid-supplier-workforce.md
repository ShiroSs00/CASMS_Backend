# POST /cruise-plans/{cruiseId}/supplier-workforce

```mermaid
sequenceDiagram
    actor CRM
    participant API as CruiseSupplierWorkforceController
    participant Service as CruiseSupplierWorkforceService
    participant DB as PostgreSQL
    CRM->>API: POST với JWT
    API->>Service: select
    Service->>DB: Kiểm CRM, khóa chuyến và xác minh hợp đồng, thành viên, chứng chỉ và trùng lịch
    Service-->>API: Kết quả hoặc lỗi, transaction rollback khi lỗi
    API-->>CRM: HTTP response
```
