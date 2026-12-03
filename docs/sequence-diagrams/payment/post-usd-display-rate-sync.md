# POST /usd-display-rate/sync

```mermaid
sequenceDiagram
    title POST /usd-display-rate/sync — UsdDisplayRateController.syncNow
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as UsdDisplayRateController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /usd-display-rate/sync + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke syncNow(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: exchangeRateSyncService.syncNow()

    Note over Controller,Service: Source branch: for Map.Entry<String, BigDecimal> entry : fetched.usdBaseRates().entrySet()
    Note over Controller,Service: Source branch: if !existing.isEmpty() && existing.getFirst() != null
    Note over Controller,Service: Source branch: if !financeOrAdmin.isEmpty()
    Note over Controller,Service: Source branch: if !force && previous != null && previous.vndPerUsd() != null && previous.vndPerUsd().signum() > 0
    Note over Controller,Service: Source branch: if entry.getValue() != null && entry.getValue().signum() > 0
    Note over Controller,Service: Source branch: if newRate.compareTo(MIN_AUTO_RATE) < 0 || newRate.compareTo(MAX_AUTO_RATE) > 0
    Note over Controller,Service: Source branch: if publisherId == null
    Note over Controller,Service: Source branch: if ratio.compareTo(MAX_AUTO_DEVIATION_RATIO) > 0
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
