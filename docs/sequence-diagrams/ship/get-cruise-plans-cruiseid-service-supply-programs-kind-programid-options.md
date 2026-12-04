# GET /cruise-plans/{cruiseId}/service-supply/programs/{kind}/{programId}/options

```mermaid
sequenceDiagram
    actor ASM
    participant API as CruiseServiceSupplyController
    participant Service as CruiseServiceSupply
    participant DB as PostgreSQL
    ASM->>API: GET với JWT
    API->>Service: programOptions
    Service->>DB: Kiểm phạm vi ASM, nguồn gốc chương trình và hợp đồng đang hiệu lực
    alt Không hợp lệ
        Service-->>API: Phản hồi lỗi
    else Hợp lệ
        Service-->>API: Kết quả giao dịch
    end
    API-->>ASM: HTTP response
```
