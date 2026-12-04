# GET /cruise-plans/{cruiseId}/cabin-rate-proposals

```mermaid
sequenceDiagram
    actor CRM
    participant API as CabinRateProposalController
    participant DB as PostgreSQL
    CRM->>API: GET với JWT
    API->>DB: Kiểm CRM phụ trách và đọc loại cabin trên tàu
    DB-->>API: Số đêm, mức tham chiếu và số tiền đề xuất
    API-->>CRM: Danh sách theo loại cabin
```

Giá phòng nhập theo loại, số đêm, tàu và mức tham chiếu được đưa vào snapshot hồ sơ khi đã lưu.
