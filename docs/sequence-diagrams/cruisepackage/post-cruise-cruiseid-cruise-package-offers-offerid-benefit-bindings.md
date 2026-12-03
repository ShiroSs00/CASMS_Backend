# POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/benefit-bindings

```mermaid
sequenceDiagram
    actor ASM as Activity Manager
    participant Security as Spring Security
    participant Controller as DepartureCruisePackageController
    participant Service as CruisePackageService
    participant Repository as CruisePackageRepository và JDBC
    participant DB as PostgreSQL
    ASM->>Security: POST benefit-bindings
    Security->>Controller: Role và quyền quản lý gói
    Controller->>Service: BindBenefit đã qua kiểm tra DTO
    Service->>Repository: Khóa chuyến và gói
    Repository->>DB: Đọc trạng thái và revision
    Service->>Service: Kiểm tra revision, mẫu, loại tài nguyên, nguồn tour trên bờ và phạm vi chuyến
    Service->>Repository: Kiểm tra dịch vụ khả dụng và trùng liên kết
    alt Vi phạm quy tắc
        Service-->>Controller: BusinessException và rollback
    else Đủ điều kiện
        Service->>Repository: Ghi liên kết và tăng revision thương mại
        Repository->>DB: Flush trong giao dịch
        Service-->>Controller: OfferView
        Controller-->>ASM: 200 ApiResponse
    end
```

Bước kiểm tra và lưu liên kết dùng chung với [luồng bổ sung chương trình theo gói](../ASM-PACKAGE-PROGRAM-FLOWS.md).

## Chuẩn bị và bàn giao ASM

Kiểm tra điều kiện chuẩn bị ASM dưới khóa chuyến trước khi sửa liên kết.

[Sơ đồ chi tiết](../ASM-PREPARATION-EDITS.md).
