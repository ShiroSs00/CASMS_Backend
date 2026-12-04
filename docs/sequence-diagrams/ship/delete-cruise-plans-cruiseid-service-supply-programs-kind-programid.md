# DELETE /cruise-plans/{cruiseId}/service-supply/programs/{kind}/{programId}

```mermaid
sequenceDiagram
    actor ASM
    participant API as CruiseServiceSupplyController
    participant Service as CruiseServiceSupply
    participant DB as PostgreSQL
    ASM->>API: DELETE với JWT
    API->>Service: cancelProgram
    Service->>DB: Khóa chuyến, chuyển lựa chọn DRAFT sang CANCELLED
    alt Không hợp lệ
        Service-->>API: Phản hồi lỗi
    else Hợp lệ
        Service-->>API: Kết quả giao dịch
    end
    API-->>ASM: HTTP response
```
