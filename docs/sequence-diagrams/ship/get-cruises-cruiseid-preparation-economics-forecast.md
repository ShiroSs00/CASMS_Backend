# GET /cruises/{cruiseId}/preparation/economics-forecast

```mermaid
sequenceDiagram
    title GET /cruises/{cruiseId}/preparation/economics-forecast — CruisePreparationController.economicsForecast
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePreparationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruises/{cruiseId}/preparation/economics-forecast + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke economicsForecast(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: preparationService.economicsForecast()

    Note over Controller,Service: Source branch: for var sRow : supplyRows
    Note over Controller,Service: Source branch: if !submissionScope(cruise, actor) && !(permitted(actor, false) && (review.revision() > 0 || planReview(cruiseId).revision() > 0))
    Note over Controller,Service: Source branch: if amt != null) supplyFixedVnd = supplyFixedVnd.add(amt
    Note over Controller,Service: Source branch: if missingCnt > 0 || !"VND".equals(cur)
    Note over Controller,Service: Source branch: if supplyIncomplete || !"VND".equals(rs.getString(7)) || !"DOMESTIC".equals(rs.getString(8)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
