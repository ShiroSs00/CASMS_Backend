# POST /cruises/{cruiseId}/preparation/{sectionCode}/reject

```mermaid
sequenceDiagram
    title POST /cruises/{cruiseId}/preparation/{sectionCode}/reject — CruisePreparationController.rejectSection
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePreparationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruises/{cruiseId}/preparation/{sectionCode}/reject + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke rejectSection(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: preparationService.rejectSection()

    Note over Controller,Service: Source branch: if !"SUBMITTED".equals(section.getStatus()
    Note over Controller,Service: Source branch: if TEMPLATES.stream().noneMatch(template -> template.code().equals(sectionCode))
    Note over Controller,Service: Source branch: if actorId.equals(section.getSubmittedByUserId())
    Note over Controller,Service: Source branch: if request.getNotes() != null
    Note over Controller,Service: Source branch: if request.getReason() == null || request.getReason().isBlank()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
