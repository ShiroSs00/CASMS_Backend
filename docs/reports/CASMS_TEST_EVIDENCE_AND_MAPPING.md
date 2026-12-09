# CASMS Backend — Test Evidence, JaCoCo Coverage & Test Report Mapping

- **Repository:** `ShiroSs00/CASMS_Backend` (`main`)
- **Baseline:** `fa593ccf`
- **Java / Build:** Java 21 (Temurin/HotSpot), Maven Surefire 3.2.5, JaCoCo 0.8.12
- **Execution Command:**
  ```powershell
  mvn org.jacoco:jacoco-maven-plugin:0.8.12:prepare-agent test org.jacoco:jacoco-maven-plugin:0.8.12:report "-Dtest=MigrationChecksumLockTest,EmployeeRosterServiceTest,EmployeeHttpContractTest,PosInventoryServiceTest,PosInventoryHttpContractTest,PortHttpContractTest,CruiseDraftPassengerScaleUi03bTest,CruiseEconomicsForecastAuditTest,EdgeSyncCoreTest,V55WorkforceMenuPosUnitTest,InternationalCruisePaymentServiceTest,SepayServiceTest,StaffingWorkflowServiceTest,SupplierServiceTest" -DfailIfNoTests=true
  ```

---

## 1. Maven Surefire Summary (14 Suites — 123 / 123 PASS)

| # | Test Suite | Track / Category | Tests | Fail | Error | Skip | Time | Status |
|---:|---|---|---:|---:|---:|---:|---:|---|
| 1 | `MigrationChecksumLockTest` | GitHub CI Focused + V63/V213 Lock | 3 | 0 | 0 | 0 | 1.614s | **PASS** |
| 2 | `EmployeeRosterServiceTest` | GitHub CI Focused | 1 | 0 | 0 | 0 | 0.008s | **PASS** |
| 3 | `EmployeeHttpContractTest` | GitHub CI Focused | 16 | 0 | 0 | 0 | 18.359s | **PASS** |
| 4 | `PosInventoryServiceTest` | GitHub CI Focused | 1 | 0 | 0 | 0 | 0.011s | **PASS** |
| 5 | `PosInventoryHttpContractTest` | GitHub CI Focused | 3 | 0 | 0 | 0 | 1.328s | **PASS** |
| 6 | `PortHttpContractTest` | GitHub CI Focused | 4 | 0 | 0 | 0 | 3.890s | **PASS** |
| 7 | `CruiseDraftPassengerScaleUi03bTest` | Target V3 (UI-03B) | 9 | 0 | 0 | 0 | 7.039s | **PASS** |
| 8 | `CruiseEconomicsForecastAuditTest` | Target V3 (Economics) | 4 | 0 | 0 | 0 | 0.543s | **PASS** |
| 9 | `EdgeSyncCoreTest` | Target V3 (Edge–Cloud Offline) | 12 | 0 | 0 | 0 | 4.426s | **PASS** |
| 10 | `V55WorkforceMenuPosUnitTest` | Target V3 (Workforce/Menu/POS) | 6 | 0 | 0 | 0 | 0.174s | **PASS** |
| 11 | `InternationalCruisePaymentServiceTest` | Target V3 (Folio/Payment/Settlement) | 13 | 0 | 0 | 0 | 6.318s | **PASS** |
| 12 | `SepayServiceTest` | Target V3 (SePay VietQR/Webhook) | 27 | 0 | 0 | 0 | 2.999s | **PASS** |
| 13 | `StaffingWorkflowServiceTest` | Target V3 (Staffing Workflow) | 14 | 0 | 0 | 0 | 2.255s | **PASS** |
| 14 | `SupplierServiceTest` | Target V3 (Supplier CRUD/Filter) | 10 | 0 | 0 | 0 | 8.543s | **PASS** |
| | **TOTAL** | **14 Suites** | **123** | **0** | **0** | **0** | **57.5s** | **BUILD SUCCESS** |

---

## 2. JaCoCo Coverage Summary (`target/site/jacoco/jacoco.xml`)

| Package | Line Coverage | Branch Coverage | Artifact |
|---|---:|---:|---|
| `com.casms.payment.service` | 2,365 / 6,387 (**37.0%**) | 941 / 4,156 (**22.6%**) | `target/site/jacoco/com.casms.payment.service/index.html` |
| `com.casms.edge` | 196 / 754 (**26.0%**) | 86 / 355 (**24.2%**) | `target/site/jacoco/com.casms.edge/index.html` |
| `com.casms.staffing` | 156 / 759 (**20.6%**) | 57 / 463 (**12.3%**) | `target/site/jacoco/com.casms.staffing/index.html` |
| `com.casms.activity.service` | 73 / 2,889 (**2.5%**) | 32 / 2,413 (**1.3%**) | `target/site/jacoco/com.casms.activity.service/index.html` |
| `com.casms.ship.service` | 477 / 20,202 (**2.4%**) | 275 / 13,609 (**2.0%**) | `target/site/jacoco/com.casms.ship.service/index.html` |

---

## 3. Root Cause & Fix Log (V3 Alignment — Zero Weakened Validations)

1. **`MigrationChecksumLockTest`:** Bổ sung 2 checksum đã xác minh (`migration/V63__edge_cloud_offline_sync.sql=-359991104`, `legacy-migration/V213__edge_cloud_offline_sync.sql=374667280`) vào `src/test/resources/flyway/migration-checksums.properties` → **3/3 PASS**.
2. **`V55WorkforceMenuPosUnitTest`:** Test cũ `shipWorkforceRequirementRejectsDirectEstimateApproval` giả lập hàng `ESTIMATE` thiếu các trường (`ship_id`, `ship_type_id`, `max_service_passengers`) gây NPE sau khi V3 cho phép duyệt `ESTIMATE` đầy đủ và trả 422 `WORKFORCE_REQUIREMENT_TARGET_REQUIRED` khi thiếu phạm vi tàu/loại tàu → cập nhật fixture & assertion khớp V3 → **6/6 PASS**.
3. **`SupplierServiceTest`:** `SupplierService` V3 sử dụng `JdbcTemplate` cho lọc đối tác thương mại (`list()`) và kiểm tra toàn bộ khóa ngoại (`deleteUnused()` ném `BusinessException` 409 `SUPPLIER_IN_USE`) → bổ sung `@Mock JdbcTemplate` và stub `findAllById` → **10/10 PASS**.
4. **`SepayServiceTest`:** (a) SePay VietQR V3 bắt buộc đơn vị tiền tệ `VND` (`NON_VND_BOOKING` nếu là USD); (b) `SepayWebhookIngestionService` gọi `paymentService.confirmTrustedProviderPayment(...)` thay vì `confirmPayment(...)` → cập nhật fixture booking VND và mock verification → **27/27 PASS**.
5. **`InternationalCruisePaymentServiceTest`:** (a) Fixture `User` chưa đặt `UserStatus.ACTIVE` nên bị `assertActivePrincipal` từ chối; (b) Thiếu `OnboardAccountMember` `OWNER`/`ACTIVE` trong `setUp()`; (c) `testSpendingLimitValidation_RejectAndStaffOverride` gọi bằng `passengerPrincipal` trong khi V3 RBAC yêu cầu `financePrincipal` ghi ledger; (d) `MockInternationalPaymentGateway.webhookSecret` chưa được gán trong unit test không có Spring context → cập nhật fixture → **13/13 PASS**.
6. **`StaffingWorkflowServiceTest`:** Toàn bộ test cũ kiểm tra quy trình `V2`/`LEGACY` (HR/OPS `OPS_APPROVED`, `HR_SUBMITTED`, `HR_APPROVED`) đã ngừng áp dụng trong V3 → viết lại theo đúng máy trạng thái V3 (`SHIP_CHECKED`, `SHIP_RETURN_ASM`, `SHIP_RETURN_FINANCE`, `CRM_RETURN_SHIP`, `workflow_version=V3`, và xác nhận `V2` trả HTTP 410 `STAFFING_V2_CREATION_RETIRED`) → **14/14 PASS**.
7. **`EdgeSyncCoreTest`:** Bổ sung 3 kịch bản khôi phục lỗi Edge–Cloud (mất Internet → backoff giữ `PENDING` → reconnect nhận ACK mới `SYNCED`; restart laptop → thu hồi lease `SYNCING` quá hạn trước khi claim batch; trả quyền `RETURNED` sau khi `pendingCount == 0`) → **12/12 PASS**.

---

## 4. Mapping với `Unit_Test_Document.xlsx` & `Test_Report.xlsx`

| Module / Sheet (`Unit_Test_Document.xlsx`) | Surefire Suite | Cases Passed | Coverage Notes |
|---|---|---:|---|
| Flyway & DB Integrity | `MigrationChecksumLockTest` | 3/3 | Fresh V1–V63 & Legacy V1–V213 checksum lock |
| Fleet, Cruise Planning & Economics | `CruiseDraftPassengerScaleUi03bTest`, `CruiseEconomicsForecastAuditTest`, `PortHttpContractTest` | 17/17 | UI-03B passenger scale, room mix, economics forecast |
| Supplier & Workforce | `SupplierServiceTest`, `V55WorkforceMenuPosUnitTest`, `StaffingWorkflowServiceTest`, `EmployeeRosterServiceTest`, `EmployeeHttpContractTest` | 47/47 | Supplier CRUD/filter, workforce requirements, V3 staffing workflow, HR roster |
| Payment, SePay & Settlement | `InternationalCruisePaymentServiceTest`, `SepayServiceTest` | 40/40 | Onboard folio, spending limit, VietQR VND, HMAC webhook, settlement |
| POS & Inventory | `PosInventoryServiceTest`, `PosInventoryHttpContractTest` | 4/4 | POS inventory contract & validation |
| Edge–Cloud Offline Sync | `EdgeSyncCoreTest` | 12/12 | Outbox/Inbox, echo guard, outage/reconnect, duplicate/lost ACK, conflict, laptop restart lease recovery, ownership handover & return |

---

## 5. Trạng thái DB QA Fresh-Install V63 & Legacy Upgrade V212 → V213
- **Local Host (`com.docker.service` Stopped, không cài PostgreSQL native):** Không chạy được container PostgreSQL QA cục bộ trên máy này (ghi rõ `NOT RUN LOCALLY — Environment Prerequisite`, không giả lập PASS).
- **GitHub Actions CI (`operational-master-data.yml` trên PostgreSQL 16):** Sau khi push commit này lên `origin/main`, workflow tự động chạy **Fresh-Install V1–V63**, Hibernate `ddl-auto=validate`, focused regression (6 suite), và 2 lượt khởi động HTTP smoke test trên PostgreSQL 16 độc lập.
