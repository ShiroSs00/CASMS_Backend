# GET /payment/sepay/reconciliation

```mermaid
sequenceDiagram
    title GET /payment/sepay/reconciliation — SepayController.listReconciliationTransactions
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SepayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /payment/sepay/reconciliation + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke listReconciliationTransactions(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: reconciliationService.list()

    Note over Controller,Service: Source branch: if bookingId != null
    Note over Controller,Service: Source branch: if cleanSearch != null
    Note over Controller,Service: Source branch: if includeAudit && tx.getId() != null
    Note over Controller,Service: Source branch: if reconciliationStatus != null
    Note over Controller,Service: Source branch: if status != null
    Note over Controller,Service: Source branch: if tx.getExpectedAmount() != null && tx.getTransferAmount() != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: SepayTransactionRepository.countByReconciliationStatus()
            Service->>Repository: SepayTransactionRepository.countByStatus()
            Service->>Repository: SepayTransactionRepository.findAll()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
