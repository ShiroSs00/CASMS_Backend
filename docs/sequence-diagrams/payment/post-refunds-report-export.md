# POST /refunds/report/export

```mermaid
sequenceDiagram
    title POST /refunds/report/export — RefundReportingController.exportForWeb
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as RefundReportingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /refunds/report/export + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke exportForWeb(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: reports.csv()

    Note over Controller,Service: Source branch: for var row : totals(from, until)
    Note over Controller,Service: Source branch: if !actor.hasAuthority("REPORT_GENERATE")) throw new AccessDeniedException("Không có quyền xuất báo cáo."
    Note over Controller,Service: Source branch: if actor == null || actor.getUserId() == null || !actor.hasRole(Role.FINANCE_OFFICER
    Note over Controller,Service: Source branch: if from == null || until == null || !from.isBefore(until
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: AuditRepository.saveAndFlush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
