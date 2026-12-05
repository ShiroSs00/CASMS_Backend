# PUT /cruise-plans/{cruiseId}/service-schedules/{id}/sale-price

```mermaid
sequenceDiagram
    actor ASM
    participant Security as Spring Security
    participant API as CruiseScopedProgramsController
    participant DB as PostgreSQL
    ASM->>Security: PUT với JWT, If-Match, amount và reason
    Security->>API: Xác minh ASM phụ trách chương trình và dữ liệu hợp lệ
    API->>DB: Khóa chuyến và đối chiếu revision
    alt Chuyến chỉnh được và lịch V3 đúng phạm vi
        API->>DB: Lưu số tiền VND và lý do trên lịch
        API->>DB: Tăng revision chuyến trong cùng giao dịch
        API-->>ASM: 200 cùng giá, lý do và revision mới
    else Không hợp lệ
        API-->>ASM: 400, 403, 404, 409 hoặc 422 theo điều kiện
    end
```

Giá 0 hợp lệ. Lịch đã hủy, lịch tại cảng và lịch con của khung vận hành nằm ngoài route này. Hồ sơ V3 lấy giá đã nhập và lý do khi ASM chỉnh giá. Nếu chưa nhập, hồ sơ lấy giá danh mục. Thay đổi không cập nhật danh mục, giá vốn hay booking đã lưu.
