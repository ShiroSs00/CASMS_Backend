# GET /cruise-preparation-reviews/{cruiseId}/{sectionCode}

```mermaid
sequenceDiagram
    title GET /cruise-preparation-reviews/{cruiseId}/{sectionCode} — CruisePreparationReviewController.detail
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePreparationReviewController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-preparation-reviews/{cruiseId}/{sectionCode} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke detail(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: preparation.submittedGroupReview()

    Note over Controller,Service: Source branch: for var item : mapper.readTree(snapshot).path("checkItems")
    Note over Controller,Service: Source branch: if !hasPreparationReviewScope(cruiseId, actorId)
    Note over Controller,Service: Source branch: if "SUBMITTED".equals(section.getStatus()
    Note over Controller,Service: Source branch: if (!submission && !principal.hasRole(Role.OPERATIONS_MANAGER)
    Note over Controller,Service: Source branch: if Set.of("SUBMITTED", "CONFIRMED").contains(section.getStatus()
    Note over Controller,Service: Source branch: if permitted(actor, false)
    Note over Controller,Service: Source branch: if sectionSubmissionScope(section.getCruise(), section.getSectionCode(), actor
    Note over Controller,Service: Source branch: if snapshot == null) return List.of(
    Note over Controller,Service: Source branch: switch sectionCode
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruisePreparationSectionRepository.findByCruiseCruiseIdAndSectionCode()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws org.springframework.security.access.AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
