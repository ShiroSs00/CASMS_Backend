# DELETE /ports/{portId}/unused

```mermaid
sequenceDiagram
    title DELETE /ports/{portId}/unused — PortController.deleteUnused
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as PortController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: DELETE /ports/{portId}/unused + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke deleteUnused(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.deleteUnused()

    Note over Controller,Service: Source branch: if portRepository.hasDirectoryReferences(portId) || portRepository.hasPortFeeHistory(portId)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: PortRepository.delete()
            Service->>Repository: PortRepository.deleteServedDestinations()
            Service->>Repository: PortRepository.deleteUnusedPortFeeDefaults()
            Service->>Repository: PortRepository.hasDirectoryReferences()
            Service->>Repository: PortRepository.hasPortFeeHistory()
            Service->>Repository: PortRepository.lockDirectory()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
