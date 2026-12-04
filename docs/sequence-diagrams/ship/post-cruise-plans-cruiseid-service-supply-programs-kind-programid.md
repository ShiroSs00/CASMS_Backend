# POST /cruise-plans/{cruiseId}/service-supply/programs/{kind}/{programId}

```mermaid
sequenceDiagram
    actor ASM
    participant API as CruiseServiceSupplyController
    participant Service as CruiseServiceSupply
    participant DB as PostgreSQL
    ASM->>API: POST với JWT
    API->>Service: selectProgram
    Service->>DB: Khóa chuyến, kiểm danh mục nguồn và thời hạn, lưu snapshot DRAFT
    alt Không hợp lệ
        Service-->>API: Phản hồi lỗi
    else Hợp lệ
        Service-->>API: Kết quả giao dịch
    end
    API-->>ASM: HTTP response
```
