# GET /cruise-plans/{cruiseId}/service-packages/{packageId}

```mermaid
sequenceDiagram
    title GET /cruise-plans/{cruiseId}/service-packages/{packageId} — CruiseServiceBundleController.get
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseServiceBundleController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans/{cruiseId}/service-packages/{packageId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke get(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.getBundle()

    Note over Controller,Service: Source branch: for var row : actRows
    Note over Controller,Service: Source branch: for var row : svcRows
    Note over Controller,Service: Source branch: if (validFrom != null && now.isBefore(validFrom)) || (validTo != null && now.isAfter(validTo))
    Note over Controller,Service: Source branch: if approved.isPresent()
    Note over Controller,Service: Source branch: if approvedOnly && approvedPrices.hasApprovedV3ProgramPrices(cruiseId)
    Note over Controller,Service: Source branch: if gross == null || gross.signum() <= 0 || type == null || type == VoucherType.NONE || value == null
    Note over Controller,Service: Source branch: if maxDiscount != null && raw.compareTo(maxDiscount) > 0
    Note over Controller,Service: Source branch: if raw.compareTo(gross) > 0
    Note over Controller,Service: Source branch: if rows.isEmpty()) throw new ResourceNotFoundException("Service bundle package", packageId
    Note over Controller,Service: Source branch: if type == VoucherType.PERCENT
    Note over Controller,Service: Source branch: if val instanceof Instant ins
    Note over Controller,Service: Source branch: if val instanceof Timestamp ts) return ts.toInstant(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
