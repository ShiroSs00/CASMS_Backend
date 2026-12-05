# POST /cruise-plans/{cruiseId}/{action:approve|reject|request-revision}

```mermaid
sequenceDiagram
    title POST /cruise-plans/{cruiseId}/{action:approve|reject|request-revision} — CruiseMainflowController.review
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-plans/{cruiseId}/{action:approve|reject|request-revision} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke review(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.transition()
        Note over Service,DB: APPROVE khoá chuyến và đối chiếu giá phòng trong fingerprint; fingerprint lệch trả 409 trước khi ghi quyết định.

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
    Client->>Security: POST /cruise-plans/{cruiseId}/{action:approve|reject|request-revision}
    Security->>Controller: Existing authentication and effective authorization
    Controller->>Service: review request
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

Khi duyệt, chọn yêu cầu nhân sự còn hiệu lực mới nhất theo requested_at, rồi lấy khóa và áp dụng quy tắc phê duyệt trong giao dịch.

## Bàn giao trực tiếp theo vai trò

OPS xử lý hồ sơ đã SUBMITTED. APPROVE vẫn duyệt staffing cùng giao dịch và giữ SET_READY và mở bán là hai thao tác riêng. REQUEST_REVISION yêu cầu lý do, đưa hồ sơ về REVISION_REQUESTED và yêu cầu nhân sự V2 về HR_SUBMITTED trong cùng giao dịch. Giữ các phân công HR, xóa dấu phê duyệt và ghi lý do vào StaffingDecision để CRM xem lại hoặc trả HR sửa.

[Sơ đồ bàn giao](../SHIP-STAFFING-HANDOFF.md).

## Yêu cầu mới HR trước Ship

Yêu cầu mới giới hạn quyết định cho OPS được HR phân công. OPS ngoài phạm vi nhận STAFFING_OPS_SCOPE_FORBIDDEN trước khi ghi quyết định.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

Thông báo theo vai trò toàn hệ thống chỉ áp dụng cho luồng cũ. Với yêu cầu mới, staffing gửi thông báo theo chuyến. Khi từ chối, hồ sơ gửi thông báo tới người đã nộp.

## Phiên bản giá READY

Trong giao dịch phê duyệt hồ sơ, OPS chuyển đúng phiên bản READY đã chọn sang APPROVED. Lỗi maker-checker, revision hoặc dữ liệu hoàn tác giao dịch. Mở bán vẫn là thao tác riêng.

Fingerprint hồ sơ gồm ID các phiên bản văn bản đã gắn và nội dung, revision của quy định riêng nếu có.


Giới hạn bán tách số khách và số cabin; tồn cabin vẫn dùng chung. [Luồng giới hạn](../cruisepackage/put-cruise-cruiseid-cruise-package-offers-offerid-sale-caps.md).

### Duyệt hồ sơ V3

OPS được phân công duyệt hồ sơ đã nhận. Trong transaction duyệt, backend kiểm tra phân công, độc lập người duyệt, fingerprint phương án tàu và bảo hiểm BASELINE hiện tại trước khi lưu `OPS_APPROVED` cùng lịch sử và revision. Yêu cầu chỉnh sửa đưa staffing về `SHIP_REVIEWED`; approval riêng biệt với READY. READY còn kiểm tra thuyền trưởng, thủy thủ và buồng phòng từ hợp đồng cung ứng đủ điều kiện trong toàn bộ chuyến.

Giá phòng nhập theo loại, số đêm, tàu và mức tham chiếu được đưa vào snapshot hồ sơ khi đã lưu.

Khi duyệt, backend tính lại fingerprint cùng bằng chứng giá phòng và trạng thái `stale`. Căn cứ thay đổi sau khi nộp khiến fingerprint lệch, trả 409 `READINESS_FINGERPRINT_STALE` hoặc `PLAN_SNAPSHOT_STALE`. Tỷ lệ điều chỉnh được lưu trong snapshot của hồ sơ đã nộp.

Duyệt trong transaction hồ sơ và đối chiếu căn cứ giá V3. Snapshot đã duyệt là nguồn giá công khai theo cabin type. Hồ sơ đã nộp trước đó dùng fingerprint tương thích.

### Phạm vi mở bán CABIN_ONLY V3

Hồ sơ room-only lấy phạm vi từ snapshot đã trình, đối chiếu fingerprint, duyệt điều khoản thuế/phí và staffing theo quy trình hiện hành. Không có giá/gói fare cần chuyển sang APPROVED. Một lần trình mới sau trả chỉnh sửa cần chọn lại scope.

Hồ sơ V3 mới ghi `programSalePricesV3` theo mã lịch dịch vụ, hoạt động và tour bờ còn hiệu lực. Snapshot lưu số tiền, tiền tệ và đơn vị bán. Fingerprint đối chiếu căn cứ này trước khi duyệt và mở bán. Hồ sơ đã nộp trước thay đổi tiếp tục dùng định dạng snapshot đã lưu.
