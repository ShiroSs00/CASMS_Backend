# Danh mục bộ văn bản quy định

OPS mở danh mục, lọc documentCode hoặc status, đọc nội dung của bản cần rà. Bốn bộ mẫu V43/V193 bắt đầu ở DRAFT. Để sửa bản công bố, clone sang bản nháp mới, chỉnh nội dung và ngày hiệu lực, rồi công bố. Chỉ xóa được bản DRAFT. RETIRED ngừng khả năng chọn vào hồ sơ mới và giữ nội dung cũ.

- GET /api/regulation-documents nhận documentCode, status, page từ 0 và size từ 1 đến 100. GET /api/regulation-documents/{id} trả bản cụ thể.
- POST /api/regulation-documents nhận documentCode, titleVi, titleEn tùy chọn, scope, contentVi, contentEn tùy chọn, contentFormat MARKDOWN, effectiveFrom và effectiveTo tùy chọn. Response trả id, documentCode, version, revision, các trường nội dung, status và publishedAt nếu đã công bố.
- POST /api/regulation-documents/{id}/versions sao chép văn bản sang phiên bản DRAFT tiếp theo. Giữ code khi cập nhật bản nháp.
- PUT, DELETE và POST publish/retire nhận If-Match là revision số hiện tại. Mismatch trả 409 STALE_REVISION. Đụng khoảng hiệu lực trong cùng code trả 409 REGULATION_DOCUMENT_PERIOD_OVERLAP. Ngày kết thúc là cận loại trừ. Thu hồi bản đang có hiệu lực sẽ tạo khoảng trống nếu bản thay thế chưa sẵn sàng.

Hiển thị Markdown đơn giản bằng renderer an toàn, vô hiệu hóa raw HTML, tự động tạo liên kết và ảnh. Backend từ chối dấu hiệu raw HTML, entity HTML, cú pháp liên kết và ký tự điều khiển trong tài liệu. Các rule có cấu trúc cho hoàn tiền, đặt cọc và sức chứa vẫn nằm ở danh mục quy định vận hành và thương mại. Scope của thay đổi này là quản lý danh mục OPS. API gộp văn bản chuyến và xác nhận của khách sẽ cần dùng các liên kết và cột snapshot đã tạo.
