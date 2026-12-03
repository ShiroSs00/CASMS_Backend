# PUT /usd-display-rate

```mermaid
sequenceDiagram
    title PUT /usd-display-rate — UsdDisplayRateController.save
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as UsdDisplayRateController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /usd-display-rate + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke save(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: exchangeRateSyncService.saveManualRate()

    Note over Controller,Service: Source branch: if cleanSource.isEmpty() || cleanSource.length() > 160
    Note over Controller,Service: Source branch: if effectiveOn == null || effectiveOn.isAfter(todayVn)
    Note over Controller,Service: Source branch: if latest == null || !effectiveOn.isBefore(latest.effectiveOn())
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
