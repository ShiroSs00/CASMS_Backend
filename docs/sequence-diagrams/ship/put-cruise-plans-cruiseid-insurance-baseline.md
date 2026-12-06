# PUT /cruise-plans/{cruiseId}/insurance/baseline

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/insurance/baseline — CruiseInsuranceController.confirm
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseInsuranceController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/insurance/baseline + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke confirm(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.confirm()

    Note over Controller,Service: Source branch: if !fingerprint.equals(input.expectedFingerprint()) || view(cruise,fingerprint).revision()!=input.expectedRevision()
    Note over Controller,Service: Source branch: if !handoffs.asmHandoffCompleted(cruise) || !handoffs.canChange(cruise)
    Note over Controller,Service: Source branch: if eligible.isEmpty() || window.start()==null || window.end(
    Note over Controller,Service: Source branch: if serviceSupply != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
