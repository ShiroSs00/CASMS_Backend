# PUT /cruise-plans/{cruiseId}/regulation-documents

```mermaid
sequenceDiagram
    actor User
    participant API as CruiseRegulationDocumentController
    participant Service as RegulationDocumentService
    participant DB as PostgreSQL
    User->>API: PUT với JWT
    API->>Service: save
    Service->>DB: Khóa chuyến, kiểm CRM và revision, chốt văn bản hiệu lực và ghi audit
    Service-->>API: Văn bản đã gắn hoặc lỗi nghiệp vụ
    API-->>User: HTTP response
```
