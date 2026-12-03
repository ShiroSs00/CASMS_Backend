# POST /cruise-package-templates/with-version

```mermaid
sequenceDiagram
    title POST /cruise-package-templates/with-version — CruisePackageController.createWithVersion
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-package-templates/with-version + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createWithVersion(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.createWithVersion()

    Note over Controller,Service: Source branch: for CabinType cabinType : input.cabinTypes()
    Note over Controller,Service: Source branch: for var benefit:input.benefits()
    Note over Controller,Service: Source branch: for var inputBenefit:input.benefits()
    Note over Controller,Service: Source branch: if !references.add(benefit.resourceType()+":"+benefit.resourceId())
    Note over Controller,Service: Source branch: if benefit.inclusion()==Inclusion.LIMITED_INCLUDED&&benefit.quantityLimit()==null
    Note over Controller,Service: Source branch: switch inputBenefit.resourceType()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
