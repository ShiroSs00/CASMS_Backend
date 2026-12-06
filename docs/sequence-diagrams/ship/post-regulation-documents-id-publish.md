# POST /regulation-documents/{id}/publish

```mermaid
sequenceDiagram
    title POST /regulation-documents/{id}/publish — RegulationDocumentController.publish
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as RegulationDocumentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /regulation-documents/{id}/publish + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke publish(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.publish()

    Note over Controller,Service: Source branch: if !current.documentCode().equals(input.documentCode())) throw conflict("REGULATION_DOCUMENT_CODE_IMMUTABLE"
    Note over Controller,Service: Source branch: if doc.status()!=Status.DRAFT) throw conflict("REGULATION_DOCUMENT_IMMUTABLE"
    Note over Controller,Service: Source branch: if document.effectiveTo()!=null && !LocalDate.now(BUSINESS_ZONE).isBefore(document.effectiveTo())
    Note over Controller,Service: Source branch: if failure.getMostSpecificCause(
    Note over Controller,Service: Source branch: if input.contentFormat()!=null && !"MARKDOWN".equals(input.contentFormat()
    Note over Controller,Service: Source branch: if input.effectiveTo()!=null && !input.effectiveFrom().isBefore(input.effectiveTo())
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
