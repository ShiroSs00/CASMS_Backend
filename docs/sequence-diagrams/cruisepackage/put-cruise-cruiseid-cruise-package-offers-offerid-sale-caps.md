# PUT /cruise/{cruiseId}/cruise-package-offers/{offerId}/sale-caps

```mermaid
sequenceDiagram
    actor ASM
    participant Security as Spring Security
    participant API as DepartureCruisePackageController
    participant Service as CruisePackageService
    participant DB as PostgreSQL
    ASM->>Security: PUT /api/cruise/{cruiseId}/cruise-package-offers/{offerId}/sale-caps
    Security->>API: ACTIVITY_SERVICE_MANAGER and TOUR_PACKAGE_MANAGE
    API->>Service: expectedOfferRevision, maxSaleQuantity, maxCabins
    Service->>DB: Transaction khóa Cruise và offer, kiểm phạm vi ASM, revision và saleEnabled
    Service->>DB: Đối chiếu mapping và sức chứa giường của các cabin phù hợp
    alt Hết quyền hoặc revision lỗi
        Service-->>ASM: 403 hoặc 409, rollback
    else Vượt số phòng hoặc sức chứa phù hợp
        Service-->>ASM: 422 FARE_CAP_EXCEEDS_CABIN_POOL, rollback
    else Hợp lệ
        Service->>DB: Lưu giới hạn, trả OfferView
        API-->>ASM: 200
    end
```

Ví dụ payload `{"expectedOfferRevision": 5, "maxSaleQuantity": 4, "maxCabins": 2}`. Một đơn vị bán là một hành khách. Chuyến workflow V3 phải có cả hai giới hạn. Offer legacy chưa cấu hình tiếp tục dùng tồn kho thực tế. Giá giữ phiên bản hiện tại. Snapshot hồ sơ có giới hạn của offer nếu đã cấu hình.

Khi khách báo giá hoặc giữ chỗ, FareHoldInventory dưới khóa Cruise đếm hành khách và phòng/nhóm cabin của booking đã xác nhận hoặc hold còn hạn trong từng offer. Vượt giới hạn trả 409 FARE_SALE_CAP_EXHAUSTED. Tồn cabin dùng chung, số giới hạn của offer không giữ riêng phòng cho offer đó.

Áp dụng cho fare offer còn dùng mô hình lịch sử. Package dịch vụ độc lập sẽ có quota riêng.
