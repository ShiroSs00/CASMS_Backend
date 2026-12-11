# QA · Gói du thuyền và chương trình ASM

## 1. Kiểm thử Unit / MockMvc (không dùng cơ sở dữ liệu — mocked)

Lệnh chạy (Maven 3.9+, Java 21 release target, profile `junit`):

```powershell
mvn.cmd -Pjunit "-Dtest=CruisePackageProgramTest,CruisePackageProgramMvcTest,CruiseWorkHandoffServiceTest" test
```

| Kiểm thử | Loại | Số ca chạy | Đạt | Lỗi/Thất bại | Bỏ qua | Phạm vi |
|---|---|---:|---:|---:|---:|---|
| `CruisePackageProgramTest` | Unit (mocked) | 9 | 9 | 0 | 0 | Gói không có tour, đủ tour, thiếu tour, nhóm theo nguồn, danh sách rỗng, lưu hỗn hợp, dịch vụ có/không có lịch, thiếu trường và gửi lại revision cũ |
| `CruisePackageProgramMvcTest` | Standalone MockMvc (mocked) | 3 | 3 | 0 | 0 | Hợp đồng JSON modal, validation trường lồng nhau (`400 VALIDATION_FAILED`), mã lỗi và chi tiết từng dòng |
| `CruiseWorkHandoffServiceTest` | Unit (mocked) | 5 | 5 | 0 | 0 | Chặn hoàn tất ASM khi thiếu thành phần bắt buộc và hồi quy các nhánh bàn giao |
| **Tổng Unit/MVC** | **Mocked** | **17** | **17** | **0** | **0** | Không chứng minh SQL thật, transaction rollback hay Spring Security filter |

## 2. Kiểm thử tích hợp trên PostgreSQL thực (disposable local container)

Môi trường cô lập: container Docker tạm thời `postgres:16-alpine` (`--rm`, `--tmpfs /var/lib/postgresql/data`), bind loopback `127.0.0.1:55475/casms75_test` (khớp guard allowlist của test), `CASMS_FLYWAY_LOCATIONS=classpath:db/migration` (V1–V22 canonical, `StaffingRequest` có `requested_at`, không có `created_at`). Tắt toàn bộ email/SePay ngoài (`CASMS_*_EMAIL_ENABLED=false`, `SEPAY_ENABLED=false`). Không chạm vào cơ sở dữ liệu ứng dụng.

Lệnh chạy các ca tích hợp trọng tâm của Prompt 01:

```powershell
mvn.cmd -Pjunit "-Dtest=CruisePackageProgramPostgresIntegrationTest,ItineraryProgramsPostgresIntegrationTest#planAndProgramGetsWorkOnCanonicalStaffingRequestSchema+staffingApprovalSummaryOrdersByRequestedAtNotUpdatedAt" test
```

| Kiểm thử | Loại | Số ca chạy | Đạt | Lỗi/Thất bại | Bỏ qua | Phạm vi xác minh trên PostgreSQL thật |
|---|---|---:|---:|---:|---:|---|
| `CruisePackageProgramPostgresIntegrationTest` | Real PostgreSQL + Spring Security + Real TX | 5 | 5 | 0 | 0 | (1) `program-check` nhóm nguồn dùng chung qua 2 offer cùng tên giữ `offerId` riêng, loại trừ `EXCURSION`, bỏ qua occurrence/schedule `CANCELLED` và proposal sai tàu; (2) `program-update` hỗn hợp (`ACTIVITY` + `SERVICE` có lịch + walk-in `SERVICE`), readback thật `OnboardActivity`/`CruiseServiceLocationRequest`/`ServiceSchedule`/`CruisePlannedService`/`DepartureFarePackageBenefit`, chặn stale revision (`409`) không tạo trùng, chặn sai `benefitId`/`offerRevision`/thiếu hoặc trùng target/trùng resource (`409 FARE_PROGRAM_STALE`); (3) **Rollback transaction thật** không outer `@Transactional`: item 1 đã ghi & flush, item 2 lỗi domain `422 ACTIVITY_AREA_DECK_MISMATCH`, đọc lại trong transaction mới xác nhận 0 writes và revision chuyến/offer nguyên vẹn; (4) **Full Spring Security HTTP + object scope**: anonymous (`403`), `CRUISE_MANAGER` (`403`), `SHIP_MANAGER` (`403`), ASM khác assignee (`403`), ASM đã `COMPLETED` (`GET 200 canUpdate=false`, `POST 403`), đúng ASM `IN_PROGRESS` (`GET 200 canUpdate=true`), DB không đổi sau mọi request bị chặn; (5) `createOffer`/`upgradeOffer` thiếu tour bờ (`422 FARE_PACKAGE_SHORE_TOURS_MISSING` với `packageName` + `missingTours`), 1 occurrence auto-bind, 2 occurrence giữ manual, bind sai nguồn (`422 FARE_SHORE_TOUR_MISMATCH`), cổng hoàn tất ASM vẫn chặn `INCLUDED_BENEFIT_UNAVAILABLE` dù `program-check` rỗng |
| `ItineraryProgramsPostgresIntegrationTest` (Prompt 01 regressions) | Real PostgreSQL + MockMvc | 2 | 2 | 0 | 0 | (1) Schema canonical xác nhận `StaffingRequest` có `requested_at` và không có `created_at`; `GET /cruise-plans/{id}` + `/program-options`, `/activities`, `/excursions`, `/serving-windows`, `/operational-windows` trả `200`, `staffingApproval=null` khi rỗng hoặc chỉ có `CANCELLED`/`RETURNED`, trả đúng request hoạt động; (2) Sắp xếp `ORDER BY requested_at DESC, request_id DESC`: request cũ có `updated_at` mới hơn không bị chọn nhầm thay request mới, và tie-break `request_id DESC` khi cùng `requested_at` |
| **Tổng tích hợp Prompt 01** | **Real PostgreSQL** | **7** | **7** | **0** | **0** | 0 failure, 0 error, 0 skipped |

### Ghi nhận hồi quy toàn lớp `ItineraryProgramsPostgresIntegrationTest`

Khi chạy toàn bộ 37 ca của `ItineraryProgramsPostgresIntegrationTest` trên cùng DB cô lập (`CASMS_FLYWAY_LOCATIONS=classpath:db/migration`): **36/37 đạt**, **0 skipped**, **1 lỗi tồn đọng sẵn ngoài phạm vi Prompt 01**:
- `staffingV2ShipsWithoutServiceAreasAndTechnicalApprovalHasItsOwnRevision:369` (`advance(checked, "HR_SUBMITTED", hr)` → `BusinessException: Yêu cầu nhân sự chưa đáp ứng điều kiện xử lý`). Không sửa mã nguồn ngoài phạm vi Prompt 01.
