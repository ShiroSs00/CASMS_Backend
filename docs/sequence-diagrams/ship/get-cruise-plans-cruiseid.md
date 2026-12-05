# GET /cruise-plans/{cruiseId}

```mermaid
sequenceDiagram
    title GET /cruise-plans/{cruiseId} — CruiseMainflowController.get
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans/{cruiseId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke get(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.get()

    Note over Controller,Service: Source branch: for String table : List.of("Cabin", "Deck", "ShipRegulation")
    Note over Controller,Service: Source branch: for String table : List.of("CruiseStaff", "CruisePreparationSection", "CruiseRegulation")
    Note over Controller,Service: Source branch: for var row : activities) collectProgramIssues(issues, row, "ACTIVITY"
    Note over Controller,Service: Source branch: for var row : excursions) collectProgramIssues(issues, row, "EXCURSION"
    Note over Controller,Service: Source branch: if !"[]".equals(visits)) out.put("destinationVisits", json(visits)
    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(guidance)) b.add("GUIDANCE_PUBLICATION_REQUIRED"
    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(onboard)) b.add("ONBOARD_STAFF_REQUIRED"
    Note over Controller,Service: Source branch: if !approved(id, r)) b.add("PLAN_APPROVAL_REQUIRED"
    Note over Controller,Service: Source branch: if !operational.isReady()
    Note over Controller,Service: Source branch: if !planIssues.isEmpty()) actions.remove("APPROVE"
    Note over Controller,Service: Source branch: if "APPROVED".equals(status(r)) && (!b.isEmpty() || pricingReturned(id))
    Note over Controller,Service: Source branch: if "SUBMITTED".equals(status(r))
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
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
    Client->>Security: GET /cruise-plans/{cruiseId}
    Security->>Controller: Existing authentication and effective authorization
    Controller->>Service: get request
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

Yêu cầu nhân sự mới nhất được xác định theo requested_at rồi request_id. Truy vấn loại yêu cầu đã hủy hoặc trả lại.

## Phạm vi xét duyệt

Hồ sơ HR trước Ship giới hạn xét duyệt trong phạm vi OPS được phân công. Snapshot gửi CRM loại trường vị trí và định danh phân công khi trả về. Snapshot lưu và fingerprint giữ cấu trúc hiện hành.

Fingerprint hồ sơ gồm ID các phiên bản văn bản đã gắn và nội dung, revision của quy định riêng nếu có.


Giới hạn bán tách số khách và số cabin; tồn cabin vẫn dùng chung. [Luồng giới hạn](../cruisepackage/put-cruise-cruiseid-cruise-package-offers-offerid-sale-caps.md).

Giá phòng nhập theo loại, số đêm, tàu và mức tham chiếu được đưa vào snapshot hồ sơ khi đã lưu.

Snapshot đã nộp có `roomPriceProposals` khi có giá đề xuất cho loại cabin trên tàu. Các trường `adjustment_percent` và `stale` đi cùng giá, lý do và revision. `planBlockers` báo `CABIN_RATE_PROPOSAL_STALE` theo căn cứ hiện tại.

`submittedSnapshot.roomRatesV3` gồm một dòng cho mỗi loại cabin có trên tàu, giá phòng/chuyến VND, số đêm và nguồn `REFERENCE` hoặc `PROPOSAL`.

Hồ sơ V3 mới ghi `programSalePricesV3` theo mã lịch dịch vụ, hoạt động và tour bờ còn hiệu lực. Snapshot lưu số tiền, tiền tệ và đơn vị bán. Fingerprint đối chiếu căn cứ này trước khi duyệt và mở bán. Hồ sơ đã nộp trước thay đổi tiếp tục dùng định dạng snapshot đã lưu.
