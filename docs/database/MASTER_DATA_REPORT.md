# Kết quả chuẩn hóa dữ liệu nền

| Bảng hoặc nhóm | Số lượng | Trạng thái |
| --- | ---: | --- |
| trip_geography_catalog COUNTRY | 249 | ACTIVE |
| trip_geography_catalog REGION | 3 | ACTIVE, phạm vi Việt Nam |
| Port | 52 | INACTIVE, 26 từ file và 26 tham chiếu cũ |
| Destination | 207 | ACTIVE, hợp nhất theo quốc gia và tên |
| PortDestinationAccess | 234 | Quan hệ quy hoạch cần rà soát |
| Supplier | 18 | INACTIVE và PENDING |
| ServiceCategory | 8 | Danh mục |
| Service | 35 | INACTIVE, các cờ bán đều tắt |
| OnboardActivity | 20 | PLANNED, catalog độc lập |
| ShoreExcursion | 35 | PLANNED, gắn cảng, địa điểm và nhà cung cấp |
| OperationalSeedEmployee | 120 | DRAFT, 0 hồ sơ HR được kích hoạt |
| CommercialPolicyCatalog | 5 | DRAFT |
| Product | 1 | INACTIVE |
| OperationalRegulation | 1 | DRAFT |
| TourPackage | 1 | DRAFT, không gắn chuyến |
| TourPackageService | 1 | Định mức đề xuất |
| TourPackageActivity | 1 | Định mức đề xuất |
| CatalogTranslation | 22 | Nhãn tiếng Việt và tiếng Anh |

File gốc có 234 lệnh thêm địa điểm. Sau khi áp dụng điều kiện trùng tên theo quốc gia và UUID, còn 207 điểm và vẫn giữ đủ 234 liên kết cảng–địa điểm. Bổ sung các cảng tham chiếu và ba vùng từ chuỗi cũ. Giao dịch được Flyway quản lý. Tên đầu mối bắt buộc được ghi là chưa xác minh, điện thoại và email nhà cung cấp để trống.

Kiểm tra trên PostgreSQL B xác thực đủ 447 khóa ngoại, mọi tour có liên kết cảng–địa điểm và mọi bảng ngoài danh sách seed rỗng trước khi bootstrap tài khoản. Chạy lại V3 trong transaction rollback giữ nguyên digest của 177 bảng. Không seed tỷ giá cũ, tài khoản, dữ liệu tàu hoặc giao dịch.

Cần thẩm định ở mức từng cảng, tuyến và nhà cung cấp trước khi kích hoạt. Danh mục cảng đang hoạt động hiện trống. Các bản dịch còn lại, vùng ngoài Việt Nam và quy trình duyệt dữ liệu thiếu cần quyết định nghiệp vụ. Dùng luồng nhập nhân viên hiện có sau khi HR duyệt từng hồ sơ và xác nhận cách cấp tài khoản. [Nguồn và phạm vi xác minh](MASTER_DATA_SOURCES.md)
