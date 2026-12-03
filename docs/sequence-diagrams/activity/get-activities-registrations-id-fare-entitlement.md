# GET /activities/registrations/{id}/fare-entitlement

```mermaid
sequenceDiagram
    title GET /activities/registrations/{id}/fare-entitlement — ActivityController.fareEntitlement
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ActivityController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /activities/registrations/{id}/fare-entitlement + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke fareEntitlement(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: fareEntitlements.operationGrant()
        Controller->>Service: service.getRegistration()

    Note over Controller,Service: Source branch: if !grant.getBookingPassengerId().equals(passengerId)
    Note over Controller,Service: Source branch: if !r.getPassenger().getPassengerId().equals(r.getBookingPassenger().getPassenger().getPassengerId())
    Note over Controller,Service: Source branch: if "NOT_INCLUDED".equals(grant.getInclusion())
    Note over Controller,Service: Source branch: if "OPTIONAL".equals(grant.getInclusion())
    Note over Controller,Service: Source branch: if AssignedOnboardWorkScope.restricted() && !assignedRegistration(result)
    Note over Controller,Service: Source branch: if grant.getUsageEndsAt()!=null&&!grant.getUsageEndsAt().isAfter(Instant.now())
    Note over Controller,Service: Source branch: if grant==null)throw business("ENTITLEMENT_NOT_FOUND","Không tìm thấy quyền lợi của operation."
    Note over Controller,Service: Source branch: if grantId==null
    Note over Controller,Service: Source branch: if remaining!=null&&remaining==0
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruisePackageRepository.find()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
