# POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/prices

```mermaid
sequenceDiagram
    actor ASM
    participant Auth as Spring Security
    participant API as DepartureCruisePackageController
    participant S as CruisePackageService
    participant R as CruisePackageRepository
    participant DB as PostgreSQL
    ASM->>Auth: POST prices với expectedOfferRevision và amount
    Auth->>API: ACTIVITY_SERVICE_MANAGER với TOUR_PACKAGE_MANAGE
    API->>S: Validate request và createPrice
    S->>DB: Khóa chuyến và kiểm phase, phạm vi, revision và tiền tệ
    alt Không hợp lệ hoặc hồ sơ bị khóa
        S-->>API: BusinessException và rollback
        API-->>ASM: Phản hồi lỗi
    else Hợp lệ
        S->>R: Chèn phiên bản READY và cập nhật revision
        R->>DB: Ghi giá và đồng bộ lựa chọn hồ sơ đang sửa trong transaction
        S-->>API: OfferView với lịch sử và ID giá đang chuẩn bị
        API-->>ASM: 200 và dữ liệu gói
    end
```

Giá bán được đọc qua currentApprovedPriceRevisionId. READY có thể dùng trong hồ sơ chuyến. Luồng nộp và duyệt hồ sơ giữ nguyên các điều kiện sẵn sàng và quyền vận hành.

[Xét duyệt hồ sơ chuyến](../ship/post-cruise-plans-cruiseid-action-approve-reject-request-revision.md).
