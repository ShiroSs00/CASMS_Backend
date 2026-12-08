-- CASMS insurance supplier master-data completion, after V61 / V211.
-- Flyway executes this migration transactionally. For manual QA only use psql -1 -v ON_ERROR_STOP=1 -f.
-- No new supplier, ship, ship type, cruise, booking, insurance selection or passenger policy.
-- Scenario tariffs and coverage are internal reference data, not actual insurer quotes.
SET LOCAL lock_timeout = '10s';

ALTER TABLE public."InsuranceReferencePlan"
  ADD COLUMN IF NOT EXISTS coverage_kind varchar(20) NOT NULL DEFAULT 'BASELINE'
    CHECK (coverage_kind IN ('BASELINE','OPTIONAL_ADDON','BOTH')),
  ADD COLUMN IF NOT EXISTS exclusions text,
  ADD COLUMN IF NOT EXISTS revision integer NOT NULL DEFAULT 1 CHECK (revision > 0),
  ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now();

-- Preserve old plan codes and confirmed snapshots. Mark legacy optional-linked plans as dual-use
-- for historical interpretation only; plans with incomplete terms are not eligible for new choices.
UPDATE public."InsuranceReferencePlan" p SET coverage_kind='BOTH'
WHERE p.coverage_kind='BASELINE' AND EXISTS (
 SELECT 1 FROM public."CruiseInsuranceSelection" c WHERE c.plan_code=p.plan_code AND c.coverage_kind='OPTIONAL_ADDON');

CREATE INDEX IF NOT EXISTS idx_insurance_plan_supplier_scope_kind
 ON public."InsuranceReferencePlan"(supplier_id,scope,risk_level,coverage_kind,effective_from,effective_to)
 WHERE status='ESTIMATE';

CREATE TEMP TABLE ins_target ON COMMIT DROP AS
SELECT s.supplier_id,s.supplier_name
FROM public."Supplier" s
WHERE s.verification_status <> 'REJECTED'
 AND COALESCE(s.supplier_type,'') NOT IN ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
 AND NOT EXISTS (SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
 AND EXISTS (SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
 AND NOT EXISTS (SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability<>'INSURANCE');

-- Every pure external insurer: six baseline and six optional slots, domestic/international x LOW/MEDIUM/HIGH.
CREATE TEMP TABLE ins_template (
 scope text NOT NULL, risk_level text NOT NULL, coverage_kind text NOT NULL,
 suffix text PRIMARY KEY, name_vi text NOT NULL, name_en text NOT NULL,
 premium numeric(19,4) NOT NULL, insured numeric(19,4) NOT NULL,
 coverage_note text NOT NULL, exclusions text NOT NULL
) ON COMMIT DROP;
INSERT INTO ins_template VALUES
 ('DOMESTIC','LOW','BASELINE','VN-L-B','Du lịch nội địa cơ bản','Domestic travel standard',15000,100000000,'Phương án cơ sở cho hành trình nội địa, gồm tai nạn cá nhân và chi phí cấp cứu y tế trong phạm vi điều khoản được xác nhận.','Không áp dụng cho bệnh có sẵn, hành vi cố ý, hoạt động nguy hiểm ngoài danh mục hoặc sự kiện ngoài thời hạn bảo hiểm.'),
 ('DOMESTIC','MEDIUM','BASELINE','VN-M-B','Du lịch nội địa mở rộng','Domestic travel enhanced',30000,200000000,'Phương án cơ sở mở rộng cho hành trình có hoạt động tham quan và vận động có hướng dẫn; hỗ trợ tai nạn và cấp cứu theo điều khoản.','Không áp dụng cho hành vi cố ý, bệnh có sẵn và hoạt động thể thao mạo hiểm không được chấp thuận trong phương án chuyến.'),
 ('DOMESTIC','HIGH','BASELINE','VN-H-B','Du lịch nội địa nâng cao','Domestic travel higher-risk',50000,300000000,'Phương án cơ sở cho chương trình được đánh giá rủi ro cao; quyền lợi tai nạn, cấp cứu và vận chuyển y tế theo hoạt động được xác nhận cụ thể.','Không mặc nhiên bảo hiểm lặn bình khí, thể thao đối kháng, đua tốc độ hoặc hoạt động biển nguy hiểm chưa được ghi trong điều khoản.'),
 ('INTERNATIONAL','LOW','BASELINE','QT-L-B','Du lịch quốc tế cơ bản','International travel standard',80000,500000000,'Phương án cơ sở cho hành trình quốc tế, gồm tai nạn cá nhân, cấp cứu y tế và hỗ trợ liên hệ tại điểm đến thuộc phạm vi được xác nhận.','Không áp dụng ngoài lãnh thổ được chấp thuận, bệnh có sẵn, hành vi cố ý hoặc hoạt động nguy hiểm chưa được bảo hiểm.'),
 ('INTERNATIONAL','MEDIUM','BASELINE','QT-M-B','Du lịch quốc tế mở rộng','International travel enhanced',120000,1000000000,'Phương án cơ sở mở rộng cho hành trình quốc tế có tham quan và vận động có hướng dẫn; hỗ trợ y tế và vận chuyển cấp cứu theo điều khoản.','Loại trừ bệnh có sẵn, hành vi cố ý, điểm đến ngoài phạm vi và hoạt động mạo hiểm không được ghi nhận trong phương án.'),
 ('INTERNATIONAL','HIGH','BASELINE','QT-H-B','Du lịch quốc tế nâng cao','International travel higher-risk',200000,2000000000,'Phương án cơ sở quốc tế cho chương trình có mức rủi ro cao; quyền lợi y tế, hỗ trợ vận chuyển cấp cứu và tai nạn theo phạm vi đã xác nhận.','Không mặc nhiên bảo hiểm hoạt động biển nguy hiểm, lặn bình khí, đua tốc độ, điểm đến bị loại trừ hoặc sự kiện ngoài thời hạn.'),
 ('DOMESTIC','LOW','OPTIONAL_ADDON','VN-L-A','Nội địa bổ sung an tâm','Domestic travel optional standard',10000,50000000,'Quyền lợi bổ sung tự nguyện cho khách có bảo hiểm cơ sở; hỗ trợ chi phí tai nạn và cấp cứu theo hạn mức riêng. Không thay thế bảo hiểm cơ sở.','Không chi trả trùng cùng khoản tổn thất vượt điều khoản; loại trừ bệnh có sẵn, hành vi cố ý và hoạt động ngoài phạm vi.'),
 ('DOMESTIC','MEDIUM','OPTIONAL_ADDON','VN-M-A','Nội địa bổ sung mở rộng','Domestic travel optional enhanced',20000,100000000,'Quyền lợi bổ sung tự nguyện cho hoạt động tham quan, vận động có hướng dẫn và hỗ trợ cấp cứu theo hạn mức riêng.','Không mặc nhiên bao gồm thể thao mạo hiểm; loại trừ hành vi cố ý, bệnh có sẵn và chi phí đã được bồi hoàn ngoài điều khoản.'),
 ('DOMESTIC','HIGH','OPTIONAL_ADDON','VN-H-A','Nội địa bổ sung nâng cao','Domestic travel optional higher-risk',35000,200000000,'Quyền lợi bổ sung tự nguyện cho hành khách thuộc chương trình rủi ro cao, hỗ trợ y tế và vận chuyển cấp cứu theo điều khoản được xác nhận.','Hoạt động nguy hiểm phải được xác nhận rõ; không mặc nhiên bảo hiểm lặn bình khí hoặc đua tốc độ. Không chi trả trùng ngoài điều khoản.'),
 ('INTERNATIONAL','LOW','OPTIONAL_ADDON','QT-L-A','Quốc tế bổ sung an tâm','International travel optional standard',30000,250000000,'Quyền lợi bổ sung tự nguyện tại các điểm đến được xác nhận, hỗ trợ chi phí y tế và tai nạn theo hạn mức riêng.','Loại trừ ngoài phạm vi địa lý, bệnh có sẵn và hành vi cố ý; không chi trả trùng ngoài điều khoản.'),
 ('INTERNATIONAL','MEDIUM','OPTIONAL_ADDON','QT-M-A','Quốc tế bổ sung mở rộng','International travel optional enhanced',50000,500000000,'Quyền lợi bổ sung tự nguyện cho chi phí y tế, vận chuyển cấp cứu và hoạt động tham quan thuộc phạm vi được xác nhận.','Không áp dụng cho hoạt động nguy hiểm chưa được chấp thuận, điểm đến ngoài phạm vi hoặc chi phí trùng ngoài điều khoản.'),
 ('INTERNATIONAL','HIGH','OPTIONAL_ADDON','QT-H-A','Quốc tế bổ sung nâng cao','International travel optional higher-risk',80000,1000000000,'Quyền lợi bổ sung tự nguyện cho chương trình quốc tế rủi ro cao; hỗ trợ y tế và vận chuyển cấp cứu theo hạn mức riêng, không thay thế gói cơ sở.','Không mặc nhiên bảo hiểm lặn bình khí, đua tốc độ, hoạt động mạo hiểm hoặc lãnh thổ ngoài phạm vi đã xác nhận. Không chi trả trùng ngoài điều khoản.');

-- Complete the old V60 domestic scenario plans in place only when not used in a cruise.
-- Preserve existing plan code, tariff and insured amount; no history/snapshot rewrite.
UPDATE public."InsuranceReferencePlan" p
 SET coverage_note=t.coverage_note, exclusions=t.exclusions, updated_at=now(), revision=p.revision+1
 FROM ins_target s, ins_template t
 WHERE p.supplier_id=s.supplier_id AND p.plan_code LIKE 'CP26-INS-%'
 AND p.status='ESTIMATE' AND p.coverage_kind='BASELINE'
 AND t.coverage_kind='BASELINE' AND p.scope=t.scope AND p.risk_level=t.risk_level
 AND NULLIF(btrim(p.exclusions),'') IS NULL
 AND NOT EXISTS (SELECT 1 FROM public."CruiseInsuranceSelection" c WHERE c.plan_code=p.plan_code);

-- Seed only missing current slots; don't duplicate suitable existing plans.
-- Supplier id, not a name match, establishes ownership. Deterministic code for idempotent insert.
INSERT INTO public."InsuranceReferencePlan"(
 plan_code,supplier_id,name_vi,name_en,scope,risk_level,coverage_kind,
 premium_per_person_day_vnd,target_sum_insured_vnd,effective_from,effective_to,
 source_url,coverage_note,exclusions,status)
SELECT 'BH-'||replace(s.supplier_id::text,'-','')||'-'||t.suffix,
 s.supplier_id,t.name_vi,t.name_en,t.scope,t.risk_level,t.coverage_kind,
 t.premium,t.insured,DATE '2026-12-08',DATE '2029-12-31',NULL,t.coverage_note,t.exclusions,'ESTIMATE'
FROM ins_target s CROSS JOIN ins_template t
WHERE NOT EXISTS (
 SELECT 1 FROM public."InsuranceReferencePlan" p
 WHERE p.supplier_id=s.supplier_id AND p.scope=t.scope AND p.risk_level=t.risk_level
 AND p.coverage_kind=t.coverage_kind AND p.status='ESTIMATE'
 AND p.effective_from<=DATE '2026-12-08' AND (p.effective_to IS NULL OR p.effective_to>=DATE '2026-12-08')
 AND NULLIF(btrim(p.coverage_note),'') IS NOT NULL AND NULLIF(btrim(p.exclusions),'') IS NOT NULL
 AND (t.coverage_kind='BASELINE' OR p.premium_per_person_day_vnd>0)
) ON CONFLICT(plan_code) DO NOTHING;

-- Record scenario provenance outside the user-visible plan descriptions.
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'INSURANCE_PLAN',p.plan_code,'ESTIMATE','CASMS V62/V212 insurance catalogue scenario',
 'Biểu phí, hạn mức và điều khoản là dữ liệu tham chiếu mô phỏng nội bộ; không phải báo giá, hợp đồng hay cam kết bảo hiểm của doanh nghiệp. Finance xác nhận chứng từ và phạm vi thực tế từng chuyến.',DATE '2026-12-08'
FROM public."InsuranceReferencePlan" p JOIN ins_target s USING(supplier_id)
WHERE (p.plan_code LIKE 'BH-%' OR p.plan_code LIKE 'CP26-INS-%') AND p.status='ESTIMATE'
ON CONFLICT(entity_kind,entity_code,source_kind) DO NOTHING;

-- No automatic reclassification, supplier verification, retirement of live assignments or removal
-- of existing contracts. Mixed legacy and bad associations are explicit audit findings.
-- A genuinely missing slot should fail migration rather than claim complete data silently.
DO $$ BEGIN
 IF EXISTS (
  SELECT 1 FROM ins_target s CROSS JOIN ins_template t
  WHERE NOT EXISTS (
   SELECT 1 FROM public."InsuranceReferencePlan" p WHERE p.supplier_id=s.supplier_id
    AND p.scope=t.scope AND p.risk_level=t.risk_level AND p.coverage_kind=t.coverage_kind
    AND p.status='ESTIMATE' AND p.effective_from<=DATE '2026-12-08'
    AND (p.effective_to IS NULL OR p.effective_to>=DATE '2026-12-08')
    AND NULLIF(btrim(p.coverage_note),'') IS NOT NULL AND NULLIF(btrim(p.exclusions),'') IS NOT NULL
    AND (t.coverage_kind='BASELINE' OR p.premium_per_person_day_vnd>0)
  )
 ) THEN RAISE EXCEPTION 'Insurance catalog missing one or more required reference slots'; END IF;
END $$;

SELECT s.supplier_name,p.scope,p.coverage_kind,count(*) AS current_plans
FROM ins_target s JOIN public."InsuranceReferencePlan" p USING(supplier_id)
WHERE p.status='ESTIMATE' AND p.effective_from<=DATE '2026-12-08'
 AND (p.effective_to IS NULL OR p.effective_to>=DATE '2026-12-08')
 AND NULLIF(btrim(p.exclusions),'') IS NOT NULL
GROUP BY s.supplier_name,p.scope,p.coverage_kind ORDER BY s.supplier_name,p.scope,p.coverage_kind;
