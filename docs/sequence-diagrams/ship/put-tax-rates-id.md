# PUT /tax-rates/{id}

```mermaid
sequenceDiagram
    title PUT /tax-rates/{id} — PassengerChargeCatalogController.updateTax
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as PassengerChargeCatalogController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /tax-rates/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateTax(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: catalog.saveTax()

    Note over Controller,Service: Source branch: if !active && oldActive && from.isBefore(today)
    Note over Controller,Service: Source branch: if !nextFrom.isAfter(from) || nextFrom.isBefore(LocalDate.now(DepartureChargeResolver.VIETNAM))
    Note over Controller,Service: Source branch: if !sameTax(old,input)) throw versionRequired(
    Note over Controller,Service: Source branch: if before==null || today.isBefore(before)) updatePeriod(table,key,id,today,true
    Note over Controller,Service: Source branch: if ex.getMostSpecificCause(
    Note over Controller,Service: Source branch: if from.isBefore(today
    Note over Controller,Service: Source branch: if id!=null
    Note over Controller,Service: Source branch: if old.effectiveFrom().equals(input.effectiveFrom())
    Note over Controller,Service: Source branch: if oldActive!=active || !java.util.Objects.equals(requestedEnd,before)
    Note over Controller,Service: Source branch: if oldEnd==null || nextFrom.isBefore(oldEnd)) updatePeriod(table,key,id,nextFrom,active
    Note over Controller,Service: Source branch: if to!=null && !from.isBefore(to)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
