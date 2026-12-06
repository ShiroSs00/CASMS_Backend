# POST /cruise-preparation-reviews/{cruiseId}/{sectionCode}/confirm

```mermaid
sequenceDiagram
    title POST /cruise-preparation-reviews/{cruiseId}/{sectionCode}/confirm — CruisePreparationReviewController.confirm
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePreparationReviewController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-preparation-reviews/{cruiseId}/{sectionCode}/confirm + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke confirm(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: preparation.confirmSection()
        Controller->>Service: preparation.submittedGroupReview()

    Note over Controller,Service: Source branch: for var item : mapper.readTree(snapshot).path("checkItems")
    Note over Controller,Service: Source branch: if !"SUBMITTED".equalsIgnoreCase(section.getStatus())
    Note over Controller,Service: Source branch: if !failedRequired.isEmpty()
    Note over Controller,Service: Source branch: if !hasPreparationReviewScope(cruiseId, actorId)
    Note over Controller,Service: Source branch: if "SUBMITTED".equals(section.getStatus()
    Note over Controller,Service: Source branch: if (!submission && !principal.hasRole(Role.OPERATIONS_MANAGER)
    Note over Controller,Service: Source branch: if Set.of("SUBMITTED", "CONFIRMED").contains(section.getStatus()
    Note over Controller,Service: Source branch: if TEMPLATES.stream().noneMatch(template -> template.code().equals(sectionCode))
    Note over Controller,Service: Source branch: if permitted(actor, false)
    Note over Controller,Service: Source branch: if request != null && request.getNotes() != null
    Note over Controller,Service: Source branch: if section.getSubmittedByUserId(
    Note over Controller,Service: Source branch: if sectionSubmissionScope(section.getCruise(), section.getSectionCode(), actor
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruisePreparationSectionRepository.findByCruiseCruiseIdAndSectionCode()
            Service->>Repository: CruisePreparationSectionRepository.saveAndFlush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws org.springframework.security.access.AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
