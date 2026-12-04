# GET /cruise-plans/{cruiseId}/regulation-documents

```mermaid
sequenceDiagram
    actor User
    participant API as CruiseRegulationDocumentController
    participant Service as RegulationDocumentService
    participant DB as PostgreSQL
    User->>API: GET với JWT
    API->>Service: documents
    Service->>DB: Kiểm phạm vi chương trình và đọc phiên bản đã gắn
    Service-->>API: Văn bản đã gắn hoặc lỗi nghiệp vụ
    API-->>User: HTTP response
```
