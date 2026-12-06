# GET /cruise/{cruiseId}/cruise-package-offers/program-check

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/cruise-package-offers/program-check — DepartureCruisePackageController.programCheck
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as DepartureCruisePackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/cruise-package-offers/program-check + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke programCheck(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.programCheck()

    Note over Controller,Service: Source branch: if !handoffs.mayReadPrograms(cruiseId, currentPrincipal())
    Note over Controller,Service: Source branch: if (bOpen == null || bClose == null) && dep != null
    Note over Controller,Service: Source branch: if bClose == null) bClose = defaults.bookingClosesAt(
    Note over Controller,Service: Source branch: if bOpen == null) bOpen = defaults.bookingOpensAt(
    Note over Controller,Service: Source branch: if rows.isEmpty()) throw new BusinessException(HttpStatus.NOT_FOUND,"CRUISE_NOT_FOUND","Không tìm thấy chuyến khởi hành."
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
