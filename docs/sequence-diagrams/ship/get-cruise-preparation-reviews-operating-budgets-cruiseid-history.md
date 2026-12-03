# GET /cruise-preparation-reviews/operating-budgets/{cruiseId}/history

```mermaid
sequenceDiagram
    title GET /cruise-preparation-reviews/operating-budgets/{cruiseId}/history — CruisePreparationReviewController.budgetHistory
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePreparationReviewController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-preparation-reviews/operating-budgets/{cruiseId}/history + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke budgetHistory(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: preparation.operatingBudgetHistory()

    Note over Controller,Service: Source branch: if !permitted(actor, false)
    Note over Controller,Service: Source branch: if !submissionScope(cruise, actor) && !(permitted(actor, false) && (review.revision() > 0 || planReview(cruiseId).revision() > 0))
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
