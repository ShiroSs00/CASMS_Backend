# PUT /cruise-plans/{cruiseId}/regulation-documents

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/regulation-documents — CruiseRegulationDocumentController.save
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseRegulationDocumentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/regulation-documents + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke save(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.saveCruiseDocuments()

    Note over Controller,Service: Source branch: if !current.documentCode().equals(input.documentCode())) throw conflict("REGULATION_DOCUMENT_CODE_IMMUTABLE"
    Note over Controller,Service: Source branch: if !handoffs.coordinator(cruise,actor) || !handoffs.canChange(cruise)
    Note over Controller,Service: Source branch: if !safeMarkdown(privateContent)
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
