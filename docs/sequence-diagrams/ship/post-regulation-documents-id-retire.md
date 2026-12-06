# POST /regulation-documents/{id}/retire

```mermaid
sequenceDiagram
    title POST /regulation-documents/{id}/retire — RegulationDocumentController.retire
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as RegulationDocumentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /regulation-documents/{id}/retire + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke retire(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.retire()

    Note over Controller,Service: Source branch: if !current.documentCode().equals(input.documentCode())) throw conflict("REGULATION_DOCUMENT_CODE_IMMUTABLE"
    Note over Controller,Service: Source branch: if doc.revision()!=revision) throw conflict("STALE_REVISION"
    Note over Controller,Service: Source branch: if document.status()!=Status.PUBLISHED) throw conflict("REGULATION_DOCUMENT_NOT_PUBLISHED"
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
