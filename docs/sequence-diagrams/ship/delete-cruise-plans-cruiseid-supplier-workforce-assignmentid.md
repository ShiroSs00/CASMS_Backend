# DELETE /cruise-plans/{cruiseId}/supplier-workforce/{assignmentId}

```mermaid
sequenceDiagram
    actor CRM
    participant API as CruiseSupplierWorkforceController
    participant Service as CruiseSupplierWorkforceService
    participant DB as PostgreSQL
    CRM->>API: DELETE với JWT
    API->>Service: cancel
    Service->>DB: Khóa chuyến và hủy nháp, giữ lịch sử phân công
    Service-->>API: Kết quả hoặc lỗi, transaction rollback khi lỗi
    API-->>CRM: HTTP response
```
