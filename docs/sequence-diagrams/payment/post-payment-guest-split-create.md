# POST /payment/guest/split/create

```mermaid
sequenceDiagram
    title POST /payment/guest/split/create — GuestPaymentExperienceController.createGroupSplit
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as GuestPaymentExperienceController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /payment/guest/split/create + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createGroupSplit(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: guestPaymentExperienceService.createGroupSplitPayment()


        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
