# PATCH /shore-excursions/{id}/cancel

```mermaid
sequenceDiagram
    title PATCH /shore-excursions/{id}/cancel — ShoreExcursionController.cancel
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShoreExcursionController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PATCH /shore-excursions/{id}/cancel + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke cancel(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: shoreExcursionService.cancel()

    Note over Controller,Service: Source branch: for Registration reg : activeRegs
    Note over Controller,Service: Source branch: if AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireExcursion(id
    Note over Controller,Service: Source branch: if activeRegs != null
    Note over Controller,Service: Source branch: if excursion.getStatus(
    Note over Controller,Service: Source branch: if reason == null || reason.isBlank()
    Note over Controller,Service: Source branch: if reg.getStatus(
    Note over Controller,Service: Source branch: if row.getCruiseStop() == null
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: RegistrationRepository.findByShoreExcursion_ShoreExcursionId()
            Service->>Repository: RegistrationRepository.save()
            Service->>Repository: ShoreExcursionRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws EntityNotFoundException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalArgumentException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
