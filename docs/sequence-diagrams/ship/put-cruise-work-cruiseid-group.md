# PUT /cruise-work/{cruiseId}/{group}

```mermaid
sequenceDiagram
    title PUT /cruise-work/{cruiseId}/{group} — CruiseWorkHandoffController.respond
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseWorkHandoffController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-work/{cruiseId}/{group} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke respond(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.respond()

    Note over Controller,Service: Source branch: for StaffingRecipient recipient : recipients
    Note over Controller,Service: Source branch: if !canChange(id)) throw conflict("HANDOFF_TOUR_LOCKED", "Tour đã được gửi xét duyệt hoặc không còn chỉnh sửa được."
    Note over Controller,Service: Source branch: if !issues.isEmpty()
    Note over Controller,Service: Source branch: if !recipients.isEmpty()
    Note over Controller,Service: Source branch: if (action == Action.RETURN || group == Group.ASM && action == Action.COMPLETE
    Note over Controller,Service: Source branch: if action == Action.ACCEPT && group != Group.ASM) throw denied(
    Note over Controller,Service: Source branch: if changed != 1) throw conflict("HANDOFF_CHANGED", "Yêu cầu đã thay đổi hoặc do chính bạn gửi. Tải lại để kiểm tra."
    Note over Controller,Service: Source branch: if group == Group.ASM && action == Action.COMPLETE
    Note over Controller,Service: Source branch: if group == Group.ASM ? !asm(actor) : !ship(actor)) throw denied(
    Note over Controller,Service: Source branch: if group == Group.SHIP && !assignedShip(cruiseId, actor)) throw denied(
    Note over Controller,Service: Source branch: if notificationService != null
    Note over Controller,Service: Source branch: if packageCoverage != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
