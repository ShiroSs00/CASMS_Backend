# POST /regulation-documents/{id}/versions

```mermaid
sequenceDiagram
    actor OPS
    participant Security as Spring Security
    participant API as RegulationDocumentController
    participant Service as RegulationDocumentService
    participant DB as PostgreSQL
    OPS->>Security: POST /api/regulation-documents/{id}/versions
    alt JWT hoặc quyền không hợp lệ
        Security-->>OPS: 401 hoặc 403
    else OPERATIONS_MANAGER và REGULATION_CREATE
        Security->>API: Bind đầu vào
        API->>Service: cloneVersion, transaction ghi
        Service->>DB: Đọc bản nguồn, sao chép sang DRAFT mới và audit
        alt Đầu vào, revision, trạng thái hoặc hiệu lực không hợp lệ
            Service-->>API: Lỗi nghiệp vụ, rollback nếu ghi
            API-->>OPS: 400, 404, 409 hoặc 422 theo nhánh
        else Thành công
            DB-->>Service: Kết quả truy vấn hoặc ghi
            Service-->>API: Kết quả
            API-->>OPS: HTTP 201
        end
    end
```

[Xem phạm vi, hợp đồng và cách hiển thị](REGULATION-DOCUMENT-FLOWS.md).
