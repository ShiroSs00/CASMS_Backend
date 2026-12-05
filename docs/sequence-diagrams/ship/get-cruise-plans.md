# GET /cruise-plans

```mermaid
sequenceDiagram
    title GET /cruise-plans — CruiseMainflowController.queue
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke queue(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.queue()


        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```

## CASMS-75 behavior change

Draft create/update and feasibility checks retain calendar/day validation in ship timezone without full activity coverage. Submit/approve/publish call shared program completeness; mainflow plan/ready blockers and transition responses reflect current issues. Direct itinerary transitions serialize via Cruise then Itinerary locks. Departmental submissions remain independent. Existing maker-checker, pricing, readiness, state/revision checks and response shape remain; incomplete operations submission is 422 and no state is advanced.

Reviewed delta only; full shared flow and important branches: [ITINERARY-PROGRAM-FLOWS.md](../ITINERARY-PROGRAM-FLOWS.md). Permission evidence: `authenticated (SecurityConfig anyRequest); no handler authority annotation` (also see class annotations and central review).

```mermaid
sequenceDiagram
    actor Client
    participant Security as Spring Security
    participant Controller as CruiseMainflowController
    participant Service as Application service / policy
    participant Repository as JDBC / JPA repository
    participant DB as PostgreSQL
    Client->>Security: GET /cruise-plans
    Security->>Controller: Existing authentication and effective authorization
    Controller->>Service: queue request
    Service->>Service: Retain existing rules; collect current completeness issues at operations boundary
    Service->>Repository: Bound reads of programs/stops/areas/destinations/supplier; transition writes only if all gates pass
    Repository->>DB: Read or mutate in declared transaction
    alt Validation, authorization, revision or integrity failure
        Service-->>Client: Existing 400 / 401 / 403 / 404 / 409 / 422; mutation rolls back
    else Valid operation
        DB-->>Service: Current result / committed mutation
        Service-->>Controller: Existing DTO or documented new program response
        Controller-->>Client: HTTP success
    end
```

## Department submission

The CRM workspace offers dossier submission for pending CRM-owned sections. SHIP and OPS submit their assigned sections separately. See [preparation review](../CRUISE-PREPARATION-REVIEW-FLOWS.md).

## Phạm vi xét duyệt

Hồ sơ HR trước Ship giới hạn xét duyệt trong phạm vi OPS được phân công. Snapshot gửi CRM loại trường vị trí và định danh phân công khi trả về. Snapshot lưu và fingerprint giữ cấu trúc hiện hành.

Danh sách hồ sơ dùng chung dữ liệu với chi tiết. `planBlockers` có thể chứa `CABIN_RATE_PROPOSAL_STALE` nếu giá đề xuất của loại cabin hiện có lệch tàu, số đêm hoặc giá tham chiếu.

Kiểm tra hồ sơ V3 mới tính cả căn cứ giá phòng trong fingerprint. Hồ sơ đã nộp trước khi có `roomRatesV3` tiếp tục dùng định dạng fingerprint tương thích.
