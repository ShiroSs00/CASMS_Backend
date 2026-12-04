# GET /cruise-plans/{cruiseId}/insurance

```mermaid
sequenceDiagram
    actor Finance
    participant API as CruiseInsuranceController
    participant Service as CruiseInsuranceService
    participant DB as PostgreSQL
    Finance->>API: GET với JWT
    API->>Service: current
    Service->>DB: Kiểm Finance được giao và đối chiếu fingerprint
    Service-->>API: Trạng thái xác nhận hoặc lỗi
    API-->>Finance: HTTP response
```
