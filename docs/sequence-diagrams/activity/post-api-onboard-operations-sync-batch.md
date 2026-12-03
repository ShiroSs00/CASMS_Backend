# POST /api/onboard-operations/sync/batch

```mermaid
sequenceDiagram
    title POST /api/onboard-operations/sync/batch — OnboardOperationController.triggerSync
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as OnboardOperationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/onboard-operations/sync/batch + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke triggerSync(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: operationService.syncPendingOfflineTransactions()

    Note over Controller,Service: Source branch: for OnboardTransaction tx : pendingList
    Note over Controller,Service: Source branch: if pendingList.isEmpty()
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: OnboardTransactionRepository.saveAll()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
