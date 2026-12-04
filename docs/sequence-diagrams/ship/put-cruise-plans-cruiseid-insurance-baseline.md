# PUT /cruise-plans/{cruiseId}/insurance/baseline

```mermaid
sequenceDiagram
    actor Finance
    participant API as CruiseInsuranceController
    participant Service as CruiseInsuranceService
    participant DB as PostgreSQL
    Finance->>API: PUT với JWT
    API->>Service: confirm
    Service->>DB: Khóa chuyến, kiểm ASM, fingerprint, revision và căn cứ rồi lưu bản xác nhận
    Service-->>API: Trạng thái xác nhận hoặc lỗi
    API-->>Finance: HTTP response
```
