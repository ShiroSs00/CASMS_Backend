# PUT /cruise-plans/{cruiseId}/cruise-packages

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/cruise-packages — CruiseMainflowController.selectPackages
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/cruise-packages + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke selectPackages(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: selections.save()

    Note over Controller,Service: Source branch: for var choice : input.selections()
    Note over Controller,Service: Source branch: if !ids.add(choice.offerId()) || !packages.validPlanChoice(cruiseId, choice.offerId(), choice.priceRevisionId())
    Note over Controller,Service: Source branch: if !plans.usesUnifiedPackages(cruiseId)
    Note over Controller,Service: Source branch: if revision(cruiseId) != input.expectedSelectionRevision()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```

## Phiên bản giá READY

Kiểm phiên bản giá READY hiện hành thuộc gói, chuyến, tiền tệ và cấu hình trước khi lưu lựa chọn.
