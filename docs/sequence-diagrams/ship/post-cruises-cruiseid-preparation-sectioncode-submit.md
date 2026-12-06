# POST /cruises/{cruiseId}/preparation/{sectionCode}/submit

```mermaid
sequenceDiagram
    title POST /cruises/{cruiseId}/preparation/{sectionCode}/submit — CruisePreparationController.submitSection
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePreparationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruises/{cruiseId}/preparation/{sectionCode}/submit + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke submitSection(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: preparationService.submitSection()

    Note over Controller,Service: Source branch: for SectionTemplate template : TEMPLATES
    Note over Controller,Service: Source branch: if !SUBMITTABLE.contains(section.getStatus())
    Note over Controller,Service: Source branch: if !existingCodes.contains(template.code())
    Note over Controller,Service: Source branch: if !sectionSubmissionScope(cruise, sectionCode, actor)
    Note over Controller,Service: Source branch: if "CONFIRMED".equalsIgnoreCase(section.getStatus())
    Note over Controller,Service: Source branch: if "SUBMITTED".equalsIgnoreCase(section.getStatus())
    Note over Controller,Service: Source branch: if (!submission && !principal.hasRole(Role.OPERATIONS_MANAGER)
    Note over Controller,Service: Source branch: if TEMPLATES.stream().noneMatch(template -> template.code().equals(sectionCode))
    Note over Controller,Service: Source branch: if actor == null || !actor.hasAuthority("CRUISE_PREPARATION_SUBMIT")
    Note over Controller,Service: Source branch: if request.getEvidence() == null || request.getEvidence().isBlank()
    Note over Controller,Service: Source branch: if request.getNotes() != null
    Note over Controller,Service: Source branch: switch sectionCode
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruisePreparationSectionRepository.saveAndFlush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
