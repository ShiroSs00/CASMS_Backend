# Báo cáo triển khai Backend

## Git và baseline

GitHub refs/heads/main trả SHA 587fa4af37951f27acbbdb9f5fe33e95c0512716. Lần kết nối trong sandbox offline thất bại. Lệnh xác minh và clone đã chạy qua quyền kết nối GitHub được duyệt. Checkout độc lập là .casms-main-587fa4af. Checkout gốc 46fc5b6a0475f3ae77c1e1487f81785d50359ff0 giữ các chỉnh sửa có sẵn. Thư mục clone xuất hiện như một mục untracked trong checkout gốc.

## Hai commit riêng

| Commit | Đã đối chiếu | Quyết định |
|---|---|---|
| 0f86a171 | Program check, batch supplement, DTO, tests và tài liệu đã có bản tích hợp b4df5e6 trên main. | Dựa trên hành vi hiện tại của main. |
| 46fc5b6a | Bỏ bước Ship xác nhận lần hai trong V2 đã có trên main, gồm V22/V173. Một phần logic local áp dụng creator chưa kiểm active/current role và bỏ các action LEGACY. V18/V168 ở cả hai nhánh đã mang hai nội dung khác nhau. | Giữ migration main và đường LEGACY. Dùng lại các quyết định nghiệp vụ phù hợp qua patch hẹp. |

## Kiểm tra baseline

- Trình kiểm tra sequence trên main ghi 109 route và 545 sơ đồ còn thiếu, 0 route lỗi thời và 0 lỗi cấu trúc Mermaid. Checkout gốc ghi 98/150.
- Java 21.0.11 có sẵn. Main không có Maven Wrapper, sử dụng Maven cài sẵn và profile junit. PostgreSQL QA là PostgreSQL 16 trong container riêng trên loopback.
- Kiểm tra tĩnh xác định các lỗi còn lại về nguồn quyền Ship Manager, thông báo yêu cầu HR gán Ship Manager, điều kiện OPS ở bước HR và gate binding. Các quan sát này có bằng chứng tại source, còn trạng thái nghiệm thu theo ca kiểm trong ma trận.
- Main đã có assess cabin tự động, đường V2 từ SHIP_CHECKED sang SENT_TO_HR và đánh giá PLANNED trong package eligibility. Cần kiểm thử các điều kiện cụ thể trước khi xác nhận toàn bộ AC.

## Thay đổi Backend

- ShipManagementScope gom điều kiện tàu, tài khoản ACTIVE, role SHIP_MANAGER hiện hành và quan hệ quản lý tàu theo domain. CruiseWorkHandoffService, StaffingWorkflowService, CruisePlanOperationsAccess, CruisePreparationService và CruiseServiceLocationService dùng điều kiện này ở các điểm chuẩn bị/placement đã sửa. Đã bỏ fallback báo HR gán quản lý và bỏ gate gán OPS trước HR_SUBMITTED. Quyền và phê duyệt OPS ở bước tương ứng.
- CruisePackageProgramPresence và CruiseWorkHandoffService bỏ gate binding khi ASM hoàn tất. Create/upgrade không chặn vì OPTIONAL thiếu tour. Các endpoint binding cũ và dữ liệu mua tiếp tục phục vụ tương thích. Eligibility và entitlement theo nguồn hiện có vẫn được sử dụng.
- FixedServiceSlotController và FixedServiceSlotService bổ sung list, preview, generate và booking-status. Dùng window có sẵn và tạo ServiceSchedule DRAFT. Duration/capacity phải dương khi catalog bật đặt trước. Sinh dùng khóa chuyến cùng khóa khung, kiểm overlap và có unique index. ServiceRequestService thêm guard phase và thời hạn cho lượt sinh.
- Flyway V26 và V176 bổ sung khóa ngoại/index và loại lượt sinh khỏi nguồn lịch nhân sự cũ. Thay đổi là schema tiến về trước, các checksum migration cũ được giữ.
- Tài liệu sequence dùng generator repo để điền trace còn thiếu, giữ các mô tả đã có và bổ sung kiểm tra tay cho các flow thay đổi. Các trace tự sinh còn trạng thái chờ rà nghiệp vụ. Checker pass 863 route.

## Bằng chứng PostgreSQL

- PostgreSQL 16.15 trong container QA loopback. Lần baseline chạy 87 test, 0 failures, 18 errors, 0 skips. 18 lỗi có chung nguyên nhân JWT secret QA chưa cấu hình. Flyway legacy đã tới V175.
- Lần chạy kế tiếp áp dụng V176. Đọc lại từ kết nối psql riêng thấy V168, V173, V175, V176 đều success và đúng một index uq_service_schedule_operational_window_start. Bộ kiểm checksum có 3 test pass trong lần này.
- Đường cài mới chạy Flyway trên database thứ hai trong cùng container QA. Kết quả immutable migration runner ghi executed=25, version=26, validation=true.
- Fixture UxScheduledRequestTest đã được cập nhật theo điều kiện passenger active, giờ và request hiện tại. Lần test trước cập nhật fixture ghi 111 test, 5 failures, 19 errors, 0 skips. Trong số này có 18 lỗi JWT, 5 kết quả đỏ ở UxScheduledRequestTest và một mock staffing còn phụ thuộc SQL cũ.

## Phạm vi cần hoàn tất

- Chưa có đủ bằng chứng độc lập hậu giao dịch cho rollback sau khi gắn mapping và đua chỗ cuối. Chưa nghiệm thu toàn tuyến bằng cùng một cruise fixture từ ASM đến OPS và hành khách.
- Model hiện chặn mở slot chồng lấn khi chung hoặc thiếu placement xác định. Chưa có định lượng pool thiết bị/nhân sự đa khu vực. Chưa có đổi giờ đặt đã lưu, tái sinh sau thay đổi cấu hình có lịch cũ, hoặc kiểm ghi nhận hết hạn đồng thời.
- Không tái hiện lỗi coverage lịch sử theo trace gốc. Checklist permission, lifecycle, giá và entitlement vẫn có nhánh chưa kiểm đủ theo ma trận.
- Đã đối chiếu các prompt phụ 04, 06, 08, 09 ở Downloads theo phạm vi BE. Ma trận liệt kê tập AC ở mục 11 của prompt tổng hợp, với trạng thái từng mục. Chưa đối chiếu đầy đủ toàn bộ catalog 55 AC.
- FE kiểm tra source từ GitHub, chưa có checkout FE tại các vị trí đã tìm để đối chiếu git status trước/sau. Không có chỉnh sửa, commit, push, merge, deploy hoặc chạy UI phía FE.
- Vai trò đã thực hiện gồm BA xác minh scope và migration, Backend triển khai slot và tài liệu liên quan, QA rà source và nguyên nhân lỗi test, phiên chính đối chiếu Git, triển khai staffing/package, chạy kiểm thử và tổng hợp.
- Quyền OPS mới gồm thao tác với lượt đặt trên khung đã có. Quyền tạo/sửa khung vận hành gốc còn theo workflow chuẩn bị hiện hữu.

## Kết quả thực chạy theo tính năng

- Ca PostgreSQL fixedServiceSlotsGenerateDraftAndReuseStoredIds trả 14 lượt DRAFT và 42 chỗ từ dữ liệu 08:00–22:00, duration 60, capacity 3. Đọc lại 14 dòng ServiceSchedule theo window ID và so đúng ID sau generate lần hai. Gọi mở lượt trong DRAFT bị từ chối bằng FIXED_SLOT_NOT_BOOKABLE. Ca này chạy trong transaction fixture. Readback riêng của index Flyway được ghi ở trên.
- Ca staffingV2ShipsWithoutServiceAreasAndTechnicalApprovalHasItsOwnRevision đi qua hồ sơ có người sở hữu tàu ACTIVE đúng role, không tạo CruiseStaff SHIP_MANAGER cho chuyến đó. Manager không có scope không thấy request trong inbox. MockMvc review-details dùng JWT. Ca kiểm SHIP_CHECKED → SENT_TO_HR → HR_SUBMITTED → PLANNER_CONFIRMED → OPS_APPROVED.
- Kết quả có JWT trước khi đồng bộ nốt hai kỳ vọng test là 113 test, 2 failures, 0 errors, 0 skips. Một kỳ vọng cũ bắt boong mới cho phép đề xuất, một kỳ vọng cũ từ chối giá danh mục VND. Hai ca được sửa để giữ hợp đồng boong tùy chọn và snapshot VND mà main đã hỗ trợ.
- Giới hạn một lần preview/generate là 500 lượt cho mỗi khung. Nếu đạt giới hạn này response báo FIXED_SLOT_BATCH_LIMIT và OPS chia khung thành các đợt nhỏ hơn.
- Không tìm thấy REQUIREMENTS_ACCEPTANCE_CATALOG.json/csv ở thư mục chứa các prompt đã cung cấp. Danh sách đã xác minh có 50 ID thuộc prompt tổng hợp.

## Kết quả bộ regression chính

Maven hoàn tất exit 0 trên checkout độc lập, 113 tests, 0 failures, 0 errors và 0 skips, gồm 38 ca của ItineraryProgramsPostgresIntegrationTest. JAVA_HOME và Maven lấy từ môi trường cài sẵn. JWT ngẫu nhiên chỉ dùng trong process test.

```powershell
mvn -B -Pjunit '-Dtest=ItineraryProgramsPostgresIntegrationTest,CruiseWorkHandoffServiceTest,CruisePackageProgramTest,ShoreExcursionServiceTest,StaffingWorkflowServiceTest,FixedServiceSlotServiceTest,MigrationChecksumLockTest,ServiceScheduleEditingTest,UxScheduledRequestTest' test
python scripts/sequence_docs.py --check
git diff --check
```

Ví dụ bằng chứng API đã lược định danh và chỉ giữ trường được assert

- GET /cruises/staffing-requests/{requestId}/review-details với JWT QA của quản lý hợp lệ trả HTTP 200 và data.shipPlanReady=true.
- GET /cruise/{cruiseId}/service-locations khi tàu chưa có boong trả HTTP 200, data.deckBlocker=SHIP_DECK_REQUIRED và data.canPropose=true. Cảnh báo boong không chặn đề xuất không có boong.
- PostgreSQL readback theo operational_window_id ghi count=14 ngay sau generate. Đây là dữ liệu fixture cùng giao dịch. Đọc riêng PostgreSQL cho migration kiểm sample cấu trúc và index, không chứa dữ liệu khách.

Inventory baseline thiếu route đang có trong source. Một phần file generator còn bị quy tắc .gitignore chặn. Đã bổ sung trace bằng script hiện hành, giữ các sơ đồ viết tay và mở allowlist cho Markdown/Mermaid. Checker đạt 863 route và cấu trúc file trong lần chạy sau sửa.

HEAD của checkout độc lập sau công việc vẫn là 587fa4af37951f27acbbdb9f5fe33e95c0512716. Thay đổi ở working tree của checkout này.

Bộ bổ sung lifecycle và coverage ở lần đầu có 8 test, 1 failure, 0 errors, 0 skips. Ca coverage nhận HTTP 200 và requiredCount=0 cho intent-only. Kỳ vọng cũ là 1, trong khi source trên main đọc các DepartureFarePackage đã áp dụng. Fixture đã tách intent-only và applied offer để kiểm đúng từng nghĩa. Fixture PLANNED cũng đã bỏ bản ghi binding đặt tay.

## Kết quả bổ sung lifecycle và coverage

Lệnh mvn -B -Pjunit '-Dtest=ActivityPreparationLifecyclePostgresTest,Phase01AsmOwnershipAndLifecyclePostgresTest' test hoàn tất exit 0 với 8 tests, 0 failures, 0 errors và 0 skips. Bộ chính hoàn tất 18:43:07 ICT và bộ bổ sung hoàn tất 18:49:58 ICT ngày 03/12/2026. Tổng 121 ca trong hai lần chạy cuối, gồm 46 ca PostgreSQL.

- Open và dời thời tiết qua API trên DRAFT trả HTTP 409. Activity vẫn PLANNED sau direct open bị từ chối. Dữ liệu OPEN lịch sử và bản ghi đăng ký hiện hữu được giữ.
- planCandidates chấp nhận cấu hình PLANNED khi fixture không tạo binding. Hủy occurrence làm xuất hiện blocker INCLUDED_BENEFIT_UNAVAILABLE.
- GET /cruise-plans/{cruiseId}/package-coverage trả HTTP 200. Intent-only có requiredCount=0. Khi tạo applied offer với dịch vụ chưa có trên chuyến, response có requiredCount=1, missingCount=1 và item MISSING. Lỗi 500 lịch sử chưa được tái hiện với fixture này.

## Bổ sung sau kiểm thử baseline

- ServiceRequestService, ServiceRequestRepository và ServicepackageController bổ sung đổi lượt hoặc số lượng bằng POST /servicepackage/requests/{id}/reschedule. Trong cùng transaction, khóa request, service và hai lượt theo thứ tự UUID, kiểm sức chứa và giữ snapshot. Operation key dùng IdempotencyRecord hiện có.
- CruiseScopedProgramsController và CruisePlanOperationsAccess mở quyền cấu hình khung cho OPS có CRUISE_VALIDATE khi chuyến DRAFT có tàu và điều phối viên. Vẫn kiểm trạng thái hồ sơ editable, If-Match và lịch phụ thuộc. Giữ scope ASM cho nhiệm vụ chuẩn bị hiện có.
- FixedServiceSlotService và ServiceScheduleManagementService chặn hai dịch vụ mở lượt chồng nhau trong cùng chuyến khi chưa có bằng chứng nguồn lực độc lập. Chính sách bảo thủ này không định lượng sức chứa thiết bị hoặc nhân sự và chưa bao phủ walk-in ngoài ServiceSchedule.
- CruiseServiceLocationService trả đề xuất trước khi bàn giao ở inbox kèm canAssign, assignmentBlocker, assignmentRequestId và recipientId. Đường GET chỉ đọc.
- ShipServiceAvailability lấy service walk-in từ quyền lợi của phiên bản offer PUBLISHED, cùng mapping hoạt động đúng tàu. Phần này không cần binding từng occurrence.
- Lần kiểm thử đầu của đợt bổ sung chạy 37 ca, có 1 failure và 3 errors. Ca race chưa flush lịch trước JDBC update. Ba ca placement dùng user mặc định của CI. Trong lần chạy placement riêng trước đó, rollback mapping qua kết nối riêng và sai quyền/revision đều qua, ca bố trí khác boong gợi ý dừng ở inbox trước sửa.
- API inventory và sequence check qua 864 route. Đợt bổ sung không thêm migration.

PostgreSQL xác nhận ba ca ItineraryProgramsPostgresIntegrationTest đạt. OPS tạo và xóa khung với revision hợp lệ, CRM bị từ chối và revision cũ trả 409. Race mở sẵn fixture bằng SQL, sau đó chạy hai transaction đặt dịch vụ thật với capacity=1 và đọc lại một yêu cầu giữ chỗ sau commit. Đổi sang lượt trống, retry cùng key, từ chối key trùng khác payload và giữ nguyên lượt cũ khi lượt đích đầy đều qua. Ca này dùng dịch vụ giá 0 và chưa chứng minh double charge hay double consume quyền lợi.

Lần chạy lại kết thúc exit 0 với 6/6 ca PostgreSQL, 0 failures, 0 errors, 0 skips. Ba ca placement xác nhận lưu vị trí khác boong gợi ý, từ chối actor ngoài scope hoặc revision cũ, và rollback các mapping sau lỗi qua kết nối đọc lại riêng. Sau lần chạy lại, cả 37 ca khác nhau của đợt này đều có kết quả đạt. Hai ca đã đạt ở lần đầu cũng được chạy lại. BA rà scope OPS và pool, Backend triển khai đổi lượt, QA triển khai và xác minh fixture, phiên chính tích hợp và kiểm tra tài liệu.

## Định lượng nguồn lực và ngừng ghi binding

- FixedServiceSlotService cấp công suất theo đỉnh tải giao nhau của các lượt trong cùng chuyến. Lượt OPEN giữ công suất đã cấp. Lượt đóng chỉ tính các yêu cầu còn giữ chỗ. Chuyến khác có hạn mức riêng. Lượt giao nhau chưa xác minh nguồn lực vẫn chặn mở.
- API booking-status nhận poolCapacity và slotCapacity tùy chọn. Mô hình hiện dùng một nguồn lực chung cho mỗi chuyến, với hạn mức cố định sau cấu hình đầu tiên. V27/V177 tạo bảng CruiseFixedSlotPool và cờ pool_allocated giữ lịch cũ.
- CruisePackageService ngừng hai thao tác ghi binding thủ công và tự động. Payload hợp lệ từ actor có quyền nhận 410 BENEFIT_BINDING_REMOVED. Dữ liệu binding lịch sử vẫn được đọc. Program-check và entitlement theo version và nguồn chương trình hiện hành.
- Đợt kiểm thử mở rộng trước patch chạy 5 ca PostgreSQL, có 2 failures. Một ca xác nhận API binding cũ trả 422 thay vì 410. Ca còn lại kỳ vọng danh sách proposal hiện hành trả record đã thu hồi. Đã đồng bộ test withdrawal để kiểm HTTP 200 với danh sách hiện hành rỗng và đọc riêng status/revision đã lưu trong DB.

V27 cài mới có 26 migration thực thi và validate=true. Legacy V177 đã áp dụng được trên V176 và psql xác nhận cả hai success từ một kết nối riêng. MigrationChecksumLockTest chạy 3 ca, 0 lỗi. FixedServiceSlotServiceTest chạy 4 ca, 0 lỗi.

Ca PostgreSQL công suất hỗn hợp 60/90/150/30 phút đi qua phương thức mở thật, cho phép tổng tải đỉnh bằng hạn mức 5 và chặn khi lượt đóng còn hai chỗ giữ. Ca tranh chỗ và đổi lượt với khách gói/khách lẻ xác nhận readback một grant giữ và không consume trước hoàn tất. Ca MockMvc upgrade/tour xác nhận version thiếu tour bị chặn, hai occurrence hợp lệ không tạo binding, hai POST legacy trả 410.

Hai ca POS PostgreSQL đạt, không fail/error/skip. Replay cùng key trả cùng saleId, key trùng khác payload trả 409 và DB có đúng một Charge. Khi hai thiết bị tranh hạn mức, hai response là 201 và 422, DB vẫn chỉ có một Charge. Đây là bằng chứng riêng cho POS và không gộp với race đặt lượt cố định.

Kết quả đợt sửa: 18 ca khác nhau đã đạt qua các lần chạy có chọn lọc, gồm 11 ca đạt ban đầu, 4 ca đạt ở lần chạy lại (upgrade/410, pool, race quyền lợi, HR), 1 ca withdrawal đạt sau khi xác nhận response lược mảng rỗng, và 2 ca POS. Lượt chạy withdrawal cuối exit 0, 1 test, 0 failures, 0 errors, 0 skips. QA viết ca race quyền lợi, Backend triển khai pool và phiên chính ngừng ghi binding, chạy kiểm thử và đồng bộ tài liệu. Checker đạt 864 route.

## Đợt bổ sung sau commit f204ab8

- Backend bổ sung regenerate=true cho POST sinh lượt. Service khóa chuyến, khung và các lượt nguồn trong một transaction. Lượt cũ đã qua, đã hủy hoặc có lịch sử đặt được giữ nguyên. Lượt tương lai lệch cấu hình và chưa từng có request được thay bằng DRAFT, bỏ qua ứng viên giao với lịch sử. Không có migration.
- PostgreSQL xác nhận grant cạn khi ghế vẫn còn, hủy và từ chối nhả grant và ghế, đặt lại qua giao dịch mới, hoàn tất và retry chỉ tạo một ServiceUsage với unit SESSION. Fixture dịch chuyển thời gian tổng hợp sang giờ vận hành trước khi gọi hành động thật qua service.
- Bộ PostgreSQL bổ sung gồm hai ca POS và hai ca giờ tour đạt 4/4. Lần kiểm thử kết hợp chạy 31 ca, 0 failures, 1 error, 0 skips. Ca tái sinh ban đầu đọc trạng thái DRAFT cũ từ persistence context dù fixture đã cập nhật SQL thành OPEN. Đã làm mới persistence context trong fixture để chạy lại.

Ca PostgreSQL tái sinh đạt sau khi làm mới fixture, exit 0 với 1 test và 0 failures/errors/skips. Đọc lại đúng ID và giờ của lượt đã đặt, hai giờ DRAFT thay thế và cùng kết quả khi retry. Đợt này có 35 ca khác nhau đạt qua các lệnh đã chọn. QA bổ sung ca vòng đời grant, Backend thực hiện tái sinh, phiên chính thêm bằng chứng PostgreSQL tái sinh và cập nhật tài liệu. Checker đạt 864 route.

## Quyết định công suất mới

GitHub main và checkout độc lập đều ở f204ab8 trước thay đổi. Quyết định mới thay hạn mức toàn chuyến bằng công suất mặc định từ danh mục từng dịch vụ. FixedServiceSlotService và ServiceScheduleManagementService chỉ chặn chồng giờ giữa các dịch vụ khi bố trí hiện hành xác nhận chung area hoặc POS, và lượt đối chiếu đang mở hoặc còn giữ chỗ. Có thể giảm công suất của lượt chưa có lịch sử đặt qua slotCapacity tùy chọn. Không cần poolCapacity. Các migration V27/V177 và dữ liệu lịch sử được giữ nguyên. Đợt này không thêm migration hoặc dependency.

## Tích hợp baseline ecac21b

Main đã bao gồm Phase05 lifecycle/snapshot/roster/no-show. Đã ghép phần tái sinh và đảm bảo công suất riêng mặc định từ working tree trước vào worktree độc lập tại ecac21b. Trong xung đột ServiceScheduleManagementService, giữ kiểm overlap cho các lịch hiện hành thông qua nguồn lực được xác minh. Bộ 83 ca đã đạt trên nền f204ab8 sau tinh giản, trước khi ghép main. Kết quả này không đại diện cho worktree mới.

Đã thêm danh mục EmployeeProfileOption và hợp đồng đọc role/department/position, dùng cho form và import. Template đặt mã là Text. Phát hiện từ code baseline là formatter có thể làm mất ý nghĩa mã dạng số, kiểm tra khoảng trắng diễn ra trước chuẩn hóa và kiểm trùng theo casing chưa nhất quán. Chưa có tái hiện HTTP trước patch. Đã thêm regression HTTP bằng template thực tải từ API.

Nhóm nhân viên trên worktree ecac21b đạt 23 ca, gồm 16 ca contract HTTP, 2 ca account, 3 ca import PostgreSQL và 2 ca workbook. Các ca import sử dụng template tải thật, xác nhận ghi mã được chuẩn hóa, đọc lại kết quả và giữ guard retry/concurrent confirm. PostgreSQL QA áp dụng V178–V180, còn bộ Phase05 theo phạm vi hoàn thành, hủy, no-show và đổi lịch đạt 4/4 trong lượt kiểm thử ghép.


## Luồng phân công mới và nguồn danh mục

Yêu cầu V2 mới lưu cờ hrBeforeShip và chuyển CRM → ASM → HR → Ship Manager đã được chọn → CRM → OPS đã được chọn. HR có thể phân nhân viên theo nhu cầu dịch vụ trước placement. Ship đồng bộ vị trí và quyền vận hành khi kiểm tra. CAPTAIN dùng chức vụ Thuyền trưởng từ danh mục nhân viên đã xác thực. Hồ sơ cũ giữ cờ mặc định false.

PostgreSQL QA nâng cấp và validate tới V180. Cài mới trên database QA riêng thực thi 29 migration, tới V30, validate thành công. Kiểm tra tài liệu ghi nhận 867 route. Kiểm tra bao phủ route và cấu trúc Mermaid độc lập với nghiệm thu nghiệp vụ.

Vai trò đã tham gia gồm BA rà hợp đồng và triển khai phần luồng đã chốt, Backend triển khai nhân viên và Excel, QA đọc độc lập các điều kiện scope, revision và fingerprint. Phiên chính tích hợp worktree, sửa các phát hiện, chạy hồi quy và cập nhật bàn giao.

Bộ hồi quy tích hợp chạy 46 ca, 0 lỗi và 0 bỏ qua, gồm nhân viên và Excel, workflow, fixed slot và Phase05, package/cabin, coverage và checksum. Sau khi gỡ thông báo toàn nhóm tại Controller cho yêu cầu mới, lượt riêng chạy 4 ca với 0 lỗi và 0 bỏ qua. Lượt này xác minh người nhận thông báo staffing, từ chối revision cũ, luồng phân công và toàn vẹn quyết định ở API hồ sơ. Hai lượt có ca trùng nhau.

Ca PostgreSQL xuyên vai trò mở rộng đạt 1/1, 0 lỗi và 0 bỏ qua. HR phân nhân viên khi chưa có placement. Ship từ chối yêu cầu trả HR thiếu lý do mà không tăng revision. Khi trả hợp lệ, HR gửi lại và cùng nhân viên được giữ qua bố trí area/POS, CRM nộp và OPS duyệt. Ca cũng kiểm đếm thông báo cho Ship và OPS được chọn.

## Nghiệm thu sau push

Lượt mở rộng chạy 43 ca trên PostgreSQL QA. Có 42 ca qua và một assertion Phase05 vẫn yêu cầu version Flyway cuối là V28/V178. Đã sửa assertion để kiểm tra migration tính năng thực sự được áp dụng. Chạy lại toàn bộ Phase05 trên PostgreSQL QA và database nâng cấp riêng đạt 11/11, 0 lỗi và 0 bỏ qua. Ca migration xác minh nâng cấp V27 → V28 và dữ liệu backfill. Kết quả 43 ca đều có bằng chứng đạt qua hai lượt.

## Nghiệm thu HTTP bổ sung

MockMvc và PostgreSQL kiểm cùng một chuyến từ CRM tạo yêu cầu qua ASM, HR, Ship bố trí và CRM nhận lại. Đã kiểm Ship trả HR, CRM trả Ship và CRM trả HR, giữ nhân viên đã phân công. API hồ sơ trả 422 khi thiếu lựa chọn gói và 403 với OPS ngoài phân công. Nhánh OPS trả CRM, gửi lại và duyệt được kiểm ở service trên cùng chuyến. Cần fixture thương mại đủ điều kiện để nghiệm thu nộp, trả và duyệt thành công qua API hồ sơ. Lượt MockMvc và toàn vẹn quyết định qua 4/4; lượt mở rộng cuối qua 1/1, cùng ca phân công được chạy lại. Không có lỗi hoặc ca bỏ qua trong hai lượt đạt.


## Phiên bản giá gói vé READY

Luồng cũ lưu giá ở DRAFT rồi chỉ xét SUBMITTED hoặc APPROVED khi CRM chọn giá. Vì vậy một giá hợp lệ vừa lưu vẫn chặn hồ sơ. Ngoài ra, khóa tăng revision lạc quan không cập nhật revision khi offer đã được khóa ghi bi quan. Ca HTTP tái hiện request revision cũ tạo thêm một giá.

CruisePackageService tạo giá READY, chọn phiên bản hợp lệ mới nhất và đồng bộ lựa chọn đã lưu khi hồ sơ còn chỉnh sửa. CruisePackageRepository tăng revision dưới khóa ghi trước khi trả response. CruisePackageContracts trả riêng ID giá chuẩn bị và giá đã duyệt. CruiseMainflowService dùng bước phê duyệt hồ sơ để chuyển giá được chọn sang APPROVED. Trả hoặc thu hồi hồ sơ giữ giá READY. Điều khoản thương mại của luồng hợp nhất vẫn được gửi và phê duyệt tự động cùng hồ sơ nếu đủ điều kiện. Không gắn thêm bước riêng cho ASM, HR, Ship hoặc CRM.

Migration V31/V181 thêm trạng thái READY và chuyển giá DRAFT hoặc SUBMITTED còn hợp lệ trong hồ sơ đang chuẩn bị. Giá SUBMITTED đang được chọn trong hồ sơ đã nộp cũng được chuyển để hồ sơ có thể tiếp tục duyệt. Giá đã duyệt, cấu hình cũ hoặc giá có tham chiếu booking giữ nguyên. Các API xét duyệt giá riêng trả HTTP 410 khi request hợp lệ và đủ quyền. API tạo và đọc giá thay đổi như mô tả trong tài liệu bàn giao FE.

Hồi quy cuối đạt 26/26 với 0 lỗi và 0 bỏ qua. Nhóm HTTP xác nhận READY, GET đọc lại ID, quyền ASM, 410 và 409 khi revision cũ. Nhóm Phase03 xác nhận lưu giá READY trong hồ sơ, thay lựa chọn bằng giá mới, giữ lịch sử, chặn mua bằng READY và giữ giá booking đã chốt. Bộ cài mới V31 và HTTP tập trung đạt 2/2. PostgreSQL QA nâng cấp V180 → V181 thành công, cùng ba ca khóa checksum. Sequence docs bao phủ 867 route.

Lượt kiểm rộng ban đầu còn một ca ngoài phần giá thuộc programUpdateMixedBatchReadbackAndIdempotentRevisionGuard. Fixture yêu cầu ASM tạo suất đặt dịch vụ và nhận 422 theo guard hiện có. Kết quả 26/26 không gồm ca này. Phê duyệt giá và các guard hồ sơ đã được kiểm riêng. Chưa có một ca HTTP dương xuyên toàn bộ vai trò với hồ sơ thương mại đầy đủ trên cùng chuyến.


## Phạm vi CRM và OPS

Staffing trả projection tổng quan cho CRM trên yêu cầu, pipeline và response thao tác. Tiến độ nhóm phân biệt WAITING, IN_PROGRESS và COMPLETED. Các trường nhân sự, khu vực, POS và chi tiết reset được lược bỏ. Panel bàn giao Ship giữ trạng thái và revision, lược bỏ nội dung điều phối. Snapshot hồ sơ trả CRM bỏ các trường bố trí, còn snapshot lưu và fingerprint giữ nguyên.

OPS được giao nhận chi tiết staffing, roster, work-plan và vị trí dịch vụ khi hồ sơ HR trước Ship đã được gửi. Phạm vi cũng áp dụng ở danh sách và API xét duyệt. Quyền ghi phân công và bố trí tiếp tục thuộc HR và Ship. Hồ sơ lịch sử giữ cơ chế xét duyệt hiện hành. Đợt sửa không cần migration hay bổ sung quyền toàn cục cho CRM.

Hồi quy PostgreSQL đạt 7/7, 0 lỗi và 0 bỏ qua. MockMvc kiểm CRM đúng chuyến được thấy tổng quan, không thấy định danh nhân sự, khu vực và POS lồng nhau, OPS đúng phân công đọc chi tiết sau khi nhận hồ sơ, OPS khác nhận 403 và OPS không sửa staffing. Fixture tạo hồ sơ đã nhận để kiểm riêng quyền đọc. Ba ca quyết định hồ sơ và ba ca package/cabin cũng qua. Chưa chạy một ca HTTP dương đi từ tạo chuyến có đầy đủ điều kiện thương mại tới phê duyệt cuối trên cùng chuyến.


## Danh mục thuế và phí cảng

V32/V182 thêm hai bảng danh mục. Khoảng hiệu lực dùng ngày bắt đầu bao gồm và ngày kết thúc loại trừ. PostgreSQL dùng ràng buộc loại trừ GiST để chặn khoảng hoạt động chồng lấn theo phạm vi ngay cả khi ghi đồng thời. Bảng DepartureSaleTerms có thêm catalog_snapshot. Migration giữ lịch sử điều khoản, yêu cầu thiết lập và booking hiện có.

Dữ liệu gốc gồm thuế 10%, mức 8% cho đối tượng đủ điều kiện đến hết 31/12/2026, và 0% cho vận tải quốc tế đủ điều kiện. Các mã tham chiếu thuế có sẵn để tra cứu căn cứ. Mức dùng cho giá vé tổng hợp cần cấu hình theo cách xử lý thuế đã xác minh. Tham khảo [Luật Thuế GTGT](https://vanban.chinhphu.vn/?docid=212476&pageid=27160), [Luật 09/2026/QH16](https://vanban.chinhphu.vn/?docid=218095&pageid=27160), [Nghị quyết 204/2025/QH15](https://vanban.chinhphu.vn/?docid=214209&pageid=27160) và [Văn bản hợp nhất 67/2026/VBHN-NĐ-BTC](https://vanban.chinhphu.vn/?docid=220406&pageid=27160).

VNHLG có giá vé qua cảng 40.000 VND một chiều và 80.000 VND khứ hồi, đã gồm VAT, từ 01/07/2026. Hai dòng seed dùng riêng cho LOCAL_TOURIST_PASSAGE. Điều kiện CRUISE_PASSENGER của VNHLG và các cảng còn lại dùng mức nội bộ khi chưa có biểu phí công bố hoặc hợp đồng đủ căn cứ. Khung 809 chỉ là căn cứ tham khảo. [Thông báo 03/2026/TB-HLP](https://halongbay.com.vn/vi/p/523-dieu-chinh-gia-ve-hanh-khach-quoc-te-ha-long-tu-ngay-0172026) · [Quyết định 809/QĐ-BGTVT](https://vimawa.gov.vn/vi/noi-dung/quy-dinh-co-che-chinh-sach-quan-ly-gia-dich-vu-tai-cang-bien-viet-nam-khung-gia-gia-dich-vu)

Các điểm cần ưu tiên xác minh thêm gồm VNHPH, VNDAD, VNNHA và VNSGN. Các nguồn công khai dưới đây chưa đủ căn cứ để áp biểu phí cho hợp đồng và đối tượng hành khách CASMS. OPS có thể thay mức nội bộ bằng biểu phí có căn cứ xác minh theo cảng, ngày, hướng di chuyển và nhóm khách. [Cảng Hải Phòng](https://haiphongport.com.vn/FileUpload/Documents/Cuoc%202026/4888.%20Bieu%20gia%20ngoai%202026.pdf) · [Cảng Đà Nẵng](https://danangport.com/dich-vu-khach-hang/bieu-cuoc-cang-da-nang-va-quyet-dinh-ban-hanh-ve-gia/) · [Cảng vụ Nha Trang](https://cangvuhanghainhatrang.gov.vn/index.aspx?cat=2032&page=news) · [Cảng Sài Gòn](https://saigonport.vn/bieu-cuoc/)

DDL chạy thành công trên bản sao QA. Kiểm trực tiếp có 3 dòng thuế, 2 dòng phí Hạ Long và PostgreSQL từ chối khoảng hiệu lực chồng lấn của từng danh mục.


Yêu cầu bổ sung dùng thiết kế từ CASMS_tax_port_fee_catalog_full.sql. V33/V183 thêm provenance PUBLISHED, CONTRACT và INTERNAL_POLICY, seed tất cả cảng và tạo bốn dòng phí ngay trong transaction thêm cảng. Giá nội bộ tại cảng VN là 40.000 VND nội địa và 80.000 VND quốc tế. Cảng ngoài VN dùng 80.000 VND nội địa và 120.000 VND quốc tế. Các mức này chưa gồm thuế, được ghi nhãn nội bộ. Hạ Long giữ hai dòng giá công bố tách nhóm khách.

Bản sao QA có 249 cảng và 996 dòng nội bộ. Kiểm mới một cảng foreign trong transaction cho đủ bốn dòng. Thuế phí nội bộ được xác định riêng theo mã chính sách VAT áp dụng và ghi trên từng dòng. Phí công bố đã gồm VAT giữ nguyên số tiền. Biểu phí khác tiền tệ hoặc VAT chưa xử lý theo chính sách phù hợp hiển thị blocker; không tự chọn tỷ giá. Hồ sơ đã gửi dùng fingerprint để kiểm thay đổi. Booking đã chốt tiếp tục theo dữ liệu đã cam kết.

Bộ danh mục đầy đủ đạt 11/11, 0 lỗi và 0 bỏ qua. Bộ contract tách riêng đạt 3/3, xác minh route thiết lập trả 410 và CRM đọc được phí tự động. Kiểm thử tập trung gọi chốt điều khoản và kiểm booking; chưa có ca HTTP dương bao phủ toàn bộ khâu chuẩn bị và phê duyệt chuyến trên một hồ sơ mới.

Bản build cuối chạy lại hai ca PostgreSQL đạt 2/2. Ca xóa cảng mới bảo toàn contract bằng cách xóa cấu hình nội bộ mặc định chưa từng sửa cùng cảng chưa sử dụng và giữ biểu phí có lịch sử. Ca còn lại lặp từ bộ 11 ca, bao phủ thuế phí, thay thế nguồn và tổng theo lượt. Tài liệu API có 873 route. Backend triển khai, QA rà quote/booking và phiên chính tích hợp migration, chạy kiểm thử, cập nhật bàn giao.


### Hoàn thiện phạm vi bán nội địa VND

V34/V184 bổ sung mã VAT_CRUISE_FARE_EXCLUSIVE cho mô hình vé du lịch nội địa Việt Nam chịu mức VAT chuẩn, giá chưa gồm VAT. Dữ liệu trước đây thiếu mã thuế theo loại vé này dù có các mức tham chiếu. Migration tôn trọng cấu hình đang hiệu lực của OPS và kết thúc ở ngày cấu hình tương lai bắt đầu nếu đã có. Mức 8% và 0% vẫn phụ thuộc điều kiện áp dụng. [Luật Thuế GTGT](https://vanban.chinhphu.vn/?docid=212476&pageid=27160) · [Nghị quyết về giảm VAT](https://vanban.chinhphu.vn/?docid=214209&pageid=27160)

Danh mục phí hỗ trợ keyword theo cảng và quốc gia. Range và nguồn áp dụng vẫn do OPS quản lý. Chuyến VND dùng phí VND không cần tỷ giá. Các endpoint thiết lập theo chuyến giữ phản hồi 410 và không tạo yêu cầu, notification hay phê duyệt riêng. Phê duyệt hồ sơ không so người quản lý danh mục với người duyệt chuyến. Dữ liệu lịch sử vẫn đọc theo snapshot.

Bộ hồi quy 11/11, không bỏ qua ca nào, gồm Flyway mới V34, khóa checksum, bốn ca HTTP contract và Phase03 PostgreSQL. Worktree hiện tại dùng detached HEAD afcfd86. Thay đổi giữ trong worktree này.

Migration phí đọc toàn bộ bảng Port. Số 249 cảng và 996 dòng nội bộ là số đo trên bản sao QA nguồn. Cơ sở dữ liệu chạy test có thêm cảng fixture nên tổng dòng khác. Các cảng từ bộ dữ liệu nền hoặc thêm qua API đều qua cùng quy tắc tạo phí.

### Bằng chứng HTTP trên một chuyến nội địa VND

Ca approvedDomesticFareRunsThroughAssignedDossierHttpWorkflow chạy MockMvc với PostgreSQL QA. Tài khoản theo vai trò CRM, ASM, HR, Ship Manager, OPS và Passenger. Ca đi qua phiên bản giá READY, phân công, bàn giao, phê duyệt hồ sơ, xác nhận Ready và mở bán bằng WHOLE_CRUISE. OPS ngoài phân công nhận 403. Passenger gọi POST /booking/quotes và POST /booking. Giá gốc 1.000.000 VND, thuế vé 100.000 VND, tổng phí cảng đã gồm thuế 176.000 VND cho bốn lượt, tổng 1.276.000 VND. PUT /port-passenger-fees/{id} bằng OPS làm thay đổi phí danh mục trực tiếp, còn GET /booking/{id} và snapshot điều khoản giữ nguyên. Lượt chạy gồm 1 ca, 0 lỗi, 0 bỏ qua.

Chuyến, lịch trình và một phần danh mục tác nghiệp ban đầu do fixture tạo. Ca này chưa xác minh POST /cruise và toàn bộ thao tác tạo hoạt động, tour qua HTTP trên cùng hồ sơ.

Lượt chạy tiếp theo xác nhận thanh toán tiền mặt mô phỏng bằng tài khoản Finance Officer trên QA sau khi hành khách chấp nhận hợp đồng. GET booking trả Confirmed, agreedFareAmount 1.276.000 VND. Sau khi OPS đổi phí, API trả cùng dữ liệu booking và snapshot điều khoản. Kết quả 1/1, 0 lỗi, 0 bỏ qua. Hai cảng mã fixture P3 trong cơ sở dữ liệu kiểm thử khác bị bộ Phase03 chủ động tắt cấu hình để kiểm trường hợp thiếu phí; chúng không thuộc 249 cảng nguồn.

## HR-first và bố trí POS

Luồng chuyển trực tiếp ASM → HR → Ship Manager đã phân công giữ nguyên. HR tìm và phân công trước khi có boong hay POS. Kiểm đủ nhân sự theo định mức và theo khung. Ship Manager chỉ lưu khu vực bố trí trong kế hoạch HR-first. Khi thay vị trí dịch vụ, giữ phân công HR và các ca đã lưu.

V35/V185 cho phép thiết bị chưa bố trí. OPS có thể tạo thiết bị với hoặc không có vị trí. Gán hoặc di chuyển khóa bản ghi thiết bị và cập nhật liên kết, vị trí cùng quyền phiên cũ trong một transaction. Tùy chọn di chuyển dùng vị trí kỳ vọng và revision ứng dụng. Thiết bị chưa bố trí hoặc liên kết ngoài vị trí chính không dùng để mở phiên vận hành. Di dời giữ lịch sử và chặn phương án có xung đột đang được bảo vệ.

Bàn giao màn hình và contract trong HR_FIRST_POS_FE_HANDOFF.md.

## Kinh tế và nguồn cung chuyến v2

V36/V186 tích hợp schema, dữ liệu tham chiếu và backfill nguồn cung từ CASMS_Database_Full_v2.sql bằng transaction của Flyway. Phần dọn demo phụ thuộc tham chiếu thực tế được giữ ngoài migration tự động. Dữ liệu ước tính giữ trạng thái tham chiếu hoặc chờ xác định. Migration không thay biểu phí cảng hay booking. Cài mới và khóa checksum đã chạy 4/4.

GET /api/cruises/{cruiseId}/preparation/economics-forecast dùng phạm vi đọc ngân sách. Báo cáo đọc revision cuối của từng dòng dự toán, yêu cầu đủ cả chi phí cố định, tổng chi phí biến đổi ở số khách dự báo và giả định doanh thu thuần. Hiện hỗ trợ chuyến nội địa bán bằng VND. INCOMPLETE giữ giá trị thiếu dưới dạng null. NO_FINITE_BREAK_EVEN biểu thị phần đóng góp trên khách không dương.

Còn thiếu ghi và phê duyệt dòng chi phí, snapshot từ khung lịch, ghi nguồn cung và kiểm hợp đồng qua API, bảo hiểm theo chương trình, giá vốn gói theo quyền lợi, kiểm concurrency sức chứa và refund. Các bảng v2 chưa được dùng để bật blocker mới lên hồ sơ vận hành. PostgreSQL production chưa được truy cập hoặc sửa. Kết quả HTTP trước đó không bao phủ các tính năng kinh tế mới.

### Giả định dự báo

GET và PUT economics-assumption phục vụ đọc và lưu giả định bởi người có phạm vi ngân sách. PUT khóa chuyến, kiểm revision, ghi người thao tác và audit trước/sau. Ca MockMvc PostgreSQL đạt 1/1, kiểm revision đầu, xung đột khi ghi lại, dự báo thiếu dữ liệu và dự báo ra hòa vốn 7 khách với tổng chi phí 2.000 VND. Các dòng chi phí trong ca này được chuẩn bị bằng fixture. PostgreSQL QA áp dụng V186 thành công trong lần chạy.

### Dòng chi phí dự toán trên chuyến

GET/PUT cost-lines cho phép Cruise Manager phụ trách đọc và nhập dự toán trong giai đoạn chỉnh sửa. Lưu revision mới dưới khóa chuyến, giữ revision cũ ở SUPERSEDED và lưu lý do cùng người thao tác. PostgreSQL HTTP 1/1 xác minh tạo dòng cố định, sửa dòng, từ chối revision cũ, tạo dòng biến đổi và tính hòa vốn 7 khách với tổng 2.000 VND. Ca này nhập các dòng chi phí qua API.

## V3 tích hợp cục bộ sau abc3faa

Thay đổi giữ trong worktree để tích hợp và kiểm thử cùng các phần còn lại. OPS có vòng đời văn bản quy định, CRM gắn phiên bản đã công bố vào hồ sơ và chỉnh văn bản riêng. Giới hạn hành khách và cabin theo gói được kiểm cùng tồn cabin dùng chung. Finance được phân công có thể xác nhận bảo hiểm cơ bản với chứng từ và fingerprint chương trình. CRM phụ trách có thể chọn thành viên đội cung ứng từ hợp đồng đủ điều kiện; PostgreSQL bảo vệ lịch chồng lấn.

Điểm còn thiếu trước nghiệm thu tổng thể gồm dispatch V3 qua ASM → Finance → Ship → CRM → OPS, chuyển phiên bản hồ sơ draft, hướng dẫn nội bộ, bố trí hoạt động và dịch vụ ngắn hạn, điều kiện dùng offering ở mọi đường ghi, lựa chọn bảo hiểm bổ sung và coverage hành khách, quyền lợi và giá vốn gói, chấp nhận văn bản của khách, thuế từng dòng và quyết toán. Cần chạy E2E V3 và hồi quy hồ sơ V2, booking và quyết toán trước khi push tổng thể.

### Refactor · Bàn giao Finance và giá tham chiếu phòng

Hồ sơ opt-in V3 đi từ CRM chỉ định người phụ trách qua ASM và Finance tới Ship Manager được giao. Ca HTTP xác nhận Ship lưu phương án nháp, trả Finance và Finance gửi lại. V2 giữ mặc định. Duyệt hồ sơ V3 sau bước Ship đang bị chặn tới khi đủ điều kiện kiểm tra còn thiếu.

Giá tham chiếu phòng mỗi đêm được lưu bằng V48/V198. API đề xuất dựa trên số đêm trong lịch trình và loại cabin trên tàu. Ngắt yêu cầu giới hạn fare có cabin khỏi việc nhận diện workflow V3. Chưa chuyển Booking sang mô hình độc quyền theo phòng và chưa có package dịch vụ độc lập trong báo giá.
