# get-cruise-cruiseid-cruise-package-addons-configuration

Sau khi xác thực Activity Manager, service đọc cấu hình cùng chuyến và tàu. Tài nguyên đã có add-on được trả về với eligible=false và blocker ADDON_RESOURCE_ALREADY_CONFIGURED. Đây là kiểm tra chỉ đọc.

```mermaid
sequenceDiagram
    actor ASM as Activity Manager
    participant C as CruisePackageAddonController
    participant S as CruisePackageAddonService
    participant DB as PostgreSQL
    ASM->>C: GET configuration với quyền TOUR_PACKAGE_MANAGE
    C->>S: configuration
    S->>DB: Đọc chuyến, ứng viên và cấu hình hiện có
    alt Ứng viên đã có cấu hình
        S-->>C: eligible=false và lý do
    else Ứng viên chưa có cấu hình
        S->>DB: Đọc điều kiện và lịch phục vụ
        S-->>C: Trạng thái khả dụng
    end
    C-->>ASM: Danh sách ứng viên
```

## Chuẩn bị và bàn giao ASM

canCreate phản ánh phạm vi chuẩn bị ASM. Nguồn dịch vụ dựa vào chương trình chuyến và đề nghị bố trí, không dùng bố trí cấp tàu làm bằng chứng chương trình chuyến.

[Sơ đồ chi tiết](../ASM-PREPARATION-EDITS.md).
