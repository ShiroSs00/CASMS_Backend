# GET /cruise-plans/{cruiseId}/supplier-workforce/options

```mermaid
sequenceDiagram
    title GET /cruise-plans/{cruiseId}/supplier-workforce/options — CruiseSupplierWorkforceController.options
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseSupplierWorkforceController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans/{cruiseId}/supplier-workforce/options + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke options(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.options()

    Note over Controller,Service: Source branch: for var row : offeringRows
    Note over Controller,Service: Source branch: if !"ACTIVE".equals(status)) blockers.add("MEMBER_INACTIVE"
    Note over Controller,Service: Source branch: if !allowed.contains("PORT_COORDINATOR")) allowed.add("PORT_COORDINATOR"
    Note over Controller,Service: Source branch: if !allowed.contains("TOUR_GUIDE")) allowed.add("TOUR_GUIDE"
    Note over Controller,Service: Source branch: if !allowed.contains(accountRole)) allowed.add(accountRole
    Note over Controller,Service: Source branch: if !handoffs.coordinator(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !hasCrew
    Note over Controller,Service: Source branch: if !hasHk
    Note over Controller,Service: Source branch: if "CAPTAIN".equals(pos)
    Note over Controller,Service: Source branch: if "ONBOARD_STAFF".equals(accountRole)
    Note over Controller,Service: Source branch: if duty != Duty.HOUSEKEEPING && !credValid) blockers.add("CREDENTIAL_INVALID_OR_EXPIRED"
    Note over Controller,Service: Source branch: if hasCrew
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
