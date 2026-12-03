# PUT /cruise-plans/{cruiseId}/commercial-terms/sale

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/commercial-terms/sale — CruiseMainflowController.saveSaleTerms
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/commercial-terms/sale + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke saveSaleTerms(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: saleTerms.save()

    Note over Controller,Service: Source branch: if !Objects.equals(expected,current.revision())) throw conflict("STALE_REVISION"
    Note over Controller,Service: Source branch: if !valid
    Note over Controller,Service: Source branch: if "PENDING_APPROVAL".equals(before.status())) throw conflict("SALE_TERMS_PENDING"
    Note over Controller,Service: Source branch: if "VND".equals(before.currency()) && portFee != null && portFee.stripTrailingZeros().scale() > 0
    Note over Controller,Service: Source branch: if charge == null) throw conflict(tax ? "INVALID_TAX_APPLICABILITY" : "INVALID_PORT_FEE_APPLICABILITY"
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
