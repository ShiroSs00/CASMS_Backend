# POST /cruise-plans/{cruiseId}/{action:submit|withdraw}

```mermaid
sequenceDiagram
    title POST /cruise-plans/{cruiseId}/{action:submit|withdraw} — CruiseMainflowController.submit
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-plans/{cruiseId}/{action:submit|withdraw} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke submit(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.transition()
        Note over Service,DB: SUBMIT khoá chuyến rồi đọc giá phòng và căn cứ hiện tại; proposal lỗi thời trả PLAN_INCOMPLETE (422).

    Note over Controller,Service: Source branch: if !"APPROVE".equals(action
    Note over Controller,Service: Source branch: if !"SUBMITTED".equals(before) && !reopening) throw conflict(
    Note over Controller,Service: Source branch: if !"SUBMITTED".equals(before)) throw conflict(
    Note over Controller,Service: Source branch: if !"[]".equals(visits)) out.put("destinationVisits", json(visits)
    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(guidance)) b.add("GUIDANCE_PUBLICATION_REQUIRED"
    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(onboard)) b.add("ONBOARD_STAFF_REQUIRED"
    Note over Controller,Service: Source branch: if !Objects.equals(r.get("fingerprint"), hash(snapshot)
    Note over Controller,Service: Source branch: if !Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(before)
    Note over Controller,Service: Source branch: if !Set.of("PENDING_APPROVAL", "APPROVED"
    Note over Controller,Service: Source branch: if !approved(id, r)) b.add("PLAN_APPROVAL_REQUIRED"
    Note over Controller,Service: Source branch: if !blockers.isEmpty()
    Note over Controller,Service: Source branch: if !operational.isReady()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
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
    Client->>Security: POST /cruise-plans/{cruiseId}/{action:submit|withdraw}
    Security->>Controller: Existing authentication and effective authorization
    Controller->>Service: submit request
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

## Bàn giao trực tiếp theo vai trò

CRM nộp hồ sơ với revision và fingerprint hiện hành. Sau các kiểm tra kế hoạch, cùng giao dịch khóa chuyến và yêu cầu nhân sự. V2 kiểm tra HR đã bàn giao, phương án tàu còn hiệu lực và đủ người, ghi PLANNER_CONFIRMED và sự kiện nhân sự, rồi lưu hồ sơ SUBMITTED. Hồ sơ unified thiếu yêu cầu nhân sự trả STAFFING_ASSIGNMENT_REQUIRED. Nếu giao dịch lỗi, không chuyển trạng thái nào.

[Sơ đồ bàn giao](../SHIP-STAFFING-HANDOFF.md).

## Yêu cầu mới HR trước Ship

CRM nộp yêu cầu mới sau SHIP_REVIEWED. Kiểm fingerprint và revision hiện hành rồi ghi PLANNER_CONFIRMED trong giao dịch nộp hồ sơ. Thông báo OPS theo phân công chuyến.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

Thông báo theo vai trò toàn hệ thống chỉ áp dụng cho luồng cũ. Với yêu cầu mới, staffing gửi thông báo theo chuyến. Khi từ chối, hồ sơ gửi thông báo tới người đã nộp.

## Phiên bản giá READY

CRM nộp với giá READY đủ điều kiện. Thu hồi hồ sơ giữ giá READY để tiếp tục chỉnh sửa.

Fingerprint hồ sơ gồm ID các phiên bản văn bản đã gắn và nội dung, revision của quy định riêng nếu có.

### Phương án nhân sự trong hồ sơ V3

Khi CRM điều phối gửi hồ sơ, cùng transaction khóa hồ sơ nhân sự liên quan, kiểm tra trạng thái Ship đã xác nhận, fingerprint phương án tàu và bảo hiểm BASELINE theo chương trình hiện tại. Lỗi xác thực trả 403 hoặc 409 và rollback. Hồ sơ đủ điều kiện chuyển staffing sang `PLANNER_CONFIRMED` và thông báo OPS được phân công. Các blocker thương mại của hồ sơ vẫn áp dụng.

Giá phòng nhập theo loại, số đêm, tàu và mức tham chiếu được đưa vào snapshot hồ sơ khi đã lưu.

Khi nộp, backend kiểm tra căn cứ của giá phòng đề xuất trước khi lưu snapshot. Nếu giá lệch tàu, số đêm hoặc giá tham chiếu, phản hồi 422 kèm `CABIN_RATE_PROPOSAL_STALE` trong danh sách blocker. Snapshot hợp lệ gồm tỷ lệ điều chỉnh.

Khi nộp hồ sơ V3 mới, backend lưu `roomRatesV3` vào snapshot. Thiếu căn cứ giá hợp lệ trả 422 với blocker `CABIN_RATE_BASIS_MISSING`.

### Phạm vi mở bán CABIN_ONLY V3

CRM gửi `saleScope: "CABIN_ONLY"` khi trình mới hồ sơ V3 VND và danh sách fare đã chọn trống. Backend khóa chuyến, kiểm tra revision/fingerprint cùng các điều kiện chung, ghi `plannedSaleScope` trong snapshot. Có lựa chọn fare trả `CABIN_ONLY_FARE_SELECTION_NOT_ALLOWED`. Nếu không gửi scope, trình theo luồng fare hiện có.

Hồ sơ V3 mới ghi `programSalePricesV3` theo mã lịch dịch vụ, hoạt động và tour bờ còn hiệu lực. Snapshot lưu số tiền, tiền tệ và đơn vị bán. Fingerprint đối chiếu căn cứ này trước khi duyệt và mở bán. Hồ sơ đã nộp trước thay đổi tiếp tục dùng định dạng snapshot đã lưu.
