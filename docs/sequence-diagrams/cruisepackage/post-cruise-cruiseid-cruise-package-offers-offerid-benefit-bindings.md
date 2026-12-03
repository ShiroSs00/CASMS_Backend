# API ghi liên kết quyền lợi đã ngừng

```mermaid
sequenceDiagram
    actor ASM
    participant Security as Spring Security
    participant Controller as DepartureCruisePackageController
    participant Service as CruisePackageService
    ASM->>Security: Gửi payload liên kết theo contract cũ
    Security->>Controller: Kiểm vai trò ASM và TOUR_PACKAGE_MANAGE
    Controller->>Controller: Kiểm Bean Validation
    Controller->>Service: Gọi phương thức tương thích cũ
    Service-->>ASM: 410 BENEFIT_BINDING_REMOVED
```

Giữ route để client đã cập nhật có thể nhận mã lỗi rõ ràng. Không mở transaction ghi, không gọi repository, không cập nhật revision hoặc lịch sử. Các binding và snapshot cũ vẫn được đọc theo contract hiện hành. Sử dụng program-check và program-update cho chương trình chuyến.
