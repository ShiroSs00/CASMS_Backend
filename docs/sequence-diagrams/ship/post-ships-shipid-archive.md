# POST /ships/{shipId}/archive

```mermaid
sequenceDiagram
    title POST /ships/{shipId}/archive — ShipController.archive
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /ships/{shipId}/archive + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke archive(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: archiveService.archive()

    Note over Controller,Service: Source branch: if !eligibility.eligible()
    Note over Controller,Service: Source branch: if !ships.isManagedBy(id, actor)) throw new AccessDeniedException("Ship is outside the manager's scope"
    Note over Controller,Service: Source branch: if ship.getArchivedAt() != null) return new Eligibility(false, List.of("ALREADY_ARCHIVED")
    Note over Controller,Service: Source branch: if ship.getArchivedAt() == null
    Note over Controller,Service: Source branch: if ship.getStatus() != ShipStatus.DRAFT) return new Eligibility(false, List.of("NOT_DRAFT")
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShipRepository.findByIdForUpdate()
            Service->>Repository: ShipRepository.flush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
