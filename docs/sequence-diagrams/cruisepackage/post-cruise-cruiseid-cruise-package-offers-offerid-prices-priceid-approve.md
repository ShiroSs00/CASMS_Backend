# POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/prices/{priceId}/approve

```mermaid
sequenceDiagram
    actor Client
    participant Auth as Spring Security
    participant API as DepartureCruisePackageController
    participant S as CruisePackageService
    Client->>Auth: Gọi endpoint duyệt giá cũ
    alt Thiếu quyền
        Auth-->>Client: 401 hoặc 403
    else Đủ quyền và request hợp lệ
        Auth->>API: Chuyển request
        API->>S: reviewPrice
        S-->>API: FARE_PRICE_REVIEW_REMOVED
        API-->>Client: HTTP 410
    end
```

Gọi endpoint này không thay đổi dữ liệu giá. Chuyển giá READY sang APPROVED khi OPS phê duyệt toàn bộ hồ sơ.
