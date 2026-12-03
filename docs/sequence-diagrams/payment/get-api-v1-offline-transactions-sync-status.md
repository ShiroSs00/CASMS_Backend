# GET /api/v1/offline-transactions/sync-status

```mermaid
sequenceDiagram
    title GET /api/v1/offline-transactions/sync-status — InternationalCruisePaymentController.getOfflineSyncStatus
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /api/v1/offline-transactions/sync-status + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getOfflineSyncStatus(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.getOfflineSyncStatus()

    Note over Controller,Service: Source branch: if accountId != null
    Note over Controller,Service: Source branch: if batchId != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: OfflineSyncLogRepository.findByBatchIdOrderBySyncedAtAsc()
            Service->>Repository: OfflineSyncLogRepository.findByOnboardAccount_OnboardAccountIdOrderBySyncedAtDesc()
            Service->>Repository: OfflineSyncLogRepository.findTop100ByOrderBySyncedAtDesc()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
