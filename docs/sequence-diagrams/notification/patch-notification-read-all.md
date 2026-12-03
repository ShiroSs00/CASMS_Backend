# PATCH /notification/read-all

```mermaid
sequenceDiagram
    title PATCH /notification/read-all — NotificationController.markAllRead
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as NotificationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PATCH /notification/read-all + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke markAllRead(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.markAllRead()

    Note over Controller,Service: Source branch: for Notification item : unreadItems
    Note over Controller,Service: Source branch: if !unreadItems.isEmpty()
    Note over Controller,Service: Source branch: if TransactionSynchronizationManager.isSynchronizationActive()
    Note over Controller,Service: Source branch: if principal == null || principal.getUserId() == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: NotificationRepository.findByRecipientUserUserIdAndReadAtIsNull()
            Service->>Repository: NotificationRepository.saveAll()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
