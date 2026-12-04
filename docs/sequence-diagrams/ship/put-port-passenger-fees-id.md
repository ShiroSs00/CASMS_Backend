# PUT /port-passenger-fees/{id}

```mermaid
sequenceDiagram
    title PUT /port-passenger-fees/{id} — PassengerChargeCatalogController.updateFee
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as PassengerChargeCatalogController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /port-passenger-fees/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateFee(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: catalog.saveFee()

    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM \"Port\" WHERE port_id=?
    Note over Controller,Service: Source branch: if !active && oldActive && from.isBefore(today)
    Note over Controller,Service: Source branch: if !nextFrom.isAfter(from) || nextFrom.isBefore(LocalDate.now(DepartureChargeResolver.VIETNAM))
    Note over Controller,Service: Source branch: if !sameFee(old,input)) throw versionRequired(
    Note over Controller,Service: Source branch: if "VND".equals(input.currencyCode()) && input.amount().stripTrailingZeros().scale()>0
    Note over Controller,Service: Source branch: if before==null || today.isBefore(before)) updatePeriod(table,key,id,today,true
    Note over Controller,Service: Source branch: if ex.getMostSpecificCause(
    Note over Controller,Service: Source branch: if from.isBefore(today
    Note over Controller,Service: Source branch: if history.stream().anyMatch(row -> row.data().active() && !start.isBefore(row.data().effectiveFrom()
    Note over Controller,Service: Source branch: if id!=null
    Note over Controller,Service: Source branch: if input.sourceKind()==SourceKind.PUBLISHED && input.sourceUrl()==null
    Note over Controller,Service: Source branch: if old.effectiveFrom().equals(input.effectiveFrom())
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
