# Ma trận nghiệm thu Backend

Phạm vi gồm các ID trong mục 11 của prompt tổng hợp. HANDOFF_FE ghi phần giao diện chuyển tiếp. Kết quả kiểm thử bên dưới chỉ áp dụng trong phạm vi ca thực chạy.

| AC | Kỳ vọng | Quan sát / bằng chứng | Verdict |
|---|---|---|---|
| 04-AC01 | Given ASM gợi ý boong A, when assigned Ship chọn area/POS hợp lệ trên B, then lưu B và readback đúng mapping; không tự gắn A. | PostgreSQL xác nhận chọn area/POS hợp lệ ở boong khác đề xuất và đọc đúng placement. | VERIFIED_PASS |
| 04-AC02 | Given dịch vụ chưa có mapping nhưng Ship có trách nhiệm và quyền bounded để gắn, when phân công hợp lệ, then có đường hoàn thành và mapping đồng bộ; không dùng review-boong làm fallback. | ItineraryProgramsPostgresIntegrationTest.staffingEligibilityAndReturnUseLiveShipConfigurationWithoutGrantingPosAccess đã kiểm placement/return và dữ liệu quyền POS trên PostgreSQL. | NOT_TESTED |
| 04-AC03 | Given POS sai ship/area, thiếu service permission hoặc link disabled, when ghi, then bị chặn và toàn bộ transaction không để mapping nửa chừng. | Lỗi sau khi provision mapping rollback qua kết nối đọc riêng. Liên kết disabled có sẵn vẫn được giữ. | VERIFIED_PASS |
| 04-AC04 | Actor ngoài phạm vi quản lý tàu của chuyến hoặc stale revision gọi trực tiếp: 403/409 và không ghi; không yêu cầu phân công SHIP_MANAGER theo chuyến. | Ca PostgreSQL từ chối Ship khác scope và stale revision, không ghi placement. | VERIFIED_PASS |
| 04-AC05 | Given proposal CONFIRMED nhưng chưa có placement, when đọc queue, then không nhận already assigned giả. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| 04-AC06 | Given ASM đã complete, when return đúng workflow, then ASM có task và được sửa sau tiếp nhận; các downstream approval/fingerprint không bị giữ sai. | Ca staffingEligibilityAndReturnUseLiveShipConfigurationWithoutGrantingPosAccess qua; kiểm từng approval/fingerprint sau return chưa đủ. | NOT_TESTED |
| 04-AC07 | Given chỉ có proposal và chưa có staffing, when GET/mở task, then không ngầm tạo/chuyển workflow và có recipient/next step rõ. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| 04-AC08 | Given client cũ gọi confirm=true, when chưa có actual placement, then không có200 xác nhận boong riêng như completion. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED |
| 06-AC01 | Given core có tàu/ngày và plan500, when xem summary, then core vẫn đúng; lỗi plan riêng, không Chưa gán tàu/0 giả. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| 06-AC02 | Given source success-empty, loading,403,500 và stale, when render, then mỗi trạng thái có nghĩa khác và recovery đúng. | Checklist bàn giao. Chờ kiểm thử FE. | HANDOFF_FE |
| 06-AC03 | Given ASM sửa lịch/gói và Ship lưu placement, when CRM quay lại cùng cruise, then dữ liệu mới và nguồn gói/lịch/placement liên hệ đúng không F5. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| 06-AC04 | Given một blocker dịch vụ, when CRM xem việc cần làm, then nhận biết tên/thiếu gì/owner/next action đúng quyền. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| 06-AC05 | Given offer có nhiều phiên bản giá, when xem/chọn vào hồ sơ, then giữ đúng selected priceRevisionId và không dùng giá draft chưa đủ điều kiện. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| 06-AC06 | Given CRM chỉ đọc, when mở chương trình và gọi API trực tiếp, then không có mutation ASM và server vẫn enforce quyền. | ItineraryProgramsPostgresIntegrationTest.readPermissionCannotMutatePrograms qua với Spring Security và JWT; nhánh hiển thị thuộc FE. | NOT_TESTED / HANDOFF_FE |
| 06-AC07 | Given chứng cứ chưa xác minh/stale, when submit, then không thành công nhờ fallback empty; APPROVED/READY/OPEN_FOR_SALE vẫn riêng. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| 08-AC01 | Given ASM đang chuẩn bị cruise DRAFT, when xem hoạt động từ chương trình, then thấy thông tin cấu hình và sửa hợp lệ, không có mở đăng ký/form hành khách/điểm danh/dời lịch vận hành. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| 08-AC02 | Given direct POST activity open trên cruise DRAFT, when gọi bằng actor có ACTIVITY_LIFECYCLE, then Backend từ chối và status/registration/revisions không bị thay đổi ngoài contract. | MockMvc và PostgreSQL trả 409 cho open/weather ở DRAFT và giữ trạng thái PLANNED. Ca lịch sử riêng xác nhận giữ đăng ký. | VERIFIED_PASS |
| 08-AC03 | Occurrence PLANNED hợp lệ theo định danh nguồn và điều kiện gói (không cần binding từng occurrence) cho phép complete preparation/chọn gói/nộp/duyệt theo gates thật, không yêu cầu OPEN hoặc bỏ blocker khác. | PostgreSQL planCandidates chấp nhận PLANNED khi không có binding đặt tay, từ chối sau khi hủy occurrence. Chưa kiểm đầy đủ submit/approve với cùng fixture. | NOT_TESTED |
| 08-AC04 | Given người dùng tới từ chương trình ASM, when xem chi tiết rồi quay lại hoặc refresh route, then đúng cruise/work/tab và selection khi có; external/cross-cruise returnTo không được dùng. | Checklist bàn giao. Chờ kiểm thử FE. | HANDOFF_FE |
| 08-AC05 | Given activity chưa nhận đăng ký nhưng capacity còn, when xem khả năng tiếp nhận, then không diễn đạt hết chỗ bằng0; trạng thái nhận đăng ký và capacity riêng. | Availability trả physicalRemaining riêng, acceptingRegistrations=false và blocker khi chuyến ở DRAFT. | VERIFIED_PASS / HANDOFF_FE |
| 08-AC06 | Given role vận hành được giao việc ở phase hợp lệ, when mở trang vận hành trực tiếp, then lifecycle/registration/attendance đúng quyền còn hoạt động; không xóa chức năng toàn hệ thống. | Ca PUBLISHED mở đăng ký và giữ guards đã qua trên PostgreSQL. Nhánh attendance chưa kiểm. | NOT_TESTED / HANDOFF_FE |
| 08-AC07 | Given package coverage500/403/decode error hoặc offline, when render, then lỗi có nghĩa/recovery, không feature biến mất hoặc số0 giả; chương trình nhóm khác vẫn đọc được. | Checklist bàn giao. Chờ kiểm thử FE. | HANDOFF_FE |
| 08-AC08 | Given GET coverage success-empty hoặc service missing, when xem, then phân biệt chưa có gói dự kiến với còn thiếu dịch vụ và offer-based check. | GET package-coverage HTTP 200. Trống khi chưa áp offer hoặc chỉ có intent. Offer áp dụng với service thiếu trả requiredCount=1, missingCount=1 và trạng thái MISSING. | VERIFIED_PASS / HANDOFF_FE |
| 08-AC09 | Given đăng ký hành khách thực tế khi phase cho phép, when gọi API, then vẫn kiểm confirmed booking, đúng cruise/passenger, capacity/window/entitlement; không tăng BOOKING_READ cho ASM để giải quyết UI preparation. | Ca đăng ký PUBLISHED kiểm scope booking và điều kiện runtime qua API. Chưa kiểm hết quyền lợi và quota cho mọi biến thể. | NOT_TESTED |
| 08-AC10 | Given activity đã OPEN từ dữ liệu lịch sử hoặc có đăng ký, when áp dụng bản sửa, then không tự reset status/xóa registration; mutation mới vẫn bị phase policy kiểm tra. | Lịch sử OPEN được giữ, physicalRemaining=17 từ 20 với đăng ký cũ còn nguyên. Mutation mới ở DRAFT bị chặn. | VERIFIED_PASS |
| PO-AC01 | Chuyến đã có tàu và người quản lý hợp lệ, không có CruiseStaff SHIP_MANAGER, ASM bàn giao thì đúng người quản lý nhận; actor tàu khác bị từ chối; không gửi HR yêu cầu gán quản lý. | staffingV2ShipsWithoutServiceAreasAndTechnicalApprovalHasItsOwnRevision qua trên PostgreSQL với quản lý tàu có quyền từ vessel, actor tàu khác bị loại khỏi inbox. Chưa đối chiếu đủ notification recipients qua API. | SUPERSEDED cho yêu cầu mới, giữ để regression V2 cũ |
| PO-AC02 | ASM gửi proposal không boong gợi ý, không cá nhân/giờ cá nhân; sửa/thu hồi hợp lệ; hoàn thành không chờ Ship/HR/OPS; lỗi bàn giao không cập nhật nửa chừng. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| PO-AC03 | Ship chỉ bố trí sau bàn giao, chọn B khác gợi ý A; chuyển HR trực tiếp; HR phân công một nhân viên một dịch vụ/chuyến; không xác nhận tàu lần hai; trả bổ sung đúng nhóm và revision. | Hai ca staffing PostgreSQL kiểm V2 bàn giao trực tiếp đến HR, nộp CRM/OPS và trả việc. Chưa bao phủ mọi tổ hợp phân công. | SUPERSEDED cho yêu cầu mới, giữ để regression V2 cũ |
| PO-AC04 | Gắn package không xác nhận cabin, đúng tàu/hạng/status/tồn kho; hai package chung hạng chia sẻ tồn kho; đổi tàu/version đánh giá lại, giữ booking cũ. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| PO-AC05 | Thành phần đã có không bind, không tạo trùng; nhiều occurrence đủ presence; bổ sung từng mục thiếu; optional/NOT_INCLUDED không chặn; tour sai stop/location bị từ chối; entitlement đúng version và giới hạn khi khách đăng ký. | Domain test bàn giao có chương trình mà chưa bind đã qua ở lần 111 ca. Runtime nhiều occurrence, tour và entitlement chưa kiểm đủ. | NOT_TESTED / HANDOFF_FE |
| PO-AC06 | Giá snapshot và maker-checker, readiness/sale riêng; khóa đồng nhất tất cả nhóm, direct API sai role/revision không ghi. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| PO-AC07 | Proposal đa trang/search/note/draft, batch 1–50 khác program update 1–200, retry/uncertain/partial errors, readback, numeric alignment và context đúng. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED / HANDOFF_FE |
| PO-AC08 | Shore excursion cùng phase guards với activity; lịch PLANNED đủ preparation; runtime registration hợp lệ vẫn hoạt động và lịch sử không reset. | Hai ca PostgreSQL xác nhận giờ tour dẫn xuất, giới hạn lần ghé cảng và giữ snapshot. Chưa kiểm đủ thao tác runtime của tour. | NOT_TESTED |
| SLOT-AC01 | requiresSchedule=true thiếu duration hoặc capacity hoặc giá trị không dương bị từ chối ở BE; dịch vụ thường không bắt buộc và không sinh lịch. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED |
| SLOT-AC02 | 08–22, 60 phút, capacity 3 sinh đúng 14 lượt, tổng 42 chỗ; không sinh 42 schedule records. | PostgreSQL fixedServiceSlotsGenerateDraftAndReuseStoredIds đọc 14 dòng và tổng 42 chỗ. | VERIFIED_PASS |
| SLOT-AC03 | Thời lượng 90 phút trong 08–22 sinh 9 lượt, bỏ dư 30 phút; không có lượt vượt giờ đóng. | JUnit ninetyMinuteSlotsDiscardTheRemainder xác nhận 9 lượt và phần dư 30 phút. | VERIFIED_PASS |
| SLOT-AC04 | Nhiều operational windows/giờ nghỉ, không sinh qua gap, đúng ngày/cảng/timezone; kiểm qua ngày nếu domain hỗ trợ. | JUnit crossMidnightWindowRestartsAtBusinessMidnight xác nhận mốc nửa đêm timezone nghiệp vụ. Nhiều khung và DST chưa kiểm. | NOT_TESTED |
| SLOT-AC05 | Generate/retry/concurrent generate idempotent, không duplicate hoặc overlap cùng service/pool. | PostgreSQL fixedServiceSlotsGenerateDraftAndReuseStoredIds giữ nguyên ID khi retry tuần tự; race hai transaction chưa kiểm. | NOT_TESTED |
| SLOT-AC06 | DRAFT có thể chuẩn bị nhưng không mở đặt; phase hợp lệ mới mở, không yêu cầu ASM tạo slot để bàn giao. | PostgreSQL generate tạo DRAFT, setOpen bị chặn khi chuyến DRAFT; ca gen draft pass. Chưa xác nhận mở thành công toàn luồng OPS. | NOT_TESTED |
| SLOT-AC07 | Khách chỉ chọn scheduleId đúng service/cruise, không nhận giờ tự nhập; sai scope, closed, past, advance notice, outside window bị chặn. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED |
| SLOT-AC08 | Capacity 3, đặt 1 rồi 2 thì hết, yêu cầu tiếp bị từ chối; hủy hợp lệ mở lại 1 chỗ; kiểm các trạng thái chiếm chỗ và hết hạn. | PostgreSQL xác nhận hủy và từ chối nhả chỗ, có thể đặt lại qua transaction mới. Chưa kiểm đủ case capacity 3 và không có expiry riêng cho ServiceRequest. | NOT_TESTED |
| SLOT-AC09 | Hai khách tranh chỗ cuối, chỉ một thành công; verify DB mới, không vượt công suất và không double charge/consume. | Khách gói và khách lẻ tranh một chỗ. Đọc lại một request thắng, một lần giữ quyền lợi và 0 lần consume trước phục vụ. Ca này chưa thực hiện thu tiền. | NOT_TESTED |
| SLOT-AC10 | Đổi giờ/số lượng thành công hoặc rollback giữ lịch cũ; retry cùng key trả kết quả cũ, key khác payload bị chặn. | PostgreSQL xác nhận đổi lượt, replay và xung đột key. Lượt đích đầy giữ đúng lịch cũ khi đọc lại sau transaction. | VERIFIED_PASS |
| SLOT-AC11 | Công suất hai chuyến tách biệt; nguồn lực vật lý dùng chung trong chuyến không bị nhân đôi kể cả các dịch vụ có duration khác nhau. | Quyết định mới thay hạn mức chung toàn chuyến bằng công suất riêng từng dịch vụ và kiểm chồng giờ khi xác minh cùng area/POS. Xem nhóm 8. | SUPERSEDED |
| SLOT-AC12 | Khách package/lẻ dùng chung capacity; giữ/consume/refund quyền lợi đúng policy, hết quyền lợi xử lý đúng, không bind từng schedule và không tính phí trùng. | PostgreSQL kiểm grant cạn khi lượt khác còn chỗ. Hủy và từ chối nhả ghế lẫn quyền lợi. Hoàn tất và retry chỉ ghi một ServiceUsage linked grant. POS riêng xác nhận hoàn hạn mức và rollback giao dịch. | VERIFIED_PASS |
| SLOT-AC13 | Đổi giờ/capacity/duration không sửa/xóa lịch có booking, không giảm dưới booked, không tạo lịch mới chồng lịch cũ; đóng đặt mới giữ booking. | PostgreSQL đổi duration 60 thành 30 phút, giữ slot có booking và đúng ID, thay lịch tương lai chưa đặt bằng hai DRAFT, retry giữ nguyên kết quả. Ca pool đã xác nhận đóng lượt vẫn giữ chỗ. Thay giờ khung đã có slot hiện trả 409. | VERIFIED_PASS |
| SLOT-AC14 | Lịch sử ServiceSchedule/ServiceRequest/price/entitlement snapshot và consumer POS/quota/catalogue/booking không regression. | Chưa có bằng chứng đủ cho toàn bộ nhánh BE. | NOT_TESTED |
| SLOT-AC15 | FE preview/list đúng 14 lượt, hiện còn/hết/closed riêng, chọn ngày/slot, không ô giờ tự do, giữ draft khi race/API lỗi. | Checklist bàn giao. Chờ kiểm thử FE. | HANDOFF_FE |
| SLOT-AC16 | OPS và nhân viên đúng scope, actor ngoài scope bị từ chối; API generate/list/close/readback đúng dữ liệu. | MockMvc xác nhận scope OPS, CRM 403, stale revision 409 và readback sau ghi khung. Chưa kiểm đủ nhân viên và API mở đặt. | NOT_TESTED / HANDOFF_FE |
| SLOT-AC17 | Cài mới/nâng cấp PostgreSQL QA, Flyway validate, dữ liệu danh mục và booking cũ được bảo toàn. | Flyway cài mới V26 validate thành công với 25 migration đã áp dụng. DB nâng cấp xác nhận V176 và index bằng kết nối riêng. Bảo toàn booking cũ chưa được đối chiếu bằng fixture trước/sau. | NOT_TESTED |

## Nguồn bằng chứng

- PostgreSQL 16 QA, Fresh Flyway V26 và Legacy V176 được kiểm tách riêng. Mô tả lệnh, dữ liệu đọc lại và kết quả lần chạy trong [báo cáo triển khai](BE_IMPLEMENTATION_REPORT.md).
- 50 ID trong prompt tổng hợp. Các ca chỉ kiểm UI được chuyển qua [bàn giao FE](BE_FE_HANDOFF.md).

## Đối chiếu 12 nhóm trọng tâm

| Nhóm | AC nguồn | Phạm vi hoặc bằng chứng |
|---|---|---|
| 1. Workflow xuyên role | PO-AC01–03, PO-AC06 | Có ca luồng V2 đến OPS. Phiên xuyên đến khách trong cùng fixture chưa được nghiệm thu đầy đủ. |
| 2. Quản lý tàu | PO-AC01, A | Yêu cầu mới dùng Ship Manager được HR chỉ định. Hồ sơ có hrBeforeShip=false giữ phạm vi theo tàu. |
| 3. Bố trí và rollback | 04-AC01–08 | Có bằng chứng lưu khác boong, sai quyền/revision và rollback đọc lại riêng. Các nhánh FE giữ HANDOFF_FE. |
| 4. Nhân sự | PO-AC03 | Có ca V2 và HR độc quyền một người một dịch vụ. |
| 5. Package và cabin | PO-AC04–05, 06-AC05 | Các ca Phase03 kiểm đối chiếu cabin và công suất vật lý dùng chung. FE giữ priceRevisionId. |
| 6. Activity và tour | 08-AC01–10, PO-AC08 | Có ca DRAFT, availability và lịch tour. Chưa kiểm đủ mọi thao tác runtime tour. |
| 7. Sinh lượt | SLOT-AC01–06, SLOT-AC13 | Có chia khung, idempotency tuần tự, qua nửa đêm và tái sinh với booking lịch sử. |
| 8. Độc lập công suất và concurrent | SLOT-AC08–09, SLOT-AC11 | Công suất theo dịch vụ. Chồng giờ chỉ bị chặn khi cùng nguồn lực hiện hành được xác minh. |
| 9. Hủy và đổi lịch | SLOT-AC08, SLOT-AC10, SLOT-AC13 | Có kiểm readback sau race, lỗi đổi lượt, retry và hủy. |
| 10. Quyền lợi và giá | PO-AC05–06, SLOT-AC09, SLOT-AC12, SLOT-AC14 | Ca giữ/nhả/consume, POS và idempotency. Tranh chỗ giá 0 và POS trả phí dùng fixture riêng. |
| 11. Quyền và toàn vẹn | 04-AC03–04, 06-AC06–07, PO-AC06–07, SLOT-AC07, SLOT-AC16 | Đã kiểm một số 403/409 và rollback. Giữ verdict từng nhánh ở phần trên. |
| 12. Migration và regression | SLOT-AC17, SLOT-AC14 | V26/V27 và V176/V177 đã validate trên QA. Tinh giản mới giữ lịch sử migration. |

AC 06-AC01–04, 08-AC04, 08-AC07 và SLOT-AC15 có yêu cầu trình bày/điều hướng được bàn giao FE. Các AC giao nhau được nhóm tại bảng này và giữ nguyên ID để truy vết.


## Nghiệm thu theo prompt mới

| Nhóm | Phạm vi và bằng chứng |
| --- | --- |
| A · Phân công | Ca PostgreSQL dùng cùng chuyến để đi qua CRM, ASM, HR, Ship được chọn, CRM và OPS được chọn. Trạng thái, phạm vi đọc/duyệt, revision cũ và người nhận thông báo Ship/OPS đã được kiểm. Đã kiểm HR phân người trước placement, Ship trả HR và gửi lại giữ nhân viên qua bố trí area/POS đến OPS duyệt. MockMvc trên cùng chuyến đã kiểm Ship → HR, CRM → Ship và CRM → HR. OPS → CRM và duyệt đã kiểm qua service. API hồ sơ đã kiểm 422 thiếu lựa chọn gói và 403 ngoài phân công. Còn ca thành công qua API hồ sơ khi fixture thương mại đủ điều kiện. |
| B · Nhân viên | 23 ca kiểm HTTP, account, import PostgreSQL và workbook qua trên baseline tích hợp. CAPTAIN dùng hồ sơ chức vụ đã xác thực. |
| C · Excel | Đã dùng template tải thật và kiểm upload, preview, confirm, đọc lại PostgreSQL, retry và confirm đồng thời. |
| D · Đặt chỗ | PostgreSQL đã kiểm sự độc lập giữa dịch vụ, xung đột cùng placement, giữ lượt đã đặt khi sinh lại, hủy, hoàn thành, NO_SHOW và đổi lượt theo phạm vi Phase05. |
| E · Package, cabin và chương trình | Worktree mới chạy 3 ca PostgreSQL Phase03, 1 ca package coverage và các ca quyền chọn mô hình hoạt động và bộ lọc tour. Chưa nghiệm thu lại tất cả tình huống runtime. |
| F · Database | PostgreSQL QA cô lập áp dụng V178–V180 khi nâng cấp. Cài mới Flyway thực thi 29 migration, tới V30, validate thành công. |


## Phiên bản giá gói vé READY

| Phạm vi | Kết quả |
| --- | --- |
| ASM tạo và đọc giá | MockMvc PostgreSQL xác nhận 200, trạng thái READY, ID giá hiện hành, quyền đúng ASM và 409 với revision cũ. |
| Chọn giá trong hồ sơ | Phase03 lưu lựa chọn với READY, tự chuyển lựa chọn sang giá mới, tăng revision lựa chọn, giữ bản ghi cũ. |
| Duyệt hồ sơ và điều khoản | Kiểm bước duyệt giá của hồ sơ và hồi quy quyết định hồ sơ. Chưa có ca dương xuyên HTTP qua tất cả vai trò trên cùng chuyến có gói và điều khoản hợp lệ. |
| Khách và booking | Phase03 chặn mua bằng READY, kiểm giá đã duyệt và snapshot khi đổi phiên bản gói. |
| Route cũ và dữ liệu | Kiểm 410, Flyway cài mới V31, nâng cấp QA V181 và khóa checksum. |


## Danh mục thuế và phí cảng

| Phạm vi | Kết quả |
| --- | --- |
| Phủ danh mục | Bản sao PostgreSQL QA có 249 cảng và 996 dòng nội bộ. Tạo một cảng Singapore trong giao dịch xác minh đủ bốn dòng hoạt động. |
| Quyền và luồng thương mại | MockMvc từ chối CRM ghi thuế. CRM phụ trách đọc tự động, OPS chưa nhận hồ sơ bị chặn. Ba ca contract HTTP xác minh 410 và không ghi yêu cầu cũ. |
| Lượt qua cảng và thay thế | Ca PostgreSQL kiểm chuyến nội địa, quốc tế, lượt ghé lặp hợp lệ, trùng lượt đầu/cuối và một biểu phí được dùng. Đổi sang giá công bố giữ dòng nội bộ cũ đã đóng hiệu lực. |
| Thuế và snapshot | Phí nội bộ tính thuế riêng. Phí công bố đã bao gồm VAT giữ mức công bố. Booking và hộp báo giá hồi quy qua. Tỷ giá, giá vé hỗn hợp và thuế ngoài chính sách được hỗ trợ cần xác minh riêng. |
| Migration | Flyway cài mới đến V34, PostgreSQL QA nâng cấp V184 và kiểm khóa checksum. Bộ hồi quy 11/11, 0 lỗi, 0 bỏ qua. |
| Một chuyến nội địa qua HTTP | 1/1 trên PostgreSQL QA. Từ chuẩn bị hồ sơ theo từng vai trò đến mở bán, báo giá 1.276.000 VND, tạo booking, xác nhận hợp đồng và thanh toán mô phỏng bằng Finance Officer, đọc lại booking Confirmed sau khi OPS đổi phí. Chuyến và lịch trình ban đầu dùng fixture. |

### Booking V3 chỉ chọn cabin

| Tiêu chí | Bằng chứng |
| --- | --- |
| Báo giá từ giá phòng đã duyệt | Suite Phase03 tạo hai báo giá VND trên chuyến thật đã mở bán. Giá phòng đã duyệt được cấp qua test spy, còn điều khoản, báo giá và booking chạy trên PostgreSQL QA. |
| Giữ cabin độc quyền | Booking đầu lưu Draft theo tổng tiền trong quote. Booking thứ hai dùng quote riêng cho cùng cabin bị từ chối. Fixture rollback và chạy tiếp hồi quy tranh cabin cuối của fare package. |
| Hồi quy và tài liệu | 20/20 ca đạt, gồm 19 ca BookingService và 1 ca tích hợp Phase03. Kiểm tra tài liệu đạt 917 route. |
| Chưa có bằng chứng | Mở bán chuyến V3 chỉ có cabin, HTTP từ tạo chuyến đến thanh toán, sửa nhóm phòng, package riêng, voucher, quota quyền lợi và POS. |

### Mở bán V3 chỉ cabin

Ca tích hợp PostgreSQL Phase03 kiểm preflight không có fare, mở bán `CABIN_ONLY`, dữ liệu khám phá công khai theo loại phòng và báo giá thanh toán từ giá VND trong snapshot. Snapshot trạng thái APPROVED được dựng bằng bộ tạo snapshot thật, cổng READY nhân sự được giả lập. Ca này không thay thế nghiệm thu HTTP CRM trình hồ sơ, OPS duyệt và thanh toán trên cùng chuyến.


## Hoàn thiện V3 Final Refactor (V52–V54 / V202–V204)

| Nhóm | Phạm vi triển khai | Bằng chứng kiểm thử |
| --- | --- | --- |
| A · CRM & Workflow V3 | V3 mặc định, explicit V2 trả 410 `STAFFING_V2_CREATION_RETIRED`, gate đủ captain/crew/housekeeping trước dispatch, API `GET /options`, `GET`, `PUT /managers`, `POST/DELETE /company-staff`, bỏ HR khỏi `departmentProgress` V3. | Biên dịch sạch + kiểm contract controller/service. |
| B · Nguồn cung & Giá chính thức | Bỏ `null->0` ở `ServicepackageService`, bổ sung `internal_guidance_allowed/source` + API chọn nhân viên hướng dẫn nội bộ, kế thừa station `LONG_TERM`, `ApprovedProgramPriceService` dùng chung (xử lý generated slot & `PROGRAM_PRICE_AMBIGUOUS`), mặc định `CABIN_ONLY` cho hồ sơ V3. | Biên dịch sạch + Flyway V52/V202. |
| C · Service Bundle, Voucher & Booking | `CruiseServiceBundleService/Controller` (chỉ service+activity, giá từ thành phần, voucher %/cố định chỉ giảm gói, quota độc lập), `BookingService` cabin+package quote/verify/hold/confirm, `BookingServicePackageSnapshot` + grant chung `BookingFareBenefitSnapshot`, retire promo hardcode 410 `PROMO_CODE_RETIRED`. | `V3FinalAcceptanceTest` (3/3 PASS: 16,160,000 VND math, voucher caps/expiry, 410 promo), `BookingServiceTest` (19/19 PASS), Flyway V53/V203. |
| D · Thuế, POS & Hóa đơn | `PosService` đọc giá approved + check `schedule.serviceId` + tính thuế từ `TaxRate` + lưu tax snapshot trên `Charge`; `InvoiceService` tách dòng V3 booking invoice & giữ `Charge.taxAmount` trên onboard invoice. | `InvoiceServiceTest` (5/5 PASS sau khi sửa mock `findByIdForUpdate`), Flyway V54/V204. |
| E · Bảo hiểm, Quy định & Kinh tế | API optional insurance add-on (Finance tạo + public đọc), `CruisePassengerCoverage` snapshot theo khách, `BookingContract.regulation_snapshot` bất biến khi accept, tích hợp `CruiseSupplyAssignment` vào `economicsForecast`. | Biên dịch sạch + Flyway V54/V204. |
| F · Migration & Inventory | `MigrationChecksumLockTest` (V1–V54 & V1–V204), `FlywayMigrationPostgresIntegrationTest` fresh V54 & upgrade V204 từ clone `casms`, `scripts/sequence_docs.py`. | Flyway fresh V1->V54 PASS, legacy V1->V204 PASS; `MigrationChecksumLockTest` 3/3 PASS; `scripts/sequence_docs.py --check` PASS. |

### Bổ sung sau audit V3 (Post-e0202314)

| Hạng mục | Kết quả triển khai & kiểm thử |
| --- | --- |
| 1 · `CruiseServiceBundleService` SQL & quota | Đã sửa `bp.participation_status <> 'Cancelled'`, `b.booking_status = 'Confirmed'`, `benefit_type = 'INCLUDED'`, chuẩn hóa auto-voucher (`null`). Đã xác minh trên PostgreSQL thật (`casms_v3_e2e_qa`): tạo bundle 800k/720k, public available quota `5 -> 2` sau booking hold. |
| 2 · `BookingResourceSelection` & `BookingService` | Đã đưa `servicePackageId`, `servicePackageRevision`, `packageVoucherCode`, `optionalInsuranceSelectionId` vào `matchKey()` & idempotency; persist từ `matchedQuoteLines`; flush JPA trước JDBC insert. Đã xác minh trên PostgreSQL thật: reject `400 QUOTE_SELECTION_MISMATCH` khi bỏ `optionalInsuranceSelectionId`, tạo booking `201 Created` khi khớp quote. |
| 3 · `PosService` & Quote `TaxRateCatalog` | Đã thay query cũ bằng `"TaxRateCatalog"` theo loại dịch vụ, phạm vi & ngày hiệu lực (ưu tiên `VAT_REDUCED_ELIGIBLE` 8% cho dịch vụ đủ điều kiện trong kỳ hiệu lực, `VAT_STANDARD` 10% cho nhóm loại trừ/ngoài kỳ hiệu lực, không fallback 0 -> `422 TAX_CATALOG_POLICY_MISSING`). Xác minh thực tế trên POS bán dịch vụ `SPA` (`800k` + `8%` = `864k`). |
| 4 · Thuế cấu phần Quote/Invoice | Đã phân bổ voucher gói dịch vụ theo tỷ lệ vào từng thành phần (`SERVICE`/`ACTIVITY`) trước khi tính thuế từng thành phần từ `TaxRateCatalog`; snapshot `cabinTaxAmount`/`packageTaxAmount` trên `QuoteLineItem` để `InvoiceService.generateBookingInvoice` đọc trực tiếp và khớp tổng `quotedTotal` trên PostgreSQL thật. |
| 5 · `economicsForecast` V3 | Chuyến V3 bắt buộc `forecastRoomsByType` (không fallback `fare * pax`), kiểm sức chứa cabin/số gói/giá cabin, chỉ loại dòng chi phí nhân lực trùng `supply_assignment_id` hoặc vị trí `ALL_IN`. Đã xác minh trên PostgreSQL thật: fare-only trả `INCOMPLETE`, room-mix hợp lệ trả `COMPLETE`. |
| 6 · Retire legacy endpoints | Đã chặn ghi legacy trên chuyến V3: `410 STAFFING_V2_CREATION_RETIRED`, `410 SALE_TERMS_SETUP_RETIRED`, `410 LEGACY_FARE_PACKAGE_RETIRED_FOR_V3`, `410 LEGACY_PRICING_POLICY_RETIRED_FOR_V3`, `410 PROMO_CODE_RETIRED`; giữ nguyên migration & dữ liệu lịch sử. |
| 7 · Flyway & `InvoiceServiceTest` | Đã chứng minh và sửa nguyên nhân 3 ca `InvoiceServiceTest` (`findById` -> `findByIdForUpdate` mock): **30/30** unit test (`BookingServiceTest` 19/19, `InvoiceServiceTest` 5/5, `MigrationChecksumLockTest` 3/3, `V3FinalAcceptanceTest` 3/3) PASS. |
| 8 · HTTP E2E PostgreSQL (`V3EndToEndHttpPostgresIntegrationTest`) | **1/1 PASS hoàn chỉnh** trên PostgreSQL thật (`casms_v3_e2e_qa`), không mock `APPROVED`, chạy đủ: legacy retire 410 (`V2`, `sale-terms`, `cruise-packages`) -> CRM workforce/managers/budget/proposals -> `economicsForecast` (`INCOMPLETE` khi chỉ có fare, `COMPLETE` khi có cơ cấu phòng V3) -> V3 staffing dispatch (`PENDING_ASM`) -> ASM supply/guidance/price/complete (`PENDING_FINANCE`) -> Finance baseline+optional insurance (`PENDING_SHIP_REVIEW` + kế thừa station) -> Ship `SHIP_CHECKED` (`SHIP_REVIEWED`) -> CRM submit -> OPS approve + ready + open-sale -> ASM service bundle (800k/720k) -> Guest quote + tamper reject 400 + booking 201 + quota `5->2` + contract accept 200 (`regulation_snapshot` bất biến) + thanh toán mô phỏng + confirm (`Confirmed`, 3 grant `BookingFareBenefitSnapshot`, `CruisePassengerCoverage` `CONFIRMED`) -> đổi thứ tự 2 khách cùng cabin (`Pax WithPkg` nhận đúng gói, quota `2->1`) + hủy booking nhả quota (`1->2`) -> dùng quyền lợi đã mua (tiêu thụ grant, `0` Charge/`0` OnboardTransaction, không thu tiền trùng) -> booking invoice tách dòng khớp tổng -> mở phiên POS thật (`POST /pos-terminals/{id}/sessions`) + bán POS thật (`POST /pos/sales`: `800k` giá đã duyệt + `VAT_REDUCED_ELIGIBLE` 8% = `64k` thuế, `864k` phải thu trên `Charge` & `OnboardTransaction`) -> onboard `FinalStatement` invoice (`64k` thuế / `864k` tổng) -> đăng ký payment method sandbox + `POST /api/v1/settlements` + `process` (`Completed`, `outstandingBalance=0`). Tổng bộ test chạy cùng lượt: **31/31 PASS**. |


## V60/V210 Final Supplier, Menu & Scope Completion Matrix

| Hạng mục | Kiểm chứng thực tế (PostgreSQL 16) | Trạng thái |
|---|---|---|
| V60 fresh & V210 upgrade + Checksum lock | `MigrationChecksumLockTest` (3/3), `casms_v60_fresh_qa` (V1..V60), `casms_v210_qa` (clone local `casms` V209→V210) | PASS |
| Audit SQL (`Supplier_Menu_Scope_Audit.sql`) | 0 dòng vi phạm trên cả 12 bảng kiểm tra; 365Aplus sạch về `SHORE_TOUR`; 52 NCC hoàn thiện; MD-SVC-003/029 có menu món gọi; 7 menu hoạt động | PASS |
| Capability guards & Readiness API | `SupplierMenuAndScopeCompletionPostgresIntegrationTest` (4/4): 365Aplus chặn menu/team/gỡ capability, CREW_SUPPLY chặn HOUSEKEEPING team/roster, aggregate save + atomic rollback, retired offering bị loại | PASS |
| OPS Read-Only Reference Catalogs | `GET /ship-types` (200), `GET /servicepackage/products` (200), `GET /suppliers/reference-options` (200), `DELETE /servicepackage/products/{id}` (403), `POST /ship-types/from-stored` (403) | PASS |
| Regression BE-R04, BE-R11..BE-R14, V59 | `ActivitySupplyConsistencyAndIdempotencyPostgresIntegrationTest` (5/5), `AsmProgramAuthorizationPostgresTest` (4/4), `V59PlanningCompletionPostgresTest` (2/2) trên DB V60 | PASS |


## SUP-R01 .. SUP-R08 Post-Integration Acceptance Matrix

| Hạng mục | Kiểm chứng thực tế (PostgreSQL 16) | Trạng thái |
|---|---|---|
| SUP-R01 Readiness (Insurance `ESTIMATE`, ngày hiệu lực, thiếu menu theo offering) | `SupplierMenuAndScopeCompletionPostgresIntegrationTest.supR01_and_supR04_readinessAndRetiredWorkforce` | PASS |
| SUP-R02 Thống nhất Activity/Service menu (expired, stale 409, null flag, price reason, stock) | `SupplierMenuAndScopeCompletionPostgresIntegrationTest.supR02_unifiedActivityMenuValidation` | PASS |
| SUP-R03 & SUP-R08 Aggregate multi-offering, reuse no-dup, unit rollback, cross-contract, `GET supply-catalog` | `SupplierMenuAndScopeCompletionPostgresIntegrationTest.supR03_and_supR08_multiOfferingAggregateAndSupplyCatalog` | PASS |
| SUP-R04 Retired offering workforce/menu/supply consistency | `SupplierMenuAndScopeCompletionPostgresIntegrationTest` (7/7), `V55WorkforceMenuPosUnitTest` (6/6) | PASS |
| Regression BE-R04, BE-R11..BE-R14, V59, Checksum lock | `MigrationChecksumLockTest` (3/3), `ActivitySupplyConsistencyAndIdempotencyPostgresIntegrationTest` (5/5), `AsmProgramAuthorizationPostgresTest` (4/4), `V59PlanningCompletionPostgresTest` (2/2) | PASS |
| Audit V210 (`scripts/Supplier_Menu_Scope_Audit.sql` trên DB `casms` V210) | 0 dòng vi phạm trên toàn bộ bảng kiểm tra | PASS |

## Hoàn thiện 3 Nhóm Nhà Cung Cấp & Danh Mục Bảo Hiểm (V62/V212)

| Hạng mục | Kiểm chứng thực tế (PostgreSQL 16) | Trạng thái |
|---|---|---|
| Migration V62 fresh & V211→V212 upgrade + Checksum lock (`1255981060`) | `MigrationChecksumLockTest` (3/3), `casms_v62_qa` (V1..V62), `casms_v212_qa` (clone local `casms` V211→V212: `15 -> 42` gói, `9 -> 36` gói NCC, `Ship/ShipType/Cruise/Booking` giữ nguyên) | PASS |
| Audit SQL (`scripts/Insurance_Catalog_Audit.sql` trên V212 QA) | 3/3 NCC bảo hiểm thuần (`Bảo Minh`, `Bảo hiểm Bảo Việt`, `Bảo hiểm PVI`) phủ đủ 12/12 slot (Nội địa/Quốc tế × Thấp/Trung bình/Cao × Cơ sở/Bổ sung); 0 liên kết sai; 0 sai lệch chủ sở hữu lịch sử | PASS |
| OPS CRUD gói bảo hiểm, RBAC & ràng buộc 3 nhóm | `InsuranceSupplierCatalogAndCruiseIntegrationTest.insuranceCrud_rbac_contractBlock_and_readiness`: CRUD + duplicate 409 + stale revision 409 + deleteUnused 204, Finance 403 trên OPS CRUD, non-INSURANCE 422, thuần INSURANCE chặn tạo hợp đồng thường (`422 INSURANCE_SUPPLIER_CONTRACT_NOT_APPLICABLE`), readiness 3 nhóm (`supplierGroup` + `applicableActions`) | PASS |
| Luồng Finance chuyến (`plan-options`, `BASELINE`, `OPTIONAL_ADDON`, snapshot) | `InsuranceSupplierCatalogAndCruiseIntegrationTest.cruiseInsurance_planOptions_baseline_optionalAddon_and_snapshotProtection`: RBAC Finance được phân công, chặn optional trước baseline (`409`), chặn lệch giá client (`409 INSURANCE_PLAN_TERMS_CHANGED`), xác nhận baseline + lưu `planCode`, chặn xóa gói đang tham chiếu (`409`), retire gói vẫn bảo toàn snapshot chuyến, optional create/update/retire, đọc lại lịch sử `plan_code = NULL` | PASS |
| Hồi quy CRUD Supplier, Classification 409, Supply Catalog & Activity Supply | `SupplierMenuAndScopeCompletionPostgresIntegrationTest` (10/10), `ActivitySupplyConsistencyAndIdempotencyPostgresIntegrationTest` (5/5), `RolePermissionInitializerTest` (12/12), `V55WorkforceMenuPosUnitTest` (6/6) | PASS |

## Cruise Plan API Recovery (CR-01/CR-02), Cabin Pricing & Regulation Completion

| Hạng mục | Kiểm chứng thực tế (PostgreSQL 16) | Trạng thái |
|---|---|---|
| CR-01 & CR-02 Root Cause (`SQLState 42883` `Cabin.cabin_type VARCHAR` vs enum) | Tái hiện & xác minh truy vấn cố định trực tiếp trên DB `casms` legacy V211 cho chuyến `6e48faf9-68fc-429d-bae4-3dddc553c34d` (`200 OK`, 0 lỗi SQL) | PASS |
| Công thức giá cabin thống nhất & stale detection | `CruisePlanCabinPricingAndRegulationPostgresIntegrationTest.cr01_cr02_and_unifiedCabinPricing`: nhiều cabin cùng loại, chuyến không tàu/không cabin/trong ngày (`nights=null`, không mặc định 1 đêm), `adjustmentPercent`, `STALE_REVISION` 409, đổi số đêm → `stale=true` + blocker `CABIN_RATE_PROPOSAL_STALE`, quyền CRM sai phạm vi 403 | PASS |
| Tự động gán quy định chung, quy định riêng & đọc lịch sử | `CruisePlanCabinPricingAndRegulationPostgresIntegrationTest.regulations_autoGeneral_privateCrud_scopeDateChange_and_historicalReadback`: DOMESTIC (ALL+DOMESTIC), INTERNATIONAL (ALL+INTERNATIONAL), `privateRevision=0` không ghi DB trên GET, thiếu scope → `CRUISE_SCOPE_REQUIRED`, `PUT` + `If-Match` 409, xóa nội dung riêng, đổi scope đồng bộ lại, `GET .../versions/{documentVersionId}` đọc đúng bản lịch sử | PASS |
| Hồi quy Quy định, Bảo hiểm, Supplier & Checksum | `RegulationDocumentServiceTest`, `InsuranceSupplierCatalogAndCruiseIntegrationTest`, `SupplierMenuAndScopeCompletionPostgresIntegrationTest`, `MigrationChecksumLockTest` trên PostgreSQL V1..V62 | PASS |
| Shore Tour Supply Catalog (`excursions[]` đa nhà cung cấp) | Audit 215 offering tour (`0` lỗi dữ liệu, tới 12 NCC dùng chung 1 định nghĩa tour); `CruisePlanCabinPricingAndRegulationPostgresIntegrationTest.shoreTourSupplyCatalog_multiSupplierSharedExcursion` xác minh 2 NCC cùng cung ứng 1 tour đều trả đủ `excursionName`, `destinationName`, `operationalReady=true`, `blockers=[]` | PASS |

## Workforce, Supplier Group Lock, Manager 409, Ship Change & V3 Service Bundle Completion (2026-12-09)

| Hạng mục | Kiểm chứng thực tế (PostgreSQL 16) | Trạng thái |
|---|---|---|
| Task 1 · Duyệt định mức nhân sự 422 (`d7cf3c96-...`) | Xác nhận log `WORKFORCE_REQUIREMENT_TARGET_REQUIRED` trên `PRD26-REQ-L` (`ship_id=NULL, ship_type_id=NULL`); `WorkforceSupplierAndServiceBundlePostgresIntegrationTest.workforceApprovalAndSupplierGroupLock`: thiếu target trả `canApprove=false` + 422, `ESTIMATE` đầy đủ duyệt trực tiếp thành `APPROVED`, trùng phạm vi trả `409 WORKFORCE_REQUIREMENT_SCOPE_OVERLAP` | PASS |
| Task 2 · Khóa nhóm nhà cung cấp (`SUPPLIER_GROUP_LOCKED`) | Audit DB `casms` (46 `SERVICE_ACTIVITY`, 6 `STAFFING`, 3 `INSURANCE`, 0 xung đột); test xác nhận NCC có hợp đồng hết hạn bị khóa chuyển nhóm (`409 SUPPLIER_GROUP_LOCKED`, `groupLocked=true`), NCC chưa có dữ liệu đổi nhóm thành công | PASS |
| Task 3 · Phân công quản lý 409 (`8e6e3603-...`) | Xác nhận log `CRUISE_STAFFING_ALREADY_DISPATCHED`; `WorkforceSupplierAndServiceBundlePostgresIntegrationTest.managerAssignmentNoOpAndShipChangePolicy`: lưu lại đúng 3 quản lý sau bàn giao trả `200 OK` (no-op), thay đổi quản lý sau bàn giao trả `409`, `summary()` trả `canEditManagers=false` + `managerEditBlockers` | PASS |
| Task 4 · Đổi tàu chuyến nháp V3 vs chuyến có booking | Test xác nhận chuyến nháp V3 chưa có booking (có `SERVICE_BUNDLE`) trả `canProceed=true` + `postChangeReviewItems`; chuyến có booking `Confirmed` bị chặn với `actionableBlockers` chứa `CONFIRMED_BOOKINGS` | PASS |
| Tasks 5–9 · Gói dịch vụ V3, tự sinh mã, component-options không cần `ServiceSchedule`, mẫu danh mục & CRUD | `WorkforceSupplierAndServiceBundlePostgresIntegrationTest.v3ServiceBundlesTemplatesHandoffAndRemoval`: dịch vụ qua `CruisePlannedService` (0 `ServiceSchedule`) hiển thị `eligible=true` tại `component-options`, tạo gói không nhập mã sinh `PK-xxxx` + tính `gross/discount/net/priceStatus`, sửa tăng `commercialRevision` giữ mã bất biến, áp dụng mẫu tương thích tạo gói độc lập, mẫu thiếu thành phần trả `422 SERVICE_PACKAGE_TEMPLATE_COMPONENTS_MISSING` | PASS |
| Tasks 10–11 · Bàn giao ASM V3 & gỡ dịch vụ nguyên tử | Bỏ legacy `DepartureFarePackage` blockers khỏi chuyến V3; `DELETE /cruise-plans/{id}/services/{serviceId}` chặn `409 CRUISE_SERVICE_IN_USE_BY_PACKAGE` kèm `affectedPackages[]`, gỡ sạch nguyên tử khi hết phụ thuộc và bảo toàn bản ghi master `"Service"` | PASS |
| Hồi quy toàn diện (PostgreSQL V1..V62, 0 Skipped) | `WorkforceSupplierAndServiceBundlePostgresIntegrationTest` (3/3), `InsuranceSupplierCatalogAndCruiseIntegrationTest` (2/2), `CruisePlanCabinPricingAndRegulationPostgresIntegrationTest` (3/3), `MigrationChecksumLockTest` (3/3), `RegulationDocumentServiceTest` (1/1), `SupplierMenuAndScopeCompletionPostgresIntegrationTest` (10/10) — **Tổng: 22/22 PASS, 0 Failures, 0 Errors, 0 Skipped** | PASS |

