-- CASMS economics extension proposal. PostgreSQL, run AFTER existing Flyway baseline.
-- Standalone SQL; not a replacement for the current database or existing migrations.
SET LOCAL lock_timeout = '10s';
DO $$ BEGIN
 IF to_regclass('public."Cruise"') IS NULL OR to_regclass('public."TripScheduleVersion"') IS NULL
 OR to_regclass('public."Supplier"') IS NULL OR to_regclass('public."BookingPassenger"') IS NULL THEN
  RAISE EXCEPTION 'Apply existing CASMS migrations first';
 END IF;
END $$;
-- Reference rates are estimates, never sale prices or payable obligations.
CREATE TABLE IF NOT EXISTS public."EconomicsReferenceRate" (
 rate_code varchar(80) PRIMARY KEY,
 name_vi varchar(200) NOT NULL, name_en varchar(200) NOT NULL,
 category varchar(30) NOT NULL CHECK(category IN ('VESSEL','FUEL','PORT','SERVICE','ACTIVITY','SHORE','CREW','EQUIPMENT','INSURANCE','OTHER')),
 service_id uuid REFERENCES public."Service"(service_id),
 activity_id uuid REFERENCES public."OnboardActivity"(onboard_activity_id),
 excursion_id uuid REFERENCES public."ShoreExcursion"(shore_excursion_id),
 unit varchar(30) NOT NULL CHECK(unit IN ('TRIP','DAY','CALL','PERSON_DAY','PERSON_TRIP','USE','SESSION','ITEM','DEVICE_TRIP','SHIFT')),
 unit_cost numeric(19,4) NOT NULL CHECK(unit_cost>=0),
 currency char(3) NOT NULL DEFAULT 'VND' CHECK(currency='VND'),
 basis varchar(20) NOT NULL CHECK(basis IN ('FIXED','VARIABLE')),
 component varchar(30) NOT NULL DEFAULT 'DIRECT_NON_LABOR' CHECK(component IN ('DIRECT_NON_LABOR','LABOR','ALL_IN','RISK_PREMIUM')),
 scope varchar(20) NOT NULL DEFAULT 'DOMESTIC' CHECK(scope IN ('DOMESTIC','INTERNATIONAL','ALL')),
 effective_from date NOT NULL, effective_to date,
 evidence text NOT NULL, assumption text NOT NULL,
 status varchar(20) NOT NULL DEFAULT 'ESTIMATE' CHECK(status IN ('ESTIMATE','APPROVED','RETIRED')),
 CHECK(num_nonnulls(service_id,activity_id,excursion_id)<=1),
 CHECK(effective_to IS NULL OR effective_to>=effective_from)
);
CREATE INDEX IF NOT EXISTS economics_rate_service_idx ON public."EconomicsReferenceRate"(service_id);
CREATE INDEX IF NOT EXISTS economics_rate_activity_idx ON public."EconomicsReferenceRate"(activity_id);
CREATE INDEX IF NOT EXISTS economics_rate_excursion_idx ON public."EconomicsReferenceRate"(excursion_id);
-- Supplier master remains the existing Supplier table. Signed offline agreement only when evidence exists.
CREATE TABLE IF NOT EXISTS public."SupplierContract" (
 contract_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 supplier_id uuid NOT NULL REFERENCES public."Supplier"(supplier_id),
 contract_code varchar(80) NOT NULL, version integer NOT NULL DEFAULT 1 CHECK(version>0),
 previous_contract_id uuid REFERENCES public."SupplierContract"(contract_id),
 status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','ACTIVE','EXPIRED','TERMINATED')),
 valid_from date NOT NULL, valid_to date NOT NULL CHECK(valid_to>=valid_from),
 signed_on date, document_ref text, terms text NOT NULL,
 created_by uuid REFERENCES public."User"(user_id), created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(supplier_id,contract_code,version),
 CHECK(status<>'ACTIVE' OR (signed_on IS NOT NULL AND document_ref IS NOT NULL AND btrim(document_ref)<>'' AND created_by IS NOT NULL))
);
CREATE TABLE IF NOT EXISTS public."SupplierContractOffering" (
 offering_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 contract_id uuid NOT NULL REFERENCES public."SupplierContract"(contract_id),
 offering_code varchar(80) NOT NULL,
 service_id uuid REFERENCES public."Service"(service_id),
 activity_id uuid REFERENCES public."OnboardActivity"(onboard_activity_id),
 excursion_id uuid REFERENCES public."ShoreExcursion"(shore_excursion_id),
 workforce_position varchar(150), ship_id uuid REFERENCES public."Ship"(ship_id),
 area_id uuid REFERENCES public."ShipModelObject"(ship_model_object_id),
 unit varchar(30) NOT NULL, unit_cost numeric(19,4) NOT NULL CHECK(unit_cost>=0),
 currency char(3) NOT NULL DEFAULT 'VND' CHECK(currency IN ('VND','USD')),
 max_quantity integer CHECK(max_quantity>0), terms text,
 UNIQUE(contract_id,offering_code),
 CHECK(num_nonnulls(service_id,activity_id,excursion_id,workforce_position)=1),
 CHECK(area_id IS NULL OR ship_id IS NOT NULL)
);
-- Reuse existing occurrence IDs; source assignment does not replace staffing, ServiceSchedule or ShoreExcursion.
CREATE TABLE IF NOT EXISTS public."CruiseSupplyAssignment" (
 assignment_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 cruise_id uuid NOT NULL REFERENCES public."Cruise"(cruise_id),
 service_id uuid REFERENCES public."Service"(service_id),
 activity_id uuid REFERENCES public."OnboardActivity"(onboard_activity_id),
 excursion_id uuid REFERENCES public."ShoreExcursion"(shore_excursion_id),
 workforce_position varchar(150),
 source_type varchar(20) NOT NULL CHECK(source_type IN ('IN_HOUSE','OUTSOURCED')),
 offering_id uuid REFERENCES public."SupplierContractOffering"(offering_id),
 quantity numeric(12,2) NOT NULL CHECK(quantity>0),
 unit_cost_snapshot numeric(19,4) CHECK(unit_cost_snapshot>=0), currency char(3) NOT NULL DEFAULT 'VND',
 starts_at timestamptz, ends_at timestamptz,
 status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','CONFIRMED','CANCELLED')),
 revision bigint NOT NULL DEFAULT 1 CHECK(revision>0),
 created_by uuid REFERENCES public."User"(user_id), created_at timestamptz NOT NULL DEFAULT now(),
 CHECK(num_nonnulls(service_id,activity_id,excursion_id,workforce_position)=1),
 CHECK((source_type='IN_HOUSE' AND offering_id IS NULL) OR (source_type='OUTSOURCED' AND offering_id IS NOT NULL)),
 CHECK(ends_at IS NULL OR starts_at IS NULL OR ends_at>starts_at),
 CHECK(status<>'CONFIRMED' OR unit_cost_snapshot IS NOT NULL)
);
CREATE INDEX IF NOT EXISTS cruise_supply_cruise_idx ON public."CruiseSupplyAssignment"(cruise_id);
-- Cost line per existing trip version OR actual cruise. Store revisions; no replacement of operating_budget_vnd.
CREATE TABLE IF NOT EXISTS public."CruiseCostLine" (
 cost_line_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 line_key uuid NOT NULL DEFAULT gen_random_uuid(), revision integer NOT NULL DEFAULT 1 CHECK(revision>0),
 cruise_id uuid REFERENCES public."Cruise"(cruise_id),
 trip_version_id uuid REFERENCES public."TripScheduleVersion"(version_id),
 cruise_stop_id uuid REFERENCES public."CruiseStop"(cruise_stop_id),
 rate_code varchar(80) REFERENCES public."EconomicsReferenceRate"(rate_code),
 supply_assignment_id uuid REFERENCES public."CruiseSupplyAssignment"(assignment_id),
 owner_role varchar(40) NOT NULL CHECK(owner_role IN ('CRUISE_MANAGER','ACTIVITY_SERVICE_MANAGER','HR_MANAGER','SHIP_MANAGER','OPERATIONS_MANAGER','FINANCE_OFFICER')),
 category varchar(30) NOT NULL, description text NOT NULL, unit varchar(30) NOT NULL,
 basis varchar(20) NOT NULL CHECK(basis IN ('FIXED','VARIABLE')),
 quantity numeric(14,4) NOT NULL CHECK(quantity>=0), unit_cost numeric(19,4) NOT NULL CHECK(unit_cost>=0),
 estimated_vnd numeric(34,4) GENERATED ALWAYS AS (quantity*unit_cost) STORED,
 committed_vnd numeric(24,4) CHECK(committed_vnd>=0), actual_vnd numeric(24,4) CHECK(actual_vnd>=0),
 paid_vnd numeric(24,4) CHECK(paid_vnd>=0),
 status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','APPROVED','SUPERSEDED','CANCELLED')),
 estimate_basis text NOT NULL, evidence_ref text, change_reason text,
 actor_id uuid REFERENCES public."User"(user_id), created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(line_key,revision), CHECK(num_nonnulls(cruise_id,trip_version_id)=1),
 CHECK(cruise_stop_id IS NULL OR cruise_id IS NOT NULL),
 CHECK(supply_assignment_id IS NULL OR cruise_id IS NOT NULL)
);
CREATE INDEX IF NOT EXISTS cruise_cost_cruise_idx ON public."CruiseCostLine"(cruise_id);
CREATE INDEX IF NOT EXISTS cruise_cost_trip_idx ON public."CruiseCostLine"(trip_version_id);
-- Financial break-even is computed, not stored as a second passenger count.
CREATE TABLE IF NOT EXISTS public."CruiseEconomicsAssumption" (
 cruise_id uuid PRIMARY KEY REFERENCES public."Cruise"(cruise_id),
 minimum_operational_passengers integer CHECK(minimum_operational_passengers>0),
 forecast_net_fare_vnd numeric(19,4) CHECK(forecast_net_fare_vnd>=0),
 forecast_ancillary_net_vnd numeric(19,4) CHECK(forecast_ancillary_net_vnd>=0),
 passenger_decision_at timestamptz,
 revision bigint NOT NULL DEFAULT 1 CHECK(revision>0), assumption_note text NOT NULL,
 updated_by uuid REFERENCES public."User"(user_id), updated_at timestamptz NOT NULL DEFAULT now()
);
-- Risk hints describe the activity, not insurance eligibility. They must be reviewed against actual program.
CREATE TABLE IF NOT EXISTS public."ProgramRiskReference" (
 risk_code varchar(80) PRIMARY KEY,
 activity_id uuid REFERENCES public."OnboardActivity"(onboard_activity_id),
 excursion_id uuid REFERENCES public."ShoreExcursion"(shore_excursion_id),
 risk_level varchar(15) NOT NULL CHECK(risk_level IN ('LOW','MEDIUM','HIGH')),
 assessment_note text NOT NULL, status varchar(20) NOT NULL DEFAULT 'ESTIMATE' CHECK(status IN ('ESTIMATE','RETIRED')),
 CHECK(num_nonnulls(activity_id,excursion_id)=1)
);
-- Insurance estimates and real policies are distinct; no fictitious signed agreements.
CREATE TABLE IF NOT EXISTS public."InsuranceReferencePlan" (
 plan_code varchar(60) PRIMARY KEY, supplier_id uuid REFERENCES public."Supplier"(supplier_id),
 name_vi varchar(200) NOT NULL, name_en varchar(200) NOT NULL,
 scope varchar(20) NOT NULL CHECK(scope IN ('DOMESTIC','INTERNATIONAL')),
 risk_level varchar(15) NOT NULL CHECK(risk_level IN ('LOW','MEDIUM','HIGH')),
 premium_per_person_day_vnd numeric(19,4) NOT NULL CHECK(premium_per_person_day_vnd>=0),
 target_sum_insured_vnd numeric(19,4) NOT NULL CHECK(target_sum_insured_vnd>0),
 effective_from date NOT NULL, effective_to date,
 source_url text, coverage_note text NOT NULL,
 status varchar(20) NOT NULL DEFAULT 'ESTIMATE' CHECK(status IN ('ESTIMATE','RETIRED')),
 CHECK(effective_to IS NULL OR effective_to>=effective_from)
);
CREATE TABLE IF NOT EXISTS public."CruiseInsuranceSelection" (
 selection_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 cruise_id uuid NOT NULL REFERENCES public."Cruise"(cruise_id),
 revision integer NOT NULL CHECK(revision>0), plan_code varchar(60) REFERENCES public."InsuranceReferencePlan"(plan_code),
 supplier_id uuid REFERENCES public."Supplier"(supplier_id),
 risk_level varchar(15) NOT NULL CHECK(risk_level IN ('LOW','MEDIUM','HIGH')),
 program_fingerprint varchar(64) NOT NULL, assessment_note text NOT NULL,
 premium_per_person_day_vnd numeric(19,4) NOT NULL CHECK(premium_per_person_day_vnd>=0),
 sum_insured_vnd numeric(19,4) CHECK(sum_insured_vnd>0),
 valid_from timestamptz, valid_to timestamptz, policy_reference text, coverage_terms text, exclusions text,
 status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','APPROVED','CONFIRMED','SUPERSEDED')),
 actor_id uuid REFERENCES public."User"(user_id), created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(cruise_id,revision),
 CHECK(valid_to IS NULL OR valid_from IS NULL OR valid_to>valid_from),
 CHECK(status<>'CONFIRMED' OR (supplier_id IS NOT NULL AND valid_from IS NOT NULL AND valid_to IS NOT NULL AND sum_insured_vnd IS NOT NULL AND nullif(btrim(policy_reference),'') IS NOT NULL AND nullif(btrim(coverage_terms),'') IS NOT NULL AND exclusions IS NOT NULL AND actor_id IS NOT NULL))
);
CREATE TABLE IF NOT EXISTS public."CruisePassengerCoverage" (
 selection_id uuid NOT NULL REFERENCES public."CruiseInsuranceSelection"(selection_id),
 booking_passenger_id uuid NOT NULL REFERENCES public."BookingPassenger"(booking_passenger_id),
 status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','CONFIRMED','OWN_COVERAGE','CANCELLED')),
 certificate_reference text, evidence_ref text, updated_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(selection_id,booking_passenger_id),
 CHECK(status<>'CONFIRMED' OR nullif(btrim(certificate_reference),'') IS NOT NULL),
 CHECK(status<>'OWN_COVERAGE' OR nullif(btrim(evidence_ref),'') IS NOT NULL)
);

-- New reference data; all amounts are indicative VND cost estimates, not signed prices.
-- Requires 01_new_schema.sql + CASMS master data. Rerun inserts only missing codes.
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,unit,unit_cost,basis,component,effective_from,evidence,assumption)
VALUES
 ('EC-VESSEL-CHARTER','Thuê tàu cơ bản','Bare vessel charter','VESSEL','DAY',42000000,'FIXED','DIRECT_NON_LABOR','2026-12-04','CASMS planning estimate','Tàu quy mô nhỏ/vừa; không gồm nhiên liệu, đội ngũ, cảng; lấy báo giá theo tàu.'),
 ('EC-FUEL','Nhiên liệu vận hành','Fuel allowance','FUEL','DAY',28000000,'FIXED','DIRECT_NON_LABOR','2026-12-04','CASMS planning estimate','Ước tính ngày chạy biển; thay bằng tiêu hao và giá nhiên liệu thực tế.'),
 ('EC-PORT-AGENCY','Đại lý hỗ trợ cảng','Port agency support','PORT','CALL',3500000,'FIXED','DIRECT_NON_LABOR','2026-12-04','CASMS planning estimate','Không gồm phí cảng đã có trong danh mục OPS; không tính hai lần.'),
 ('EC-EQUIPMENT-POS','Chuẩn bị máy POS','POS setup','EQUIPMENT','DEVICE_TRIP',250000,'FIXED','DIRECT_NON_LABOR','2026-12-04','CASMS planning estimate','Chi phí phân bổ setup mỗi thiết bị, không phải giá mua máy.'),
 ('EC-EQUIPMENT-BLE','Kiểm tra thiết bị BLE','BLE preparation','EQUIPMENT','DEVICE_TRIP',80000,'FIXED','DIRECT_NON_LABOR','2026-12-04','CASMS planning estimate','Kiểm tra pin, cấu hình, hiệu chuẩn.'),
 ('EC-EQUIPMENT-SAFETY','Kiểm tra thiết bị an toàn','Safety equipment checks','EQUIPMENT','TRIP',2500000,'FIXED','DIRECT_NON_LABOR','2026-12-04','CASMS planning estimate','Không đại diện chứng nhận an toàn.'),
 ('EC-CREW-CAPTAIN','Thuyền trưởng','Captain','CREW','PERSON_DAY',2500000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Chi phí cung ứng theo người/ngày, chưa gồm chi phí theo hợp đồng riêng.'),
 ('EC-CREW-ENGINEER','Nhân viên kỹ thuật','Engineer','CREW','PERSON_DAY',1100000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Ước tính theo ca/ngày.'),
 ('EC-CREW-SAFETY','Nhân viên an toàn','Safety staff','CREW','PERSON_DAY',900000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Phải có năng lực phù hợp.'),
 ('EC-CREW-SERVER','Nhân viên phục vụ','Wait staff','CREW','PERSON_DAY',550000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Không cộng lại nếu đã nằm trong giá thuê dịch vụ trọn gói.'),
 ('EC-CREW-CHEF','Nhân viên bếp','Kitchen staff','CREW','PERSON_DAY',850000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Chi phí nhân lực, không gồm thực phẩm.'),
 ('EC-CREW-BAR','Nhân viên pha chế','Bartender','CREW','PERSON_DAY',650000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Chi phí nhân lực, không gồm đồ uống.'),
 ('EC-CREW-HOUSEKEEPING','Nhân viên buồng phòng','Housekeeping staff','CREW','PERSON_DAY',550000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Không gồm vật tư buồng phòng.'),
 ('EC-CREW-LAUNDRY','Nhân viên giặt ủi','Laundry staff','CREW','PERSON_DAY',500000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Không gồm vật tư và điện nước.'),
 ('EC-CREW-RECEPTION','Nhân viên lễ tân','Receptionist','CREW','PERSON_DAY',650000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Nhân lực lễ tân.'),
 ('EC-CREW-SPA','Kỹ thuật viên spa','Spa therapist','CREW','PERSON_DAY',850000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Không gồm mỹ phẩm và vật tư.'),
 ('EC-CREW-ACTIVITY','Điều phối hoạt động','Activity coordinator','CREW','PERSON_DAY',750000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Không gồm chi phí biểu diễn thuê trọn gói.'),
 ('EC-CREW-SHORE','Nhân viên hỗ trợ tour','Shore tour support','CREW','PERSON_DAY',800000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Chỉ tính nhân sự riêng ngoài báo giá tour.'),
 ('EC-CREW-SHIPMANAGER','Quản lý tàu','Ship manager','CREW','PERSON_DAY',1400000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Phân bổ chi phí nội bộ, không thay đổi quyền tài khoản.'),
 ('EC-CREW-OPS','Quản lý vận hành','Operations manager','CREW','PERSON_DAY',1600000,'FIXED','LABOR','2026-12-04','CASMS planning estimate','Phân bổ chi phí nội bộ, không thay đổi quyền tài khoản.')
ON CONFLICT(rate_code) DO NOTHING;
-- Direct non-labor per use, explicit estimates for known service codes, not inferred selling prices.
WITH seed(code,amount) AS (VALUES
 ('MD-SVC-001',105000),('MD-SVC-002',145000),('MD-SVC-003',190000),('MD-SVC-004',95000),('MD-SVC-005',115000),('MD-SVC-006',22000),('MD-SVC-007',14000),('MD-SVC-008',30000),('MD-SVC-009',35000),('MD-SVC-010',8000),('MD-SVC-011',25000),('MD-SVC-012',12000),('MD-SVC-013',18000),('MD-SVC-014',8000),('MD-SVC-015',90000),('MD-SVC-016',110000),('MD-SVC-017',40000),('MD-SVC-018',15000),('MD-SVC-019',40000),('MD-SVC-020',10000),('MD-SVC-021',5000),('MD-SVC-022',5000),('MD-SVC-023',5000),('MD-SVC-024',5000),('MD-SVC-025',35000),('MD-SVC-026',65000),('MD-SVC-027',30000),('MD-SVC-028',30000),('MD-SVC-029',190000),('MD-SVC-030',110000),('MD-SVC-031',120000),('MD-SVC-032',65000),('MD-SVC-033',10000),('MD-SVC-034',5000),('MD-SVC-035',5000),
 ('OP-SVC-001',290000),('OP-SVC-002',160000),('OP-SVC-003',90000),('OP-SVC-004',55000),('OP-SVC-005',125000),('OP-SVC-006',38000),('OP-SVC-007',25000),('OP-SVC-008',25000),('OP-SVC-009',16000),('OP-SVC-010',26000),('OP-SVC-011',30000),('OP-SVC-012',70000),('OP-SVC-013',15000),('OP-SVC-014',35000),('OP-SVC-015',45000),('OP-SVC-016',160000),('OP-SVC-017',35000),('OP-SVC-018',45000),('OP-SVC-019',10000),('OP-SVC-020',85000),('OP-SVC-021',18000),('OP-SVC-022',2000),('OP-SVC-023',5000),('OP-SVC-024',10000),('OP-SVC-025',5000),('OP-SVC-026',5000),('OP-SVC-027',30000),('OP-SVC-028',80000),('OP-SVC-029',45000),('OP-SVC-030',55000),('OP-SVC-031',10000),('OP-SVC-032',200000),('OP-SVC-033',65000),('OP-SVC-034',90000),('OP-SVC-035',80000),('OP-SVC-036',42000),('OP-SVC-037',10000),('OP-SVC-038',60000),('OP-SVC-039',105000),('OP-SVC-040',85000))
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,service_id,unit,unit_cost,basis,component,effective_from,evidence,assumption)
SELECT 'EC-SVC-'||s.service_code,left(s.service_name,200),left(coalesce(t.display_name,s.service_name),200),'SERVICE',s.service_id,CASE WHEN s.unit_code='DAY' THEN 'PERSON_DAY' WHEN s.unit_code='SESSION' THEN 'SESSION' WHEN s.unit_code='ITEM' THEN 'ITEM' ELSE 'USE' END,v.amount,'VARIABLE','DIRECT_NON_LABOR','2026-12-04','CASMS V4 service codes; analyst estimate','Vật tư/chi phí trực tiếp mỗi đơn vị theo danh mục; không gồm nhân sự; Wi-Fi theo ngày.'
FROM seed v JOIN public."Service" s ON s.service_code=v.code LEFT JOIN public."CatalogTranslation" t ON t.entity_kind='SERVICE' AND t.entity_code=s.service_code AND t.locale='en'
ON CONFLICT(rate_code) DO NOTHING;
-- Additional seeded services with VND published reference price: provisional direct cost, never replace a known rate.
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,service_id,unit,unit_cost,basis,component,effective_from,evidence,assumption)
SELECT 'EC-SVC-'||s.service_code,left(s.service_name,200),left(coalesce(t.display_name,s.service_name),200),'SERVICE',s.service_id,CASE WHEN s.unit_code='DAY' THEN 'PERSON_DAY' WHEN s.unit_code='SESSION' THEN 'SESSION' WHEN s.unit_code='ITEM' THEN 'ITEM' ELSE 'USE' END,CASE WHEN s.price>0 THEN round(s.price*0.40/1000)*1000 ELSE 5000 END,'VARIABLE','DIRECT_NON_LABOR','2026-12-04','CASMS catalog price; planning heuristic','Ước tính 40% giá tham chiếu, dịch vụ miễn phí 5.000đ/lượt; cần định mức thực tế; không gồm nhân sự.'
FROM public."Service" s LEFT JOIN public."CatalogTranslation" t ON t.entity_kind='SERVICE' AND t.entity_code=s.service_code AND t.locale='en'
WHERE (s.service_code LIKE 'MD-SVC-%' OR s.service_code LIKE 'OP-SVC-%') AND s.currency_code='VND' AND s.price IS NOT NULL
ON CONFLICT(rate_code) DO NOTHING;
WITH seed(code,amount) AS (VALUES ('MD-ACT-001',2500000),('MD-ACT-002',4500000),('MD-ACT-003',250000),('MD-ACT-004',500000),('MD-ACT-005',700000),('MD-ACT-006',300000),('MD-ACT-007',150000),('MD-ACT-008',100000),('MD-ACT-009',100000),('MD-ACT-010',100000),('MD-ACT-011',250000),('MD-ACT-012',200000),('MD-ACT-013',400000),('MD-ACT-014',350000),('MD-ACT-015',200000),('MD-ACT-016',500000),('MD-ACT-017',400000),('MD-ACT-018',150000),('MD-ACT-019',3500000),('MD-ACT-020',3000000))
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,activity_id,unit,unit_cost,basis,component,effective_from,evidence,assumption)
SELECT 'EC-ACT-'||a.activity_code,left(a.activity_name,200),left(coalesce(t.display_name,a.activity_name),200),'ACTIVITY',a.onboard_activity_id,'SESSION',coalesce(v.amount,350000),'FIXED','DIRECT_NON_LABOR','2026-12-04','CASMS V4/V23 activity codes; analyst estimate','Chi phí tổ chức mỗi buổi, không gồm đội ngũ riêng; sự kiện lớn phải có báo giá.'
FROM public."OnboardActivity" a LEFT JOIN seed v ON v.code=a.activity_code LEFT JOIN public."CatalogTranslation" t ON t.entity_kind='ACTIVITY' AND t.entity_code=a.activity_code AND t.locale='en'
WHERE a.catalog_entry AND (a.activity_code LIKE 'MD-ACT-%' OR a.activity_code LIKE 'OP-ACT-%') ON CONFLICT(rate_code) DO NOTHING;
-- Variable workshop supplies (separate from fixed setup); avoids treating all activity cost as per passenger.
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,activity_id,unit,unit_cost,basis,component,effective_from,evidence,assumption)
SELECT 'EC-MATERIAL-'||a.activity_code,left(a.activity_name||' – vật tư',200),'Workshop consumables','ACTIVITY',a.onboard_activity_id,'USE',v.amount,'VARIABLE','DIRECT_NON_LABOR','2026-12-04','Analyst estimate','Vật tư theo khách tham gia, cộng với setup nếu không trùng.'
FROM public."OnboardActivity" a JOIN (VALUES ('MD-ACT-005',90000),('MD-ACT-012',15000),('MD-ACT-013',45000),('MD-ACT-016',55000)) v(code,amount) ON a.activity_code=v.code WHERE a.catalog_entry ON CONFLICT(rate_code) DO NOTHING;
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,excursion_id,unit,unit_cost,basis,component,effective_from,evidence,assumption)
SELECT 'EC-SHORE-'||e.excursion_code,left(e.excursion_name,200),left(coalesce(t.display_name,e.excursion_name),200),'SHORE',e.shore_excursion_id,'USE',round(e.price*0.75/1000)*1000,'VARIABLE','ALL_IN','2026-12-04','CASMS shore catalog V13; analyst estimate','75% giá bán tham chiếu; giả định báo giá bao gồm vận chuyển/điểm tham quan/hướng dẫn địa phương; không phải giá ký hợp đồng.'
FROM public."ShoreExcursion" e LEFT JOIN public."CatalogTranslation" t ON t.entity_kind='SHORE_TOUR' AND t.entity_code=e.excursion_code AND t.locale='en'
WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.currency_code='VND' AND e.price>0 AND (e.excursion_code LIKE 'MD-EX-%' OR e.excursion_code LIKE 'OP-EX-%') ON CONFLICT(rate_code) DO NOTHING;
-- Actual insurer identities/public product references; no invented contact or contractual relationship.
WITH seed(id,name,notes,alias) AS (VALUES
 ('e2026120-0000-4000-8000-000000000001'::uuid,'Bảo hiểm Bảo Việt','https://baovietonline.com.vn/vi/product-personal/10/vietnam-travel-insurance','bảo việt'),
 ('e2026120-0000-4000-8000-000000000002'::uuid,'Bảo hiểm PVI','https://www.pvi.com.vn/vi/products/personal/domestic-tourist','pvi'),
 ('e2026120-0000-4000-8000-000000000003'::uuid,'Bảo Minh','https://www.baominh.com.vn/bao-hiem-du-lich-trong-nuoc','bảo minh'))
INSERT INTO public."Supplier"(supplier_id,supplier_name,supplier_type,contact_name,status,verification_status,notes,created_at,updated_at)
SELECT id,name,'INSURANCE','Chưa xác minh đầu mối','INACTIVE','PENDING','Nguồn sản phẩm công khai: '||notes||'. Chưa có báo giá hoặc hợp đồng CASMS.',now(),now() FROM seed v
WHERE NOT EXISTS (SELECT 1 FROM public."Supplier" s WHERE lower(s.supplier_name) LIKE '%'||v.alias||'%') ON CONFLICT DO NOTHING;
INSERT INTO public."InsuranceReferencePlan"(plan_code,name_vi,name_en,scope,risk_level,premium_per_person_day_vnd,target_sum_insured_vnd,effective_from,source_url,coverage_note)
VALUES
 ('INS-VN-LOW','Nội địa – rủi ro thông thường','Domestic standard estimate','DOMESTIC','LOW',17000,100000000,'2026-12-04','https://tdo.baovietonline.com.vn/View?productId=73','Mức dự toán tham chiếu từ mức phí công bố từ 17.000đ; chưa xác nhận phạm vi hành trình biển, quyền lợi và loại trừ.'),
 ('INS-VN-MED','Nội địa – hoạt động mở rộng','Domestic enhanced estimate','DOMESTIC','MEDIUM',35000,200000000,'2026-12-04',NULL,'Ước tính ngân sách; phải xác nhận điều khoản hoạt động, không mặc nhiên được bảo hiểm.'),
 ('INS-VN-HIGH','Nội địa – cần thẩm định rủi ro','Domestic special risk estimate','DOMESTIC','HIGH',80000,300000000,'2026-12-04',NULL,'Ước tính dự phòng, không có cam kết bảo hiểm hoạt động rủi ro cao.'),
 ('INS-INT-LOW','Quốc tế – rủi ro thông thường','International standard estimate','INTERNATIONAL','LOW',100000,500000000,'2026-12-04',NULL,'Ước tính ngân sách; phải có báo giá theo quốc gia và hành trình.'),
 ('INS-INT-MED','Quốc tế – hoạt động mở rộng','International enhanced estimate','INTERNATIONAL','MEDIUM',180000,1000000000,'2026-12-04',NULL,'Ước tính ngân sách, cần xác minh cứu trợ y tế và điều khoản.'),
 ('INS-INT-HIGH','Quốc tế – cần thẩm định rủi ro','International special risk estimate','INTERNATIONAL','HIGH',300000,1500000000,'2026-12-04',NULL,'Dự phòng ngân sách; không đại diện cho bảo hiểm được chấp nhận.')
ON CONFLICT(plan_code) DO NOTHING;
-- Publicly documented candidate suppliers, not prequalified or contracted for passenger ships.
WITH seed(id,name,kind,alias,source_url,note) AS (VALUES
 ('e2026120-0000-4000-8000-000000000004'::uuid,'V-Isea Vietnam','CREW_SUPPLY','v-isea','https://isea-marine.com.vn/','Công bố dịch vụ cung ứng thuyền viên; cần kiểm tra phù hợp tàu khách.'),
 ('e2026120-0000-4000-8000-000000000005'::uuid,'Navigator Marine Services','CREW_SUPPLY','navigator marine','https://navigatormarineservice.vn/crew-supply/','Công bố dịch vụ quản lý nhân lực hàng hải; cần thẩm định giấy phép, chứng chỉ và phạm vi tàu khách.'),
 ('e2026120-0000-4000-8000-000000000006'::uuid,'Ashico Manpower','CREW_SUPPLY','ashico manpower','https://ashico.com.vn/en/ServiceDetail/crew-management','Công bố dịch vụ cung ứng thuyền viên; chưa xác nhận năng lực cho tàu khách.'),
 ('e2026120-0000-4000-8000-000000000007'::uuid,'Stargate Group','CATERING','stargate','https://stargategroup.vn/','Công bố dịch vụ suất ăn công nghiệp; chưa xác minh khả năng phục vụ trên tàu.'),
 ('e2026120-0000-4000-8000-000000000008'::uuid,'Thành Công HPT','CATERING','thành công hpt','https://www.thanhconghpt.com/','Công bố dịch vụ suất ăn và chuỗi cung ứng thực phẩm; chưa xác minh khả năng phục vụ trên tàu.'))
INSERT INTO public."Supplier"(supplier_id,supplier_name,supplier_type,contact_name,status,verification_status,notes,created_at,updated_at)
SELECT id,name,kind,'Chưa xác minh đầu mối','INACTIVE','PENDING',note||' Nguồn: '||source_url,now(),now() FROM seed v
WHERE NOT EXISTS(SELECT 1 FROM public."Supplier" s WHERE lower(s.supplier_name) LIKE '%'||v.alias||'%') ON CONFLICT DO NOTHING;
-- Draft risk classification by known definition. Unlisted activities require review; no automatic coverage.
WITH seed(code,risk,note) AS (VALUES
 ('MD-ACT-001','LOW','Biểu diễn trong nhà; kiểm tra khu vực và lối thoát.'),
 ('MD-ACT-002','LOW','Biểu diễn; kiểm tra sức chứa.'),
 ('MD-ACT-003','LOW','Trò chơi kiến thức.'),('MD-ACT-004','LOW','Chiếu phim.'),
 ('MD-ACT-005','MEDIUM','Thực hành nấu ăn; nhiệt, dụng cụ sắc và dị ứng.'),
 ('MD-ACT-006','MEDIUM','Vận động; kiểm tra mặt sàn và sức khỏe.'),
 ('MD-ACT-007','LOW','Yoga nhẹ có hướng dẫn.'),('MD-ACT-008','LOW','Thiền tĩnh.'),
 ('MD-ACT-009','MEDIUM','Vận động và nguy cơ trượt ngã.'),('MD-ACT-010','LOW','Giãn cơ nhẹ.'),
 ('MD-ACT-011','LOW','Hướng dẫn sơ cứu, không thực hành thủ thuật nguy hiểm.'),
 ('MD-ACT-012','LOW','Gấp giấy.'),('MD-ACT-013','LOW','Vẽ tranh.'),
 ('MD-ACT-014','MEDIUM','Trò chơi gia đình; đánh giá thiết bị và độ tuổi.'),
 ('MD-ACT-015','LOW','Kể chuyện.'),('MD-ACT-016','LOW','Thủ công; giám sát dụng cụ.'),
 ('MD-ACT-017','LOW','Chào đón khách.'),('MD-ACT-018','LOW','Hướng dẫn an toàn.'),
 ('MD-ACT-019','LOW','Gala; kiểm tra sức chứa.'),('MD-ACT-020','LOW','Tiệc chia tay; kiểm tra sức chứa.'))
INSERT INTO public."ProgramRiskReference"(risk_code,activity_id,risk_level,assessment_note)
SELECT 'RISK-'||a.activity_code,a.onboard_activity_id,v.risk,v.note FROM seed v JOIN public."OnboardActivity" a ON a.activity_code=v.code AND a.catalog_entry ON CONFLICT(risk_code) DO NOTHING;
WITH seed(code,risk,note) AS (VALUES
 ('MD-EX-007','LOW','Đi bộ phố cổ, lưu ý giao thông.'),('MD-EX-008','MEDIUM','Bậc đá, dốc và hang.'),
 ('MD-EX-009','MEDIUM','Cáp treo, độ cao, điều kiện thời tiết.'),('MD-EX-010','LOW','Tham quan di tích.'),
 ('MD-EX-011','LOW','Tham quan chùa.'),('MD-EX-012','MEDIUM','Bậc dốc, trơn trượt.'),
 ('MD-EX-013','MEDIUM','Biển; đánh giá lại HIGH nếu có bơi/lặn hoặc tàu nhỏ.'),
 ('MD-EX-014','MEDIUM','Vách đá và lối đi ven biển.'),('MD-EX-015','MEDIUM','Di chuyển đường bộ và bậc thang.'),
 ('MD-EX-016','HIGH','Hoạt động biển/tàu nhỏ; phải xác nhận loại trừ và giấy phép; không mặc định lặn.'),
 ('MD-EX-017','MEDIUM','Di tích có bậc thang.'),('MD-EX-018','LOW','Tham quan trong thành phố.'),
 ('MD-EX-019','MEDIUM','Không gian hẹp, đi bộ; kiểm tra điều kiện tham gia.'),('MD-EX-020','LOW','Di chuyển đường bộ và tham quan thành phố.'))
INSERT INTO public."ProgramRiskReference"(risk_code,excursion_id,risk_level,assessment_note)
SELECT 'RISK-'||e.excursion_code,e.shore_excursion_id,v.risk,v.note FROM seed v JOIN public."ShoreExcursion" e ON e.excursion_code=v.code AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL ON CONFLICT(risk_code) DO NOTHING;
-- No fabricated bookings, payments, contracts, insurance certificates or personnel credentials.

-- CASMS supply catalog extension v2. Run after 01/02 and optional cleanup 03.
-- Estimates are planning data only; unresolved sources must be replaced before confirmation.
SET LOCAL lock_timeout='10s';
CREATE TABLE IF NOT EXISTS public."SupplierCapability" (
 supplier_id uuid NOT NULL REFERENCES public."Supplier"(supplier_id),
 capability varchar(30) NOT NULL CHECK(capability IN ('SHORE_TOUR','ONBOARD_SERVICE','ONBOARD_ACTIVITY','CREW_SUPPLY','INSURANCE','INTERNAL_SHIP','UNCLASSIFIED')),
 PRIMARY KEY(supplier_id,capability)
);
CREATE TABLE IF NOT EXISTS public."SupplierInternalShip" (
 ship_id uuid PRIMARY KEY REFERENCES public."Ship"(ship_id),
 supplier_id uuid NOT NULL UNIQUE REFERENCES public."Supplier"(supplier_id)
);
-- Default source on the definition; additional suppliers can be offered without cloning the definition.
CREATE TABLE IF NOT EXISTS public."CatalogSupply" (
 supply_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 supplier_id uuid NOT NULL REFERENCES public."Supplier"(supplier_id),
 service_id uuid REFERENCES public."Service"(service_id),
 activity_id uuid REFERENCES public."OnboardActivity"(onboard_activity_id),
 excursion_id uuid REFERENCES public."ShoreExcursion"(shore_excursion_id),
 source_type varchar(20) NOT NULL CHECK(source_type IN ('IN_HOUSE','OUTSOURCED','UNRESOLVED')),
 is_default boolean NOT NULL DEFAULT true,
 cost_unit varchar(30) NOT NULL,
 unit_cost_vnd numeric(19,4) NOT NULL CHECK(unit_cost_vnd>=0),
 participant_extra_vnd numeric(19,4) NOT NULL DEFAULT 0 CHECK(participant_extra_vnd>=0),
 allocation_participants integer CHECK(allocation_participants>0),
 cost_component varchar(30) NOT NULL CHECK(cost_component IN ('DIRECT_NON_LABOR','ALL_IN')),
 status varchar(20) NOT NULL DEFAULT 'ESTIMATE' CHECK(status IN ('ESTIMATE','APPROVED','RETIRED')),
 evidence text NOT NULL,
 effective_from date NOT NULL DEFAULT CURRENT_DATE,
 effective_to date,
 CHECK(num_nonnulls(service_id,activity_id,excursion_id)=1),
 CHECK(effective_to IS NULL OR effective_to>=effective_from),
 CHECK(source_type<>'UNRESOLVED' OR status<>'APPROVED')
);
CREATE UNIQUE INDEX IF NOT EXISTS catalog_supply_service_default ON public."CatalogSupply"(service_id) WHERE is_default AND status<>'RETIRED' AND service_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS catalog_supply_activity_default ON public."CatalogSupply"(activity_id) WHERE is_default AND status<>'RETIRED' AND activity_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS catalog_supply_excursion_default ON public."CatalogSupply"(excursion_id) WHERE is_default AND status<>'RETIRED' AND excursion_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS catalog_supply_supplier_idx ON public."CatalogSupply"(supplier_id);
-- Preserve legacy assignments. New writes must resolve an actual provider in BE.
ALTER TABLE public."CruiseSupplyAssignment" ADD COLUMN IF NOT EXISTS supplier_id uuid REFERENCES public."Supplier"(supplier_id);
ALTER TABLE public."CruiseSupplyAssignment" ADD COLUMN IF NOT EXISTS catalog_supply_id uuid REFERENCES public."CatalogSupply"(supply_id);
UPDATE public."CruiseSupplyAssignment" a SET supplier_id=k.supplier_id
FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
WHERE a.offering_id=o.offering_id AND a.supplier_id IS NULL;
-- Classification is independent of old supplier_type. A supplier can have many capabilities.
INSERT INTO public."SupplierCapability"(supplier_id,capability)
SELECT supplier_id,CASE upper(coalesce(supplier_type,'')) WHEN 'TOUR_OPERATOR' THEN 'SHORE_TOUR' WHEN 'CREW_SUPPLY' THEN 'CREW_SUPPLY' WHEN 'INSURANCE' THEN 'INSURANCE' WHEN 'CATERING' THEN 'ONBOARD_SERVICE' ELSE 'UNCLASSIFIED' END FROM public."Supplier" ON CONFLICT DO NOTHING;
INSERT INTO public."SupplierCapability"(supplier_id,capability)
SELECT DISTINCT supplier_id,'SHORE_TOUR' FROM public."ShoreExcursion" WHERE supplier_id IS NOT NULL ON CONFLICT DO NOTHING;
INSERT INTO public."SupplierCapability"(supplier_id,capability)
SELECT DISTINCT supplier_id,'ONBOARD_SERVICE' FROM public."ServiceSchedule" WHERE supplier_id IS NOT NULL ON CONFLICT DO NOTHING;
-- Internal fleet is a planning identity, not a third-party legal entity. Pending identity is NOT a supplier qualified for use.
INSERT INTO public."Supplier"(supplier_id,supplier_name,supplier_type,contact_name,status,verification_status,notes,created_at,updated_at) VALUES
('e2026120-0000-4000-8000-000000000101','Đội tàu nội bộ','INTERNAL_FLEET','Điều phối nội bộ','INACTIVE','PENDING','Nguồn cung dự kiến ở danh mục; khi lập chuyến phải chọn đúng tàu nội bộ thực tế.',now(),now()),
('e2026120-0000-4000-8000-000000000102','Chờ xác định nguồn cung','UNRESOLVED_SOURCE','Chưa xác định','INACTIVE','PENDING','Chỉ đánh dấu dữ liệu chưa xác định; không phải đối tác, không được dùng để xác nhận cung ứng.',now(),now())
ON CONFLICT(supplier_id) DO NOTHING;
INSERT INTO public."SupplierCapability" VALUES ('e2026120-0000-4000-8000-000000000101','INTERNAL_SHIP'),('e2026120-0000-4000-8000-000000000101','ONBOARD_SERVICE'),('e2026120-0000-4000-8000-000000000101','ONBOARD_ACTIVITY') ON CONFLICT DO NOTHING;
-- Stable IDs generated from existing ships, no new ships or fake contracts. Ignore archived/demo ships.
INSERT INTO public."Supplier"(supplier_id,supplier_name,supplier_type,contact_name,status,verification_status,notes,created_at,updated_at)
SELECT md5('CASMS-INTERNAL-SHIP:'||ship_id::text)::uuid,left('Tàu nội bộ – '||ship_name||' ('||ship_code||')',250),'INTERNAL_SHIP','Điều phối nội bộ','INACTIVE','PENDING','Danh tính nguồn cung nội bộ, không đại diện pháp nhân bên ngoài.',now(),now()
FROM public."Ship" sh WHERE archived_at IS NULL AND ship_code NOT LIKE 'DEMO-%' AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" m WHERE m.ship_id=sh.ship_id) ON CONFLICT(supplier_id) DO NOTHING;
INSERT INTO public."SupplierInternalShip"(ship_id,supplier_id)
SELECT sh.ship_id,s.supplier_id FROM public."Ship" sh JOIN public."Supplier" s ON s.supplier_id=md5('CASMS-INTERNAL-SHIP:'||sh.ship_id::text)::uuid AND s.supplier_type='INTERNAL_SHIP' WHERE sh.archived_at IS NULL AND sh.ship_code NOT LIKE 'DEMO-%' ON CONFLICT DO NOTHING;
INSERT INTO public."SupplierCapability"(supplier_id,capability)
SELECT m.supplier_id,v.capability FROM public."SupplierInternalShip" m CROSS JOIN (VALUES ('INTERNAL_SHIP'),('ONBOARD_SERVICE'),('ONBOARD_ACTIVITY')) v(capability) ON CONFLICT DO NOTHING;
-- Use existing reference rates. Unknown/custom definitions remain unresolved; never assume a signed external relationship.
INSERT INTO public."CatalogSupply"(supplier_id,service_id,source_type,cost_unit,unit_cost_vnd,cost_component,evidence)
SELECT CASE WHEN s.service_code ~ '^(MD|OP)-SVC-[0-9]+$' THEN 'e2026120-0000-4000-8000-000000000101'::uuid ELSE 'e2026120-0000-4000-8000-000000000102'::uuid END,
 s.service_id,CASE WHEN s.service_code ~ '^(MD|OP)-SVC-[0-9]+$' THEN 'IN_HOUSE' ELSE 'UNRESOLVED' END,
 coalesce(nullif(btrim(s.unit_code),''),r.unit,'USE'),coalesce(r.unit_cost,CASE WHEN s.currency_code='VND' AND s.price>0 THEN greatest(1000,round(s.price*0.4/1000)*1000) ELSE 5000 END), 'DIRECT_NON_LABOR',
 'Dự toán nguồn cung, không phải báo giá. '||coalesce(r.assumption,'Ước tính 40% giá bán VND hoặc 5.000đ/lượt khi thiếu căn cứ; cần rà soát đơn vị và giá.')
FROM public."Service" s LEFT JOIN LATERAL (SELECT unit,unit_cost,assumption FROM public."EconomicsReferenceRate" r WHERE r.service_id=s.service_id AND r.status<>'RETIRED' ORDER BY (r.status='APPROVED') DESC,r.effective_from DESC,r.rate_code LIMIT 1) r ON true
WHERE s.service_code NOT LIKE 'DEMO-%' AND NOT EXISTS(SELECT 1 FROM public."CatalogSupply" x WHERE x.service_id=s.service_id AND x.is_default AND x.status<>'RETIRED') ON CONFLICT DO NOTHING;
INSERT INTO public."CatalogSupply"(supplier_id,activity_id,source_type,cost_unit,unit_cost_vnd,participant_extra_vnd,allocation_participants,cost_component,evidence)
SELECT CASE WHEN a.activity_code ~ '^(MD|OP)-ACT-[0-9]+$' AND a.activity_code NOT IN ('MD-ACT-001','MD-ACT-002') THEN 'e2026120-0000-4000-8000-000000000101'::uuid ELSE 'e2026120-0000-4000-8000-000000000102'::uuid END,
 a.onboard_activity_id,CASE WHEN a.activity_code ~ '^(MD|OP)-ACT-[0-9]+$' AND a.activity_code NOT IN ('MD-ACT-001','MD-ACT-002') THEN 'IN_HOUSE' ELSE 'UNRESOLVED' END,
 'SESSION',coalesce(r.unit_cost,350000),coalesce(m.unit_cost,0),CASE WHEN a.capacity>0 THEN greatest(1,ceil(a.capacity*0.6)::integer) END,'DIRECT_NON_LABOR',
 'Dự toán chi phí tổ chức/buổi, phân bổ theo 60% sức chứa (giả định); cộng vật tư/khách nếu có. Rà soát nguồn cung, số người và báo giá thực tế.'
FROM public."OnboardActivity" a LEFT JOIN LATERAL (SELECT unit_cost FROM public."EconomicsReferenceRate" r WHERE r.activity_id=a.onboard_activity_id AND r.basis='FIXED' AND r.status<>'RETIRED' ORDER BY (r.status='APPROVED') DESC,r.effective_from DESC,r.rate_code LIMIT 1) r ON true
LEFT JOIN LATERAL (SELECT unit_cost FROM public."EconomicsReferenceRate" r WHERE r.activity_id=a.onboard_activity_id AND r.basis='VARIABLE' AND r.status<>'RETIRED' ORDER BY (r.status='APPROVED') DESC,r.effective_from DESC,r.rate_code LIMIT 1) m ON true
WHERE a.catalog_entry AND a.activity_code NOT LIKE 'DEMO-%' AND NOT EXISTS(SELECT 1 FROM public."CatalogSupply" x WHERE x.activity_id=a.onboard_activity_id AND x.is_default AND x.status<>'RETIRED') ON CONFLICT DO NOTHING;
INSERT INTO public."CatalogSupply"(supplier_id,excursion_id,source_type,cost_unit,unit_cost_vnd,cost_component,evidence)
SELECT e.supplier_id,e.shore_excursion_id,'OUTSOURCED','PERSON_TRIP',coalesce(r.unit_cost,CASE WHEN e.currency_code='VND' AND e.price>0 THEN greatest(1000,round(e.price*0.75/1000)*1000) ELSE 500000 END),'ALL_IN',
 'Giữ supplier hiện có của tour. Giá dự toán 75% giá bán VND hoặc 500.000đ/khách khi thiếu căn cứ; không xác nhận hợp đồng hay năng lực.'
FROM public."ShoreExcursion" e LEFT JOIN LATERAL (SELECT unit_cost FROM public."EconomicsReferenceRate" r WHERE r.excursion_id=e.shore_excursion_id AND r.status<>'RETIRED' ORDER BY (r.status='APPROVED') DESC,r.effective_from DESC,r.rate_code LIMIT 1) r ON true
WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.excursion_code NOT LIKE 'DEMO-%' AND NOT EXISTS(SELECT 1 FROM public."CatalogSupply" x WHERE x.excursion_id=e.shore_excursion_id AND x.is_default AND x.status<>'RETIRED') ON CONFLICT DO NOTHING;
-- Read-only estimate for current fare-template benefits. No quantity assumption for unlimited benefits.
-- Service unit must match entitlement; activities are allocated per participant, shore per passenger.
CREATE OR REPLACE VIEW public."FareBenefitSupplyEstimate" AS
SELECT b.benefit_id,b.template_version_id,b.inclusion,b.quantity_limit,b.usage_unit,b.service_unit_code,
 s.supply_id,s.supplier_id,s.source_type,s.status AS supply_status,s.cost_unit,s.cost_component,s.effective_from,s.effective_to,
 CASE WHEN b.inclusion IN ('OPTIONAL','NOT_INCLUDED') THEN 0::numeric
      WHEN s.supply_id IS NULL OR b.quantity_limit IS NULL OR s.effective_from>CURRENT_DATE OR s.effective_to<CURRENT_DATE THEN NULL
      WHEN b.service_id IS NOT NULL AND b.service_unit_code IS NOT NULL AND b.service_unit_code=s.cost_unit THEN b.quantity_limit*s.unit_cost_vnd
      WHEN b.onboard_activity_id IS NOT NULL AND s.cost_unit='SESSION' AND s.allocation_participants>0 THEN b.quantity_limit*(s.unit_cost_vnd/s.allocation_participants+s.participant_extra_vnd)
      WHEN b.shore_excursion_id IS NOT NULL AND s.cost_unit='PERSON_TRIP' THEN b.quantity_limit*s.unit_cost_vnd
      ELSE NULL END AS estimated_included_cost_vnd
FROM public."FarePackageBenefit" b LEFT JOIN public."CatalogSupply" s ON s.is_default AND s.status<>'RETIRED' AND ((b.service_id IS NOT NULL AND s.service_id=b.service_id) OR (b.onboard_activity_id IS NOT NULL AND s.activity_id=b.onboard_activity_id) OR (b.shore_excursion_id IS NOT NULL AND s.excursion_id=b.shore_excursion_id));
-- Legacy TourPackage benefits are also supported. Do not sum different owner scopes.
CREATE OR REPLACE VIEW public."TourPackageSupplyEstimate" AS
WITH benefit AS (
 SELECT tour_package_id,service_id,NULL::uuid AS activity_id,NULL::uuid AS excursion_id,benefit_type::text AS benefit_type,quantity_limit,unit_code,owner_scope FROM public."TourPackageService"
 UNION ALL SELECT tour_package_id,NULL::uuid,onboard_activity_id,NULL::uuid,benefit_type::text,quantity_limit,unit_code,owner_scope FROM public."TourPackageActivity"
 UNION ALL SELECT tour_package_id,NULL::uuid,NULL::uuid,shore_excursion_id,benefit_type::text,quantity_limit,unit_code,owner_scope FROM public."TourPackageExcursion"
)
SELECT b.*,s.supplier_id,s.source_type,s.status AS supply_status,s.cost_unit,s.cost_component,
 CASE WHEN b.benefit_type IN ('OPTIONAL','NOT_INCLUDED') THEN 0::numeric
 WHEN b.benefit_type NOT IN ('INCLUDED','LIMITED','LIMITED_INCLUDED') OR s.supply_id IS NULL OR b.quantity_limit IS NULL OR s.effective_from>CURRENT_DATE OR s.effective_to<CURRENT_DATE THEN NULL
 WHEN b.service_id IS NOT NULL AND b.unit_code=s.cost_unit THEN b.quantity_limit*s.unit_cost_vnd
 WHEN b.activity_id IS NOT NULL AND b.owner_scope='PASSENGER' AND s.cost_unit='SESSION' AND s.allocation_participants>0 THEN b.quantity_limit*(s.unit_cost_vnd/s.allocation_participants+s.participant_extra_vnd)
 WHEN b.excursion_id IS NOT NULL AND b.owner_scope='PASSENGER' AND s.cost_unit='PERSON_TRIP' THEN b.quantity_limit*s.unit_cost_vnd
 ELSE NULL END AS estimated_included_cost_vnd
FROM benefit b LEFT JOIN public."CatalogSupply" s ON s.is_default AND s.status<>'RETIRED' AND ((b.service_id IS NOT NULL AND s.service_id=b.service_id) OR (b.activity_id IS NOT NULL AND s.activity_id=b.activity_id) OR (b.excursion_id IS NOT NULL AND s.excursion_id=b.excursion_id));
