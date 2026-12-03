# post-cruise-cruiseid-cruise-package-addons-offerid-publish

Service khóa chuyến, khóa bản ghi và kiểm tra revision. Bản nháp trùng một cấu hình đã phát hành cùng nguồn bị từ chối 409 ADDON_RESOURCE_ALREADY_CONFIGURED. Gọi lại phát hành trên cùng bản ghi vẫn theo quy tắc revision hiện hành.

```mermaid
sequenceDiagram
    actor ASM as Activity Manager
    participant C as CruisePackageAddonController
    participant S as CruisePackageAddonService
    participant DB as PostgreSQL
    ASM->>C: POST publish và revision với quyền TOUR_PACKAGE_MANAGE
    C->>S: publish
    S->>DB: Khóa chuyến và khóa cấu hình
    S->>S: Kiểm tra revision và tàu
    S->>DB: Với bản nháp, tìm cấu hình cùng tài nguyên đã phát hành
    alt Có bản phát hành khác
        S-->>C: 409 ADDON_RESOURCE_ALREADY_CONFIGURED
    else Bản ghi hợp lệ
        S->>S: Kiểm tra tài nguyên, đơn vị và khung bán
        S->>DB: Ghi thời điểm phát hành nếu cần
        S-->>C: Cấu hình đã phát hành
    end
```

## Chuẩn bị và bàn giao ASM

Điều kiện phát hành vẫn xác minh bố trí thực tế và điều kiện bán.

[Sơ đồ chi tiết](../ASM-PREPARATION-EDITS.md).
