# PUT /cruise-plans/{cruiseId}/cabin-rate-proposals/{cabinType}

```mermaid
sequenceDiagram
    actor CRM
    participant API as CabinRateProposalController
    participant DB as PostgreSQL
    CRM->>API: PUT với JWT, giá phòng, lý do và revision
    API->>DB: Khóa chuyến, kiểm quyền và giai đoạn chuẩn bị
    API->>DB: Kiểm loại phòng, số đêm và giá tham chiếu
    alt Revision cũ hoặc thiếu căn cứ
        API-->>CRM: 409 hoặc 422
    else Đủ điều kiện
        API->>DB: Lưu giá đề xuất theo loại phòng và tăng revision
        API-->>CRM: Danh sách giá đề xuất
    end
```

    Note over Controller,Service: Source branch: if proposal.proposedRoomAmountVnd()==null) throw invalid("CABIN_RATE_BASIS_MISSING","Thiếu số đêm hoặc giá tham chiếu."
