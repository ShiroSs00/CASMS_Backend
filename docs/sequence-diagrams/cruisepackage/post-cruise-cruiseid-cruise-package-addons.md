# post-cruise-cruiseid-cruise-package-addons

Sau khi xác thực và kiểm tra DTO, service khóa chuyến trong giao dịch. PostgreSQL được truy vấn theo chuyến, tàu, loại và ID tài nguyên. Nếu đã có bản nháp hoặc bản phát hành, trả 409 ADDON_RESOURCE_ALREADY_CONFIGURED trước khi ghi. Nếu chưa có, tiếp tục kiểm tra tài nguyên và khung bán, rồi lưu.

```mermaid
sequenceDiagram
    actor ASM as Activity Manager
    participant C as CruisePackageAddonController
    participant S as CruisePackageAddonService
    participant R as CruisePackageRepository / EntityManager
    participant DB as PostgreSQL
    ASM->>C: POST với quyền TOUR_PACKAGE_MANAGE
    C->>S: create với DTO hợp lệ
    S->>DB: Khóa dòng chuyến trong giao dịch
    S->>R: Kiểm tra chuyến, tàu và ID tài nguyên
    R->>DB: Tìm cấu hình đã tồn tại
    alt Đã có cấu hình
        S-->>C: 409 ADDON_RESOURCE_ALREADY_CONFIGURED
    else Tài nguyên chưa có cấu hình
        S->>S: Kiểm tra tài nguyên và khung bán
        S->>R: Ghi bản nháp
        R->>DB: Flush trong giao dịch
        S-->>C: Cấu hình mới
    end
```

## Chuẩn bị và bàn giao ASM

Khóa chuyến và kiểm tra phạm vi chuẩn bị ASM. Xác minh dịch vụ đã thuộc chương trình chuyến trước khi lưu cấu hình mua thêm.

[Sơ đồ chi tiết](../ASM-PREPARATION-EDITS.md).
