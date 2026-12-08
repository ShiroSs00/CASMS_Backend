-- CASMS V60/V210 | Supplier operational seed for academic capstone deployment.
-- Reviewed source: 713307210a5c45eff3fdfb60daa104bd0187d9a6. Revised combined completion + menu correction.
-- Run AFTER V59/V209 via Flyway (or psql --single-transaction for a disposable QA copy).
-- All CAPSTONE references are INTERNAL scenario records, NOT actual third-party signatures,
-- legal certificates or evidence of real-world supplier qualification. Existing commercial
-- history is retained; invalid unreferenced draft links are removed, invalid historical links retired. No cruise, booking, POS sale or payment is created.
SET LOCAL lock_timeout='15s';
SET LOCAL statement_timeout='15min';
DO $$ BEGIN
 IF NOT EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE success AND version IN ('59','209')) THEN
  RAISE EXCEPTION 'Apply consolidated V59 or legacy V209 first';
 END IF;
 IF NOT EXISTS(SELECT 1 FROM public."TaxRateCatalog" WHERE tax_code='VAT_STANDARD' AND active) THEN RAISE EXCEPTION 'Active VAT_STANDARD tax code required'; END IF;
END $$;
CREATE TEMP TABLE cp_settings ON COMMIT DROP AS SELECT
 DATE '2026-12-08' AS starts, DATE '2029-12-31' AS ends,
 md5('CASMS-CAPSTONE:SEED-ACTOR')::uuid AS actor_id;
-- A non-login technical audit identity, not an actual employee approval or role assignment.
INSERT INTO public."User"(user_id,username,password_hash,status,created_at,updated_at)
SELECT actor_id,'casms-capstone-seed','!DISABLED-CAPSTONE-SEED!','DISABLED',now(),now() FROM cp_settings
ON CONFLICT(user_id) DO NOTHING;
DO $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM public."User" u JOIN cp_settings x ON x.actor_id=u.user_id
   WHERE u.username='casms-capstone-seed' AND u.status='DISABLED') THEN
   RAISE EXCEPTION 'Capstone audit actor collision';
 END IF;
END $$;
-- 0. Minimal schema extension: a commercial menu has one program context; product
-- rows remain in SupplierMenuItem, service/activity options reference existing offerings.
ALTER TABLE public."SupplierMenu" ADD COLUMN IF NOT EXISTS activity_id uuid REFERENCES public."OnboardActivity"(onboard_activity_id);
ALTER TABLE public."SupplierMenu" ALTER COLUMN service_id DROP NOT NULL;
DO $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM pg_constraint WHERE conrelid='public."SupplierMenu"'::regclass AND conname='supplier_menu_context_v60_check') THEN
  ALTER TABLE public."SupplierMenu" ADD CONSTRAINT supplier_menu_context_v60_check CHECK(num_nonnulls(service_id,activity_id)=1);
 END IF;
END $$;
CREATE TABLE IF NOT EXISTS public."SupplierMenuProgramItem" (
 menu_id uuid NOT NULL REFERENCES public."SupplierMenu"(menu_id),
 offering_id uuid NOT NULL REFERENCES public."SupplierContractOffering"(offering_id),
 sort_order integer NOT NULL DEFAULT 0 CHECK(sort_order>=0),
 PRIMARY KEY(menu_id,offering_id)
);
CREATE INDEX IF NOT EXISTS supplier_menu_program_offering_idx ON public."SupplierMenuProgramItem"(offering_id);
-- Historical invalid offerings must be excluded from NEW selections without breaking FKs.
ALTER TABLE public."SupplierContractOffering" ADD COLUMN IF NOT EXISTS retired_at timestamptz;
ALTER TABLE public."SupplierContractOffering" ADD COLUMN IF NOT EXISTS retired_reason text;
-- Restrict hard deletes even for ON DELETE CASCADE foreign keys; preserve all dependent history.
CREATE OR REPLACE FUNCTION pg_temp.cp_has_ref(parent_table regclass, parent_col text, parent_id uuid, ignored_table regclass DEFAULT NULL)
RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE f record; hit boolean;
BEGIN
 FOR f IN SELECT c.conrelid::regclass AS child, array_length(c.conkey,1) AS n, a.attname AS child_col
  FROM pg_constraint c JOIN pg_attribute p ON p.attrelid=c.confrelid AND p.attnum=ANY(c.confkey)
  JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=c.conkey[1]
  WHERE c.contype='f' AND c.confrelid=parent_table AND p.attname=parent_col
   AND (ignored_table IS NULL OR c.conrelid<>ignored_table)
 LOOP
  IF f.n<>1 THEN RETURN true; END IF;
  EXECUTE format('SELECT EXISTS (SELECT 1 FROM %s WHERE %I=$1)',f.child,f.child_col) INTO hit USING parent_id;
  IF hit THEN RETURN true; END IF;
 END LOOP;
 RETURN false;
END $$;
CREATE TEMP TABLE cp_cleanup_log(entity_kind text,entity_id uuid,action text,reason text) ON COMMIT DROP;
-- Seed the known category before testing for mismatched capability.
INSERT INTO public."SupplierCapability"(supplier_id,capability)
SELECT supplier_id,CASE upper(supplier_type) WHEN 'TOUR_OPERATOR' THEN 'SHORE_TOUR' WHEN 'CREW_SUPPLY' THEN 'CREW_SUPPLY' WHEN 'HOUSEKEEPING_CREW' THEN 'HOUSEKEEPING_CREW' WHEN 'INSURANCE' THEN 'INSURANCE' WHEN 'ENTERTAINMENT' THEN 'ONBOARD_ACTIVITY' ELSE 'ONBOARD_SERVICE' END
FROM public."Supplier" s WHERE upper(supplier_type) IN ('TOUR_OPERATOR','CREW_SUPPLY','HOUSEKEEPING_CREW','INSURANCE','ENTERTAINMENT','CATERING','CONNECTIVITY','SPA','PHOTO','RETAIL') AND verification_status<>'REJECTED'
 AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id) ON CONFLICT DO NOTHING;
-- Explicit correction from the reported UI: 365Aplus is a shore-tour operator in V3.
-- Do not infer that every TOUR_OPERATOR is single-capability; only this named seed is corrected.
CREATE TEMP TABLE cp_wrong365 ON COMMIT DROP AS
SELECT supplier_id FROM public."Supplier" WHERE lower(btrim(supplier_name))='365aplus travel' AND supplier_type='TOUR_OPERATOR';
DO $$ BEGIN IF (SELECT count(*) FROM cp_wrong365)>1 THEN RAISE EXCEPTION 'Ambiguous 365Aplus identity'; END IF; END $$;
INSERT INTO public."SupplierCapability"(supplier_id,capability) SELECT supplier_id,'SHORE_TOUR' FROM cp_wrong365 ON CONFLICT DO NOTHING;
DELETE FROM public."SupplierCapability" c USING cp_wrong365 s WHERE c.supplier_id=s.supplier_id AND c.capability IN ('ONBOARD_SERVICE','ONBOARD_ACTIVITY','CREW_SUPPLY','HOUSEKEEPING_CREW');
-- Identify invalid offers by exact relationship/capability, not by label or inactivity alone.
CREATE TEMP TABLE cp_bad_offer ON COMMIT DROP AS
SELECT o.offering_id,k.supplier_id,k.contract_id FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
WHERE o.retired_at IS NULL AND (
 EXISTS(SELECT 1 FROM cp_wrong365 x WHERE x.supplier_id=k.supplier_id) AND (o.service_id IS NOT NULL OR o.activity_id IS NOT NULL OR o.workforce_position IS NOT NULL)
 OR o.service_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=k.supplier_id AND c.capability='ONBOARD_SERVICE')
 OR o.activity_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=k.supplier_id AND c.capability='ONBOARD_ACTIVITY')
 OR o.excursion_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=k.supplier_id AND c.capability='SHORE_TOUR')
 OR o.workforce_position IS NOT NULL AND NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=k.supplier_id AND c.capability=CASE WHEN upper(o.workforce_position) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END)
 OR o.service_id IS NOT NULL AND o.fulfillment_mode='SERVICE_ONLY' AND EXISTS(SELECT 1 FROM public."Service" s WHERE s.service_id=o.service_id AND s.service_code IN ('MD-SVC-003','MD-SVC-029'))
);
-- Invalid menus: wrong supplier capability, wrong context, mismatched contract owner, or invalid offering.
CREATE TEMP TABLE cp_bad_menu ON COMMIT DROP AS
SELECT m.menu_id FROM public."SupplierMenu" m LEFT JOIN public."SupplierContractOffering" o USING(offering_id) LEFT JOIN public."SupplierContract" k USING(contract_id)
WHERE m.status<>'RETIRED' AND (
 NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=m.supplier_id AND c.capability=CASE WHEN m.activity_id IS NOT NULL THEN 'ONBOARD_ACTIVITY' ELSE 'ONBOARD_SERVICE' END)
 OR m.offering_id IN (SELECT offering_id FROM cp_bad_offer)
 OR m.offering_id IS NOT NULL AND (k.supplier_id IS DISTINCT FROM m.supplier_id OR o.service_id IS DISTINCT FROM m.service_id OR o.activity_id IS DISTINCT FROM m.activity_id OR o.retired_at IS NOT NULL)
 OR EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=m.menu_id) AND o.fulfillment_mode='SERVICE_ONLY'
);
DO $$ DECLARE x record; BEGIN
 FOR x IN SELECT menu_id FROM cp_bad_menu LOOP
  IF NOT pg_temp.cp_has_ref('public."SupplierMenu"','menu_id',x.menu_id,'public."SupplierMenuItem"')
     AND NOT EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=x.menu_id AND pg_temp.cp_has_ref('public."SupplierMenuItem"','menu_item_id',i.menu_item_id)) THEN
   DELETE FROM public."SupplierMenuItem" WHERE menu_id=x.menu_id;
   DELETE FROM public."SupplierMenu" WHERE menu_id=x.menu_id;
   INSERT INTO cp_cleanup_log VALUES('MENU',x.menu_id,'DELETED','Sai supplier/context/offering; không có tham chiếu');
  ELSE
   UPDATE public."SupplierMenu" SET status='RETIRED' WHERE menu_id=x.menu_id;
   INSERT INTO cp_cleanup_log VALUES('MENU',x.menu_id,'RETIRED','Giữ lịch sử');
  END IF;
 END LOOP;
END $$;
-- Correct category mismatches in previously generated CP26 retail menus.
-- Keep every item in a referenced version intact; retire the whole version.
CREATE TEMP TABLE cp_bad_menu_item ON COMMIT DROP AS
SELECT i.menu_item_id,i.menu_id FROM public."SupplierMenuItem" i JOIN public."SupplierMenu" m USING(menu_id) JOIN public."Service" sv USING(service_id) JOIN public."Product" p USING(product_id)
WHERE m.menu_code LIKE 'CP26-%' AND m.status<>'RETIRED' AND sv.service_code IN ('OP-SVC-033','OP-SVC-034','OP-SVC-035','OP-SVC-036')
 AND NOT (CASE sv.service_code WHEN 'OP-SVC-033' THEN p.product_type='SOUVENIR' OR p.product_code='MD-PROD-001' WHEN 'OP-SVC-034' THEN p.product_type IN ('TRAVEL','ACCESSORY') WHEN 'OP-SVC-035' THEN p.product_type='BEACH' WHEN 'OP-SVC-036' THEN p.product_type='PERSONAL_CARE' ELSE true END);
DO $$ DECLARE x record; BEGIN
 FOR x IN SELECT DISTINCT menu_id FROM cp_bad_menu_item LOOP
  IF pg_temp.cp_has_ref('public."SupplierMenu"','menu_id',x.menu_id,'public."SupplierMenuItem"') OR EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=x.menu_id AND pg_temp.cp_has_ref('public."SupplierMenuItem"','menu_item_id',i.menu_item_id)) THEN
   UPDATE public."SupplierMenu" SET status='RETIRED' WHERE menu_id=x.menu_id;
   INSERT INTO cp_cleanup_log VALUES('MENU',x.menu_id,'RETIRED','Sai nhóm sản phẩm; giữ nguyên phiên bản đã được sử dụng');
  ELSE
   INSERT INTO cp_cleanup_log SELECT 'MENU_ITEM',menu_item_id,'DELETED','Nhóm sản phẩm không khớp dịch vụ bán lẻ' FROM cp_bad_menu_item WHERE menu_id=x.menu_id;
   DELETE FROM public."SupplierMenuItem" i USING cp_bad_menu_item b WHERE i.menu_item_id=b.menu_item_id AND b.menu_id=x.menu_id;
  END IF;
 END LOOP;
END $$;
-- Remove or retire wrong CatalogSupply rows for the reported tour operator.
DO $$ DECLARE x record; BEGIN
 FOR x IN SELECT c.supply_id FROM public."CatalogSupply" c JOIN cp_wrong365 s USING(supplier_id) WHERE c.source_type='OUTSOURCED' AND c.status<>'RETIRED' AND (c.service_id IS NOT NULL OR c.activity_id IS NOT NULL) LOOP
  IF NOT pg_temp.cp_has_ref('public."CatalogSupply"','supply_id',x.supply_id) THEN
   DELETE FROM public."CatalogSupply" WHERE supply_id=x.supply_id;
   INSERT INTO cp_cleanup_log VALUES('CATALOG_SUPPLY',x.supply_id,'DELETED','Sai phạm vi cung ứng tour');
  ELSE
   UPDATE public."CatalogSupply" SET status='RETIRED' WHERE supply_id=x.supply_id;
   INSERT INTO cp_cleanup_log VALUES('CATALOG_SUPPLY',x.supply_id,'RETIRED','Giữ lịch sử');
  END IF;
 END LOOP;
END $$;
-- Existing invalid workforce teams must not be selectable, including DRAFT.
CREATE TEMP TABLE cp_bad_team ON COMMIT DROP AS
SELECT t.team_id FROM public."SupplierWorkforceTeam" t LEFT JOIN public."SupplierContractOffering" o USING(offering_id) LEFT JOIN public."SupplierContract" k USING(contract_id)
WHERE t.status<>'RETIRED' AND (NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=t.supplier_id AND c.capability=CASE WHEN t.team_type='HOUSEKEEPING' THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END)
 OR t.offering_id IN(SELECT offering_id FROM cp_bad_offer)
 OR t.offering_id IS NOT NULL AND (k.supplier_id IS DISTINCT FROM t.supplier_id OR (o.workforce_position IS NULL OR (t.team_type='HOUSEKEEPING') IS DISTINCT FROM (upper(o.workforce_position) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY'))) OR o.retired_at IS NOT NULL));
DO $$ DECLARE x record; BEGIN
 FOR x IN SELECT team_id FROM cp_bad_team LOOP
  IF NOT pg_temp.cp_has_ref('public."SupplierWorkforceTeam"','team_id',x.team_id,'public."SupplierWorkforceTeamMember"') THEN
   DELETE FROM public."SupplierWorkforceTeamMember" WHERE team_id=x.team_id;
   DELETE FROM public."SupplierWorkforceTeam" WHERE team_id=x.team_id;
   INSERT INTO cp_cleanup_log VALUES('TEAM',x.team_id,'DELETED','Sai năng lực/loại offering');
  ELSE
   UPDATE public."SupplierWorkforceTeam" SET status='RETIRED',revision=revision+1 WHERE team_id=x.team_id;
   INSERT INTO cp_cleanup_log VALUES('TEAM',x.team_id,'RETIRED','Giữ lịch sử');
  END IF;
 END LOOP;
END $$;
DO $$ DECLARE x record; BEGIN
 FOR x IN SELECT m.member_id FROM public."SupplierWorkforceMember" m WHERE m.status<>'INACTIVE' AND NOT EXISTS(
  SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=m.supplier_id AND c.capability=CASE WHEN upper(m.position_code) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END)
 LOOP
  IF NOT pg_temp.cp_has_ref('public."SupplierWorkforceMember"','member_id',x.member_id) THEN
   DELETE FROM public."SupplierWorkforceMember" WHERE member_id=x.member_id;
   INSERT INTO cp_cleanup_log VALUES('ROSTER',x.member_id,'DELETED','Sai nhóm cung ứng nhân sự');
  ELSE
   UPDATE public."SupplierWorkforceMember" SET status='INACTIVE',revision=revision+1 WHERE member_id=x.member_id;
   INSERT INTO cp_cleanup_log VALUES('ROSTER',x.member_id,'INACTIVATED','Giữ lịch sử');
  END IF;
 END LOOP;
END $$;
DO $$ DECLARE x record; BEGIN
 FOR x IN SELECT b.offering_id,k.status FROM cp_bad_offer b JOIN public."SupplierContract" k USING(contract_id) LOOP
  -- Keep original V58/V59 planning identities for provenance and regression, but exclude from choices.
  IF x.status='DRAFT' AND NOT pg_temp.cp_has_ref('public."SupplierContractOffering"','offering_id',x.offering_id)
    AND NOT EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.source_kind='ESTIMATE' AND ((e.entity_kind='PLAN_OFFER' AND md5('CASMS-V58-PLAN-OFFER:'||e.entity_code)::uuid=x.offering_id) OR (e.entity_kind='PLAN59_OFFER' AND md5('CASMS-V59-PLAN-OFFER:'||e.entity_code)::uuid=x.offering_id))) THEN
   DELETE FROM public."SupplierContractOffering" WHERE offering_id=x.offering_id;
   INSERT INTO cp_cleanup_log VALUES('OFFERING',x.offering_id,'DELETED','Sai nguồn cung, hợp đồng nháp chưa được sử dụng');
  ELSE
   UPDATE public."SupplierContractOffering" SET retired_at=now(),retired_reason='CAPSTONE: sai capability hoặc cấu hình gọi món' WHERE offering_id=x.offering_id;
   INSERT INTO cp_cleanup_log VALUES('OFFERING',x.offering_id,'RETIRED','Giữ lịch sử hoặc seed gốc');
  END IF;
 END LOOP;
END $$;
-- Delete the reported empty incorrect draft only, not other contracts or signed history.
DO $$ DECLARE x record; BEGIN
 FOR x IN SELECT k.contract_id FROM public."SupplierContract" k JOIN cp_wrong365 s USING(supplier_id)
 WHERE k.contract_code='HD-BP-2027-01' AND k.status='DRAFT' AND NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o WHERE o.contract_id=k.contract_id)
 LOOP IF NOT pg_temp.cp_has_ref('public."SupplierContract"','contract_id',x.contract_id) THEN
  DELETE FROM public."SupplierContract" WHERE contract_id=x.contract_id;
  INSERT INTO cp_cleanup_log VALUES('CONTRACT',x.contract_id,'DELETED','Hợp đồng nháp sai, không còn offering');
 END IF; END LOOP;
END $$;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CAPSTONE_CLEANUP',entity_id::text,'REPO_REFERENCE','CASMS supplier menu correction',jsonb_build_object('kind',entity_kind,'action',action,'reason',reason)::text,DATE '2026-12-08' FROM cp_cleanup_log ON CONFLICT DO NOTHING;

-- 1. Classify using actual existing capability, supplier type and resource linkage.
CREATE TEMP TABLE cp_external ON COMMIT DROP AS
SELECT s.supplier_id,s.supplier_name,s.supplier_type FROM public."Supplier" s
WHERE COALESCE(s.supplier_type,'') NOT IN ('INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY')
 AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
 AND s.verification_status<>'REJECTED';
INSERT INTO public."SupplierCapability"(supplier_id,capability)
SELECT supplier_id,CASE upper(supplier_type)
 WHEN 'TOUR_OPERATOR' THEN 'SHORE_TOUR' WHEN 'CREW_SUPPLY' THEN 'CREW_SUPPLY'
 WHEN 'HOUSEKEEPING_CREW' THEN 'HOUSEKEEPING_CREW' WHEN 'INSURANCE' THEN 'INSURANCE'
 WHEN 'ENTERTAINMENT' THEN 'ONBOARD_ACTIVITY' ELSE 'ONBOARD_SERVICE' END
FROM cp_external WHERE upper(supplier_type) IN ('TOUR_OPERATOR','CREW_SUPPLY','HOUSEKEEPING_CREW','INSURANCE','ENTERTAINMENT','CATERING','CONNECTIVITY','SPA','PHOTO','RETAIL')
ON CONFLICT DO NOTHING;
-- Derive only from exact planning offer relationships; no blanket capabilities.
CREATE TEMP TABLE cp_plan ON COMMIT DROP AS
SELECT o.*,k.supplier_id,k.engagement_type AS contract_engagement
FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
JOIN cp_external x ON x.supplier_id=k.supplier_id
WHERE k.status='DRAFT' AND k.signed_on IS NULL AND k.document_ref IS NULL AND o.retired_at IS NULL
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=k.supplier_id AND c.capability=CASE WHEN o.service_id IS NOT NULL THEN 'ONBOARD_SERVICE' WHEN o.activity_id IS NOT NULL THEN 'ONBOARD_ACTIVITY' WHEN o.excursion_id IS NOT NULL THEN 'SHORE_TOUR' WHEN upper(o.workforce_position) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END)
 AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.source_kind='ESTIMATE' AND
 ((e.entity_kind='PLAN_OFFER' AND md5('CASMS-V58-PLAN-OFFER:'||e.entity_code)::uuid=o.offering_id)
 OR (e.entity_kind='PLAN59_OFFER' AND md5('CASMS-V59-PLAN-OFFER:'||e.entity_code)::uuid=o.offering_id)));
-- Canonical service/activity definitions; internal free guidance remains internal.
CREATE TEMP TABLE cp_resource ON COMMIT DROP AS
SELECT 'SERVICE'::text kind,s.service_id resource_id,s.service_code code,s.service_name label,
 sc.category_code::text category,s.price::numeric price,s.unit_code::text sale_unit,400::int capacity
FROM public."Service" s JOIN public."ServiceCategory" sc USING(service_category_id)
WHERE s.status='ACTIVE' AND s.currency_code='VND' AND s.price>=0
 AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.entity_kind='PLAN_CATALOG' AND e.entity_code='SERVICE:'||s.service_code AND e.source_kind='ESTIMATE')
UNION ALL
SELECT 'ACTIVITY',a.onboard_activity_id,a.activity_code,a.activity_name,'ACTIVITY',a.price,'SESSION',a.capacity
FROM public."OnboardActivity" a WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL
 AND a.status='PLANNED' AND a.currency_code='VND' AND a.price>=0 AND a.capacity>0
 AND NOT (COALESCE(a.internal_guidance_allowed,false) AND a.price=0)
 AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.entity_kind='PLAN_CATALOG' AND e.entity_code='ACTIVITY:'||a.activity_code AND e.source_kind='ESTIMATE');
-- 2. Seed independent ACTIVE scenario offerings, retaining all original draft IDs.
CREATE TEMP TABLE cp_offer (
 ref text PRIMARY KEY,supplier_id uuid NOT NULL,engagement text NOT NULL,
 service_id uuid,activity_id uuid,excursion_id uuid,workforce_position text,
 ship_id uuid,area_id uuid,unit text NOT NULL,unit_cost numeric NOT NULL,quota integer NOT NULL,
 component text NOT NULL,mode text NOT NULL,goods_included boolean NOT NULL,source_offering uuid,
 CHECK(num_nonnulls(service_id,activity_id,excursion_id,workforce_position)=1),CHECK(unit_cost>=0 AND quota>0)
) ON COMMIT DROP;
INSERT INTO cp_offer
SELECT 'PLAN:'||p.offering_id,p.supplier_id,p.contract_engagement,p.service_id,p.activity_id,p.excursion_id,p.workforce_position,
 p.ship_id,p.area_id,p.unit,p.unit_cost,COALESCE(p.max_quantity,400),p.cost_component,p.fulfillment_mode,p.menu_goods_included_in_contract,p.offering_id
FROM cp_plan p WHERE p.currency='VND' AND p.cost_component IS NOT NULL AND p.contract_engagement IN ('LONG_TERM','SHORT_TERM');
-- Per-voyage alternatives to existing long-term menu offerings. Real station/POS placement
-- remains a trip/ship prerequisite for the long-term option, never fabricate a physical station.
INSERT INTO cp_offer
SELECT 'TRIPMENU:'||p.offering_id,p.supplier_id,'SHORT_TERM',p.service_id,NULL,NULL,NULL,NULL,NULL,
 p.unit,p.unit_cost,GREATEST(COALESCE(p.max_quantity,1),30),p.cost_component,p.fulfillment_mode,p.menu_goods_included_in_contract,p.offering_id
FROM cp_plan p WHERE p.service_id IS NOT NULL AND p.contract_engagement='LONG_TERM' AND p.fulfillment_mode IN ('MENU_ONLY','HYBRID')
 AND p.currency='VND' AND p.cost_component IS NOT NULL AND p.ship_id IS NULL AND p.area_id IS NULL;
-- Use existing costed supplier-resource links where no matching scenario or live offering exists.
INSERT INTO cp_offer
SELECT DISTINCT ON (c.supplier_id,c.service_id,c.activity_id,c.excursion_id) 'CAT:'||c.supply_id,c.supplier_id,'SHORT_TERM',c.service_id,c.activity_id,c.excursion_id,NULL,NULL,NULL,
 c.cost_unit,c.unit_cost_vnd,CASE WHEN c.excursion_id IS NOT NULL THEN COALESCE(e.maximum_capacity,40) ELSE 400 END,
 c.cost_component,'SERVICE_ONLY',false,NULL
FROM public."CatalogSupply" c JOIN cp_external x USING(supplier_id)
LEFT JOIN public."ShoreExcursion" e ON e.shore_excursion_id=c.excursion_id
WHERE c.source_type='OUTSOURCED' AND c.status IN ('ESTIMATE','APPROVED') AND c.unit_cost_vnd>=0
 AND NULLIF(btrim(c.cost_unit),'') IS NOT NULL AND c.participant_extra_vnd=0 AND c.allocation_participants IS NULL
 AND (c.effective_to IS NULL OR c.effective_to>=DATE '2026-12-08')
 AND (EXISTS(SELECT 1 FROM cp_resource r WHERE r.resource_id=COALESCE(c.service_id,c.activity_id) AND r.category<>'MD-RETAIL' AND r.code NOT IN ('MD-SVC-003','MD-SVC-029'))
      OR (e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.shore_excursion_id IS NOT NULL))
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" b WHERE b.supplier_id=c.supplier_id AND b.capability=
 CASE WHEN c.service_id IS NOT NULL THEN 'ONBOARD_SERVICE' WHEN c.activity_id IS NOT NULL THEN 'ONBOARD_ACTIVITY' ELSE 'SHORE_TOUR' END)
 AND NOT EXISTS(SELECT 1 FROM cp_offer z WHERE z.supplier_id=c.supplier_id AND z.service_id IS NOT DISTINCT FROM c.service_id
   AND z.activity_id IS NOT DISTINCT FROM c.activity_id AND z.excursion_id IS NOT DISTINCT FROM c.excursion_id)
 AND NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
   WHERE k.supplier_id=c.supplier_id AND k.status='ACTIVE' AND o.retired_at IS NULL AND k.valid_to>=DATE '2026-12-08'
   AND o.service_id IS NOT DISTINCT FROM c.service_id AND o.activity_id IS NOT DISTINCT FROM c.activity_id AND o.excursion_id IS NOT DISTINCT FROM c.excursion_id AND o.workforce_position IS NULL)
ORDER BY c.supplier_id,c.service_id,c.activity_id,c.excursion_id,c.is_default DESC,c.effective_from DESC,c.supply_id;
-- Fill a canonical shore definition's own supplier/offer using its existing V58 preferred link.
-- Do not rewrite an occurrence or a definition already in use by a supply assignment.
CREATE TEMP TABLE cp_shore_preferred ON COMMIT DROP AS
SELECT entity_code,assumption::jsonb AS details FROM public."MasterDataSourceEvidence" WHERE entity_kind='PLAN_SHORE' AND source_kind='ESTIMATE';
UPDATE public."ShoreExcursion" e SET supplier_id=p.supplier_id,updated_at=now()
FROM cp_shore_preferred v JOIN cp_offer p
 ON p.excursion_id=(v.details->>'excursionId')::uuid AND p.supplier_id=(v.details->>'preferredSupplierId')::uuid
WHERE v.entity_code=e.excursion_code
 AND e.definition_status='DRAFT' AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL
 AND NOT EXISTS(SELECT 1 FROM cp_external x WHERE x.supplier_id=e.supplier_id)
 AND NOT EXISTS(SELECT 1 FROM public."CruiseSupplyAssignment" a WHERE a.excursion_id=e.shore_excursion_id);
INSERT INTO cp_offer
SELECT 'SHORE-OWN:'||e.shore_excursion_id,e.supplier_id,'SHORT_TERM',NULL,NULL,e.shore_excursion_id,NULL,NULL,NULL,
 'PERSON_TRIP',GREATEST(1000,round(e.price*0.65/1000)*1000),e.maximum_capacity,'ALL_IN','SERVICE_ONLY',false,NULL
FROM public."ShoreExcursion" e JOIN cp_external x USING(supplier_id)
WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.price>=0 AND e.currency_code='VND' AND e.maximum_capacity>0
 AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" v WHERE v.entity_kind='PLAN_SHORE' AND v.entity_code=e.excursion_code AND v.source_kind='ESTIMATE')
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=e.supplier_id AND c.capability='SHORE_TOUR')
 AND NOT EXISTS(SELECT 1 FROM cp_offer o WHERE o.excursion_id=e.shore_excursion_id AND o.supplier_id=e.supplier_id)
 AND NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) WHERE o.excursion_id=e.shore_excursion_id AND k.supplier_id=e.supplier_id AND k.status='ACTIVE' AND o.retired_at IS NULL AND k.valid_to>=DATE '2026-12-08');
-- Additional route-specific alternatives from the stated scopes in V3/V58.
-- Oxalis (Phong Nha) has no matching canonical definition; do not map it to an unrelated port.
CREATE TEMP TABLE cp_tour_scope(supplier_name text,excursion_code text,PRIMARY KEY(supplier_name,excursion_code)) ON COMMIT DROP;
INSERT INTO cp_tour_scope VALUES
('Saigontourist Travel','MD-EX-001'),
('Saigontourist Travel','MD-EX-004'),
('Saigontourist Travel','MD-EX-007'),
('Saigontourist Travel','MD-EX-013'),
('Saigontourist Travel','MD-EX-016'),
('Saigontourist Travel','MD-EX-018'),
('Saigontourist Travel','MD-EX-021'),
('Saigontourist Travel','MD-EX-025'),
('Saigontourist Travel','MD-EX-027'),
('Toan Vinh Tours','MD-EX-001'),
('Toan Vinh Tours','MD-EX-007'),
('Toan Vinh Tours','MD-EX-010'),
('Toan Vinh Tours','MD-EX-020'),
('Maika Tours','MD-EX-001'),
('Maika Tours','MD-EX-007'),
('Maika Tours','MD-EX-010'),
('Maika Tours','MD-EX-016'),
('Maika Tours','MD-EX-018'),
('Maika Tours','MD-EX-021'),
('Origin Vietnam','MD-EX-001'),
('Origin Vietnam','MD-EX-007'),
('Origin Vietnam','MD-EX-010'),
('Origin Vietnam','MD-EX-016'),
('Origin Vietnam','MD-EX-018'),
('Origin Vietnam','MD-EX-020'),
('Go Today Travel','MD-EX-001'),
('Go Today Travel','MD-EX-004'),
('Go Today Travel','MD-EX-007'),
('Go Today Travel','MD-EX-010'),
('Go Today Travel','MD-EX-016'),
('Go Today Travel','MD-EX-020'),
('Dong DMC','MD-EX-001'),
('Dong DMC','MD-EX-007'),
('Dong DMC','MD-EX-010'),
('Dong DMC','MD-EX-016'),
('Dong DMC','MD-EX-020'),
('Dong DMC','MD-EX-021'),
('365Aplus Travel','MD-EX-001'),
('365Aplus Travel','MD-EX-007'),
('365Aplus Travel','MD-EX-010'),
('365Aplus Travel','MD-EX-015'),
('365Aplus Travel','MD-EX-020'),
('Cat Ba Ventures','MD-EX-004'),
('Cat Ba Ventures','MD-EX-005'),
('Cat Ba Ventures','MD-EX-006'),
('Cat Ba Beyond','MD-EX-004'),
('Cat Ba Beyond','MD-EX-006'),
('Quy Nhon Tourist','MD-EX-013'),
('Quy Nhon Tourist','MD-EX-014'),
('Cỏ Travel','MD-EX-013'),
('Cỏ Travel','MD-EX-014'),
('John’s Tours Phú Quốc','MD-EX-021'),
('John’s Tours Phú Quốc','MD-EX-022'),
('John’s Tours Phú Quốc','MD-EX-023'),
('Con Dao Explorer','MD-EX-025'),
('Con Dao Explorer','MD-EX-026'),
('Hue City Tour','MD-EX-010'),
('Hue City Tour','MD-EX-011'),
('Hue City Tour','MD-EX-012'),
('Vietnam OpenTour','MD-EX-001'),
('Vietnam OpenTour','MD-EX-004'),
('Vietnam OpenTour','MD-EX-006'),
('Vietnam Shore Excursions (vietnamshorex.com)','MD-EX-001'),
('Vietnam Shore Excursions (vietnamshorex.com)','MD-EX-007'),
('Vietnam Shore Excursions (vietnamshorex.com)','MD-EX-010'),
('Vietnam Shore Excursions (vietnamshorex.com)','MD-EX-016'),
('Vietnam Shore Excursions (vietnamshorex.com)','MD-EX-018'),
('Asian Trails','MD-EX-001'),
('Asian Trails','MD-EX-035'),
('Travelsmart Vacation','MD-EX-029'),
('Koh Samui Advisor Co., Ltd.','MD-EX-030'),
('Hong Kong Greeters','MD-EX-031'),
('Travel Factory Limited','MD-EX-033');
INSERT INTO cp_offer
SELECT 'ROUTE:'||x.supplier_id||':'||e.shore_excursion_id,x.supplier_id,'SHORT_TERM',NULL,NULL,e.shore_excursion_id,NULL,NULL,NULL,
 'PERSON_TRIP',GREATEST(1000,round(e.price*0.65/1000)*1000),e.maximum_capacity,'ALL_IN','SERVICE_ONLY',false,NULL
FROM cp_tour_scope v JOIN cp_external x ON lower(btrim(x.supplier_name))=lower(btrim(v.supplier_name))
JOIN public."ShoreExcursion" e ON e.excursion_code=v.excursion_code AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL
WHERE e.price>=0 AND e.currency_code='VND' AND e.maximum_capacity>0
 AND EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id)
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=x.supplier_id AND c.capability='SHORE_TOUR')
 AND NOT EXISTS(SELECT 1 FROM cp_offer o WHERE o.excursion_id=e.shore_excursion_id AND o.supplier_id=x.supplier_id)
 AND NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) WHERE o.excursion_id=e.shore_excursion_id AND k.supplier_id=x.supplier_id AND k.status='ACTIVE' AND o.retired_at IS NULL AND k.valid_to>=DATE '2026-12-08')
ON CONFLICT(ref) DO NOTHING;
-- Separate retail product lines by the actual service category.
INSERT INTO cp_offer
SELECT 'RETAIL:'||x.supplier_id||':'||r.resource_id,x.supplier_id,'SHORT_TERM',r.resource_id,NULL,NULL,NULL,NULL,NULL,
 'TRIP',500000,1,'DIRECT_NON_LABOR','MENU_ONLY',false,NULL
FROM cp_resource r CROSS JOIN cp_external x
WHERE r.kind='SERVICE' AND r.code IN ('OP-SVC-033','OP-SVC-034','OP-SVC-035','OP-SVC-036') AND upper(x.supplier_type)='RETAIL'
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=x.supplier_id AND c.capability='ONBOARD_SERVICE')
 AND NOT EXISTS(SELECT 1 FROM cp_offer o WHERE o.supplier_id=x.supplier_id AND o.service_id=r.resource_id AND o.mode IN ('MENU_ONLY','HYBRID') AND o.engagement='SHORT_TERM')
 AND NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) WHERE k.supplier_id=x.supplier_id AND k.status='ACTIVE' AND o.retired_at IS NULL AND o.service_id=r.resource_id AND o.fulfillment_mode IN ('MENU_ONLY','HYBRID') AND k.engagement_type='SHORT_TERM' AND k.valid_from<=DATE '2026-12-08' AND k.valid_to>=DATE '2026-12-08')
ON CONFLICT(ref) DO NOTHING;

-- 3. Gap-only synthetic partner by category. A real named business is never assigned
-- an unrelated service merely to satisfy coverage. These are independent academic actors.
CREATE TEMP TABLE cp_gap ON COMMIT DROP AS
SELECT r.* FROM cp_resource r WHERE NOT EXISTS(SELECT 1 FROM cp_offer o
 WHERE (r.kind='SERVICE' AND o.service_id=r.resource_id) OR (r.kind='ACTIVITY' AND o.activity_id=r.resource_id))
 AND NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
 JOIN public."Supplier" s USING(supplier_id) WHERE k.status='ACTIVE' AND o.retired_at IS NULL AND k.valid_to>=DATE '2026-12-08'
 AND s.status='ACTIVE' AND s.verification_status='VERIFIED' AND ((r.kind='SERVICE' AND o.service_id=r.resource_id) OR (r.kind='ACTIVITY' AND o.activity_id=r.resource_id)));
CREATE TEMP TABLE cp_gap_partner ON COMMIT DROP AS
SELECT DISTINCT category,kind,md5('CASMS-CAPSTONE:PARTNER:'||kind||':'||category)::uuid supplier_id,
 CASE category WHEN 'MD-DINING' THEN 'Hải Âu Culinary' WHEN 'MD-BEVERAGE' THEN 'Hải Âu Beverage'
 WHEN 'MD-HOUSEKEEPING' THEN 'An Hải Hospitality' WHEN 'MD-WELLNESS' THEN 'Lam Hải Wellness'
 WHEN 'MD-CONNECTIVITY' THEN 'Lam Hải Connect' WHEN 'MD-GUEST' THEN 'An Hải Guest Services'
 WHEN 'MD-FAMILY' THEN 'Hải Âu Family' WHEN 'MD-PHOTO' THEN 'Lam Hải Studio'
 WHEN 'MD-RETAIL' THEN 'An Hải Retail' WHEN 'ACTIVITY' THEN 'Hải Âu Entertainment'
 ELSE 'An Hải Service '||category END AS display_name
FROM cp_gap;
INSERT INTO public."Supplier"(supplier_id,supplier_name,supplier_type,contact_name,contact_email,status,verification_status,engagement_type,notes,created_at,updated_at)
SELECT supplier_id,display_name||' (CASMS)',CASE WHEN kind='ACTIVITY' THEN 'ENTERTAINMENT' ELSE 'CAPSTONE_SERVICE' END,
 'Điều phối đối tác CASMS','ops+'||lower(substr(replace(supplier_id::text,'-',''),1,12))||'@example.invalid',
 'INACTIVE','PENDING','SHORT_TERM','Đối tác hư cấu độc lập phục vụ đồ án CASMS; không đại diện pháp nhân có thật.',now(),now()
FROM cp_gap_partner ON CONFLICT(supplier_id) DO NOTHING;
INSERT INTO public."SupplierCapability"(supplier_id,capability)
SELECT supplier_id,CASE WHEN kind='ACTIVITY' THEN 'ONBOARD_ACTIVITY' ELSE 'ONBOARD_SERVICE' END FROM cp_gap_partner ON CONFLICT DO NOTHING;
INSERT INTO cp_external SELECT s.supplier_id,s.supplier_name,s.supplier_type FROM public."Supplier" s JOIN cp_gap_partner p USING(supplier_id)
WHERE NOT EXISTS(SELECT 1 FROM cp_external x WHERE x.supplier_id=s.supplier_id);
INSERT INTO cp_offer
SELECT CASE WHEN g.code IN ('MD-SVC-003','MD-SVC-029') THEN 'GAP:MENU:' ELSE 'GAP:' END||g.kind||':'||g.resource_id,p.supplier_id,'SHORT_TERM',
 CASE WHEN g.kind='SERVICE' THEN g.resource_id END,CASE WHEN g.kind='ACTIVITY' THEN g.resource_id END,NULL,NULL,NULL,NULL,
 CASE WHEN g.kind='ACTIVITY' THEN 'SESSION' WHEN g.category='MD-RETAIL' THEN 'TRIP' WHEN g.code IN ('MD-SVC-003','MD-SVC-029') THEN 'SESSION' ELSE COALESCE(NULLIF(g.sale_unit,''),'USE') END,
 CASE WHEN g.kind='ACTIVITY' THEN GREATEST(350000,round(g.price*g.capacity*0.45/1000)*1000)
 WHEN g.category='MD-RETAIL' OR g.code IN ('MD-SVC-003','MD-SVC-029') THEN 500000 WHEN g.price=0 THEN 15000 ELSE GREATEST(1000,round(g.price*0.60/1000)*1000) END,
 CASE WHEN g.kind='ACTIVITY' OR g.category='MD-RETAIL' OR g.code IN ('MD-SVC-003','MD-SVC-029') THEN 30 ELSE 400 END,
 CASE WHEN g.category='MD-RETAIL' OR g.code IN ('MD-SVC-003','MD-SVC-029') THEN 'DIRECT_NON_LABOR' ELSE 'ALL_IN' END,
 CASE WHEN g.category='MD-RETAIL' OR g.code IN ('MD-SVC-003','MD-SVC-029') THEN 'MENU_ONLY' ELSE 'SERVICE_ONLY' END,false,NULL
FROM cp_gap g JOIN cp_gap_partner p USING(category,kind);
-- A la carte dinner is distinct from a prepaid meal/set menu. Offer a menu-only
-- per-voyage scenario using the existing catering capability; never use a tour operator.
CREATE TEMP TABLE cp_dining ON COMMIT DROP AS
SELECT r.resource_id service_id,x.supplier_id,r.code
FROM cp_resource r CROSS JOIN cp_external x
WHERE r.kind='SERVICE' AND r.code IN ('MD-SVC-003','MD-SVC-029') AND upper(x.supplier_type)='CATERING'
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=x.supplier_id AND c.capability='ONBOARD_SERVICE');
INSERT INTO cp_offer
SELECT 'DINING:'||d.supplier_id||':'||d.service_id,d.supplier_id,'SHORT_TERM',d.service_id,NULL,NULL,NULL,NULL,NULL,
 'SESSION',500000,30,'DIRECT_NON_LABOR','MENU_ONLY',false,NULL
FROM cp_dining d ON CONFLICT(ref) DO NOTHING;
-- Every candidate with a known capability is fully classified, and qualified for the
-- CAPSTONE application only. Preserve rejected records and existing real verification.
CREATE TEMP TABLE cp_qualified ON COMMIT DROP AS
SELECT x.supplier_id,CASE WHEN EXISTS(SELECT 1 FROM cp_offer o WHERE o.supplier_id=x.supplier_id AND o.engagement='LONG_TERM')
 OR EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=x.supplier_id AND c.capability IN ('CREW_SUPPLY','HOUSEKEEPING_CREW'))
 THEN 'LONG_TERM' ELSE 'SHORT_TERM' END AS default_engagement
FROM cp_external x WHERE EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=x.supplier_id
 AND c.capability IN ('SHORE_TOUR','ONBOARD_SERVICE','ONBOARD_ACTIVITY','CREW_SUPPLY','HOUSEKEEPING_CREW','INSURANCE'));
UPDATE public."Supplier" s SET engagement_type=q.default_engagement,updated_at=now()
FROM cp_qualified q WHERE s.supplier_id=q.supplier_id AND s.engagement_type IS NULL;
UPDATE public."Supplier" s SET contact_name=CASE WHEN NULLIF(btrim(s.contact_name),'') IS NULL OR s.contact_name ~* '(chưa|chờ|unknown)' THEN 'Điều phối đối tác (CASMS)' ELSE s.contact_name END,
 contact_email=COALESCE(NULLIF(btrim(s.contact_email),''),'ops+'||substr(replace(s.supplier_id::text,'-',''),1,12)||'@example.invalid'),
 verification_status='VERIFIED',verified_by=x.actor_id,verified_at=now(),
 verification_notes='CAPSTONE: xác nhận hồ sơ sử dụng trong đồ án; không phải xác minh pháp nhân hoặc giấy phép thực tế.',
 status='ACTIVE',updated_at=now()
FROM cp_qualified q CROSS JOIN cp_settings x WHERE s.supplier_id=q.supplier_id AND s.verification_status='PENDING';
UPDATE public."Supplier" s SET status='ACTIVE',updated_at=now()
FROM cp_qualified q WHERE s.supplier_id=q.supplier_id AND s.verification_status='VERIFIED' AND s.status='INACTIVE';
UPDATE public."Supplier" s SET contact_name=CASE WHEN NULLIF(btrim(s.contact_name),'') IS NULL OR s.contact_name ~* '(chưa|chờ|unknown)' THEN 'Điều phối đối tác (CASMS)' ELSE s.contact_name END,
 contact_email=COALESCE(NULLIF(btrim(s.contact_email),''),'ops+'||substr(replace(s.supplier_id::text,'-',''),1,12)||'@example.invalid'),updated_at=now()
FROM cp_qualified q WHERE s.supplier_id=q.supplier_id AND (NULLIF(btrim(s.contact_email),'') IS NULL OR NULLIF(btrim(s.contact_name),'') IS NULL OR s.contact_name ~* '(chưa|chờ|unknown)');
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CAPSTONE_SUPPLIER',q.supplier_id::text,'ESTIMATE','CASMS academic scenario V60/V210','Phân loại và trạng thái chỉ dùng cho môi trường đồ án; không xác nhận cam kết thực tế.',x.starts FROM cp_qualified q CROSS JOIN cp_settings x ON CONFLICT DO NOTHING;
-- Backfill missing verification metadata for already verified seed records only;
-- preserve all existing human verification attribution and notes when present.
UPDATE public."Supplier" s SET verified_by=COALESCE(s.verified_by,x.actor_id),verified_at=COALESCE(s.verified_at,now()),
 verification_notes=COALESCE(NULLIF(btrim(s.verification_notes),''),'CAPSTONE: hoàn thiện hồ sơ tham chiếu nội bộ đồ án.'),updated_at=now()
FROM cp_qualified q CROSS JOIN cp_settings x WHERE s.supplier_id=q.supplier_id AND s.verification_status='VERIFIED'
 AND (s.verified_by IS NULL OR s.verified_at IS NULL OR NULLIF(btrim(s.verification_notes),'') IS NULL);
-- 4. Signed state is an internal scenario reference, not a fabricated third-party document.
INSERT INTO public."SupplierContract"(contract_id,supplier_id,contract_code,version,status,valid_from,valid_to,signed_on,document_ref,terms,created_by,engagement_type)
SELECT DISTINCT md5('CASMS-CAPSTONE:CONTRACT:'||o.supplier_id||':'||o.engagement)::uuid,o.supplier_id,
 'CP26-'||o.engagement,1,'ACTIVE',x.starts,x.ends,x.starts,
 'CASMS-CAPSTONE/INTERNAL-AGREEMENT/'||o.supplier_id||'/'||o.engagement,
 'Điều khoản nội bộ đồ án: VND; giá theo offering, số lượng theo hạn mức; xác nhận lịch trước phục vụ; thanh toán theo nghiệm thu trong hệ thống; không có nghĩa vụ thương mại ngoài đời.',x.actor_id,o.engagement
FROM cp_offer o CROSS JOIN cp_settings x ON CONFLICT(supplier_id,contract_code,version) DO NOTHING;
INSERT INTO public."SupplierContractOffering"(offering_id,contract_id,offering_code,service_id,activity_id,excursion_id,workforce_position,ship_id,area_id,unit,unit_cost,currency,max_quantity,terms,cost_component,fulfillment_mode,menu_goods_included_in_contract)
SELECT md5('CASMS-CAPSTONE:OFFER:'||o.ref)::uuid,md5('CASMS-CAPSTONE:CONTRACT:'||o.supplier_id||':'||o.engagement)::uuid,
 'CP26-'||substr(md5(o.ref),1,20),o.service_id,o.activity_id,o.excursion_id,o.workforce_position,o.ship_id,o.area_id,o.unit,o.unit_cost,'VND',o.quota,
 'Nguồn cung vận hành trong đồ án; tham chiếu '||o.ref||'; giá và hạn mức theo kịch bản nội bộ.',o.component,o.mode,o.goods_included
FROM cp_offer o ON CONFLICT(offering_id) DO NOTHING;
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM cp_offer z WHERE NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
 WHERE o.offering_id=md5('CASMS-CAPSTONE:OFFER:'||z.ref)::uuid AND k.supplier_id=z.supplier_id AND k.status='ACTIVE' AND o.retired_at IS NULL
 AND o.service_id IS NOT DISTINCT FROM z.service_id AND o.activity_id IS NOT DISTINCT FROM z.activity_id AND o.excursion_id IS NOT DISTINCT FROM z.excursion_id AND o.workforce_position IS NOT DISTINCT FROM z.workforce_position)) THEN
  RAISE EXCEPTION 'Capstone offering collision or missing active contract'; END IF;
END $$;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CAPSTONE_OFFER',md5('CASMS-CAPSTONE:OFFER:'||o.ref)::uuid::text,'ESTIMATE',o.ref,
 jsonb_build_object('origin','CAPSTONE_SCENARIO','operationalInApplication',true,'supplierId',o.supplier_id,'unit',o.unit,'unitCostVnd',o.unit_cost,'maxQuantity',o.quota,'engagement',o.engagement,'scope',CASE WHEN o.excursion_id IS NOT NULL THEN 'PORT_LINKED' WHEN o.workforce_position IS NOT NULL THEN 'TEAM_SCOPE' ELSE 'DOMESTIC' END)::text,x.starts
FROM cp_offer o CROSS JOIN cp_settings x ON CONFLICT DO NOTHING;
UPDATE public."Product" p SET status='ACTIVE',updated_at=now()
WHERE p.status='INACTIVE' AND p.currency_code='VND' AND p.unit_price>0 AND (EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.entity_kind='PLAN_CATALOG' AND e.entity_code='PRODUCT:'||p.product_code AND e.source_kind='ESTIMATE') OR EXISTS(SELECT 1 FROM public."SupplierMenuItem" i JOIN public."SupplierMenu" m USING(menu_id) JOIN cp_plan q ON q.offering_id=m.offering_id WHERE i.product_id=p.product_id AND m.status='ESTIMATE'));
-- 5. Active menus: copy the existing exact 5 reference menus and all their items to
-- the new active offerings; add a short-term version for per-voyage suppliers.
CREATE TEMP TABLE cp_menu ON COMMIT DROP AS
SELECT m.menu_id old_menu_id,md5('CASMS-CAPSTONE:MENU:'||o.ref||':'||m.menu_id)::uuid menu_id,
 md5('CASMS-CAPSTONE:OFFER:'||o.ref)::uuid offering_id,m.supplier_id,m.service_id,
 'CP26-'||substr(md5(o.ref||':'||m.menu_id),1,20) menu_code,m.menu_name
FROM public."SupplierMenu" m JOIN cp_offer o ON o.source_offering=m.offering_id
WHERE m.status='ESTIMATE' AND o.mode IN ('MENU_ONLY','HYBRID');
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,service_id,menu_code,menu_name,version,status,effective_from,effective_to,evidence)
SELECT m.menu_id,m.supplier_id,m.offering_id,m.service_id,m.menu_code,m.menu_name,1,'ACTIVE',x.starts,x.ends+1,
 'CAPSTONE: bản thực đơn vận hành mô phỏng từ giá và quy cách tham chiếu đã có.' FROM cp_menu m CROSS JOIN cp_settings x
ON CONFLICT(menu_id) DO NOTHING;
INSERT INTO public."SupplierMenuItem"(menu_item_id,menu_id,product_id,item_code,display_name,portion_description,unit_code,unit_cost_vnd,reference_sale_price_vnd,currency,tax_code,tax_included,enabled,evidence)
SELECT md5('CASMS-CAPSTONE:ITEM:'||m.menu_id||':'||i.menu_item_id)::uuid,m.menu_id,i.product_id,i.item_code,i.display_name,i.portion_description,i.unit_code,
 i.unit_cost_vnd,i.reference_sale_price_vnd,'VND',COALESCE(i.tax_code,'VAT_STANDARD'),i.tax_included,(i.enabled AND p.status='ACTIVE'),'CAPSTONE: sao chép giá tham chiếu và quy cách vào phương án vận hành đồ án.'
FROM cp_menu m JOIN public."SupplierMenuItem" i ON i.menu_id=m.old_menu_id JOIN public."Product" p ON p.product_id=i.product_id JOIN public."Service" sv ON sv.service_id=m.service_id WHERE sv.service_code<>'OP-SVC-033' OR p.product_type='SOUVENIR' OR p.product_code='MD-PROD-001' ON CONFLICT(menu_id,item_code) DO NOTHING;
-- Retail fallback menus only when the category truly sells products, not service reservations.
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,service_id,menu_code,menu_name,version,status,effective_from,effective_to,evidence)
SELECT md5('CASMS-CAPSTONE:RETAIL:'||o.ref)::uuid,o.supplier_id,md5('CASMS-CAPSTONE:OFFER:'||o.ref)::uuid,o.service_id,
 'CP26-RETAIL-'||substr(md5(o.ref),1,16),'Danh mục hàng tiện ích trên tàu',1,'ACTIVE',x.starts,x.ends+1,'CAPSTONE: thực đơn bán lẻ mô phỏng.'
FROM cp_offer o CROSS JOIN cp_settings x WHERE o.ref LIKE 'GAP:%' AND o.ref NOT LIKE 'GAP:MENU:%' AND o.mode='MENU_ONLY' ON CONFLICT(menu_id) DO NOTHING;
INSERT INTO public."SupplierMenuItem"(menu_item_id,menu_id,product_id,item_code,display_name,portion_description,unit_code,unit_cost_vnd,reference_sale_price_vnd,currency,tax_code,tax_included,enabled,evidence)
SELECT md5('CASMS-CAPSTONE:RETAIL-ITEM:'||m.menu_id||':'||p.product_id)::uuid,m.menu_id,p.product_id,p.product_code,p.product_name,
 'Một đơn vị theo tên và quy cách mặt hàng','ITEM',GREATEST(1,round(p.unit_price*0.6)),round(p.unit_price),'VND','VAT_STANDARD',false,true,'CAPSTONE: giá vốn 60% giá bán tham chiếu.'
FROM public."SupplierMenu" m CROSS JOIN public."Product" p WHERE m.menu_code LIKE 'CP26-RETAIL-%'
 AND p.product_code ~ '^OP-PROD-[0-9]{3}$' AND p.status='ACTIVE' AND p.currency_code='VND' AND p.unit_price>0
 AND EXISTS(SELECT 1 FROM public."Service" sv WHERE sv.service_id=m.service_id AND CASE sv.service_code WHEN 'OP-SVC-033' THEN p.product_type='SOUVENIR' WHEN 'OP-SVC-034' THEN p.product_type IN ('TRAVEL','ACCESSORY') WHEN 'OP-SVC-035' THEN p.product_type='BEACH' WHEN 'OP-SVC-036' THEN p.product_type='PERSONAL_CARE' ELSE p.product_type IN ('SOUVENIR','TRAVEL','ACCESSORY','BEACH','PERSONAL_CARE') END)
ON CONFLICT(menu_id,item_code) DO NOTHING;
-- Separate a la carte product master; realistic illustrative food prices in VND.
CREATE TEMP TABLE cp_dish(code text PRIMARY KEY,name text,portion text,price numeric,cost numeric) ON COMMIT DROP;
INSERT INTO cp_dish VALUES
('SALAD','Salad rau củ sốt chanh','Đĩa 180 g',95000,42000),
('SOUP','Súp bí đỏ','Bát 250 ml',85000,38000),
('SPRINGROLL','Chả giò hải sản','4 cuốn / phần',120000,65000),
('CHICKEN','Gà nướng sả','Phần 220 g kèm rau',185000,95000),
('FISH','Cá biển áp chảo','Phần 200 g kèm rau',240000,135000),
('SHRIMP','Tôm nướng bơ tỏi','Phần 180 g',285000,165000),
('BEEF','Bò sốt tiêu đen','Phần 200 g kèm khoai',295000,165000),
('TOFU','Đậu hũ sốt nấm','Phần 220 g',145000,70000),
('RICE','Cơm chiên hải sản','Phần 300 g',165000,85000),
('NOODLE','Mì xào rau củ','Phần 300 g',140000,65000),
('FRUIT','Trái cây theo mùa','Đĩa 200 g',85000,38000),
('FLAN','Bánh flan caramel','Phần 100 g',65000,28000);
INSERT INTO public."Product"(product_id,product_code,product_name,description,product_type,unit_price,currency_code,status,created_at,updated_at)
SELECT md5('CASMS-CAPSTONE:DISH:'||code)::uuid,'CP26-FOOD-'||code,name,'Món ăn phục vụ gọi món trong kịch bản CASMS; '||portion||'.','FOOD',price,'VND','ACTIVE',now(),now()
FROM cp_dish ON CONFLICT(product_code) DO NOTHING;
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,service_id,menu_code,menu_name,version,status,effective_from,effective_to,evidence)
SELECT md5('CASMS-CAPSTONE:DINING-MENU:'||o.ref)::uuid,o.supplier_id,md5('CASMS-CAPSTONE:OFFER:'||o.ref)::uuid,o.service_id,
 'CP26-DINNER-'||substr(md5(o.ref),1,16),'Thực đơn bữa tối gọi món',1,'ACTIVE',x.starts,x.ends+1,
 'CAPSTONE: thực đơn gọi món, giá từng món; không phải menu công bố của đối tác.'
FROM cp_offer o CROSS JOIN cp_settings x WHERE (o.ref LIKE 'DINING:%' OR o.ref LIKE 'GAP:MENU:%') ON CONFLICT(menu_id) DO NOTHING;
INSERT INTO public."SupplierMenuItem"(menu_item_id,menu_id,product_id,item_code,display_name,portion_description,unit_code,unit_cost_vnd,reference_sale_price_vnd,currency,tax_code,tax_included,enabled,evidence)
SELECT md5('CASMS-CAPSTONE:DINING-ITEM:'||m.menu_id||':'||d.code)::uuid,m.menu_id,p.product_id,'CP26-'||d.code,d.name,d.portion,'ITEM',d.cost,d.price,'VND','VAT_STANDARD',false,true,
 'CAPSTONE: giá vốn và giá bán từng món, không gồm phí setup hợp đồng.'
FROM public."SupplierMenu" m CROSS JOIN cp_dish d JOIN public."Product" p ON p.product_code='CP26-FOOD-'||d.code
WHERE m.menu_code LIKE 'CP26-DINNER-%' ON CONFLICT(menu_id,item_code) DO NOTHING;
-- 6. Workforce: active copies of scenario teams, distinct fictional roster per team.
CREATE TEMP TABLE cp_team ON COMMIT DROP AS
SELECT t.*,md5('CASMS-CAPSTONE:TEAM:'||t.team_id)::uuid new_team_id,
 md5('CASMS-CAPSTONE:OFFER:'||o.ref)::uuid new_offering_id
FROM public."SupplierWorkforceTeam" t JOIN cp_offer o ON o.source_offering=t.offering_id
WHERE t.status='ESTIMATE' AND o.workforce_position IS NOT NULL AND o.ref LIKE 'PLAN:%';
INSERT INTO public."SupplierWorkforceTeam"(team_id,supplier_id,team_code,team_name,team_type,offering_id,ship_type_id,ship_id,traffic_scope,min_passengers,max_passengers,max_cabins,min_trip_days,max_trip_days,planned_headcount,role_counts,pricing_unit,reference_unit_cost_vnd,cost_component,status,evidence,source_url)
SELECT new_team_id,supplier_id,'CP26-'||substr(md5(team_id::text),1,20),left(team_name||' (CASMS)',180),team_type,new_offering_id,ship_type_id,ship_id,traffic_scope,min_passengers,max_passengers,max_cabins,min_trip_days,max_trip_days,planned_headcount,role_counts,pricing_unit,reference_unit_cost_vnd,cost_component,'ACTIVE','CAPSTONE: đội nhân sự hư cấu, không phải roster người thật hoặc chứng nhận an toàn.',source_url
FROM cp_team ON CONFLICT(team_id) DO NOTHING;
CREATE TEMP TABLE cp_member ON COMMIT DROP AS
SELECT t.new_team_id,t.supplier_id,r.key position_code,g.n,t.team_type,
 md5('CASMS-CAPSTONE:MEMBER:'||t.new_team_id||':'||r.key||':'||g.n)::uuid member_id,
 row_number() OVER(ORDER BY t.new_team_id,r.key,g.n) seq
FROM cp_team t CROSS JOIN LATERAL jsonb_each_text(t.role_counts) r CROSS JOIN LATERAL generate_series(1,r.value::int) g(n);
INSERT INTO public."SupplierWorkforceMember"(member_id,supplier_id,member_code,full_name,position_code,credential_type,credential_reference,credential_valid_until,status,revision)
SELECT member_id,supplier_id,'CP26-'||substr(md5(member_id::text),1,20),
 (ARRAY['Nguyễn','Trần','Lê','Phạm','Hoàng','Vũ','Đặng','Bùi','Đỗ','Phan'])[(1+(seq%10))::int]||' '||
 (ARRAY['Minh','Thanh','Quang','Gia','Hoài','Anh','Đức','Khánh','Hải','Thu'])[(1+((seq/10)%10))::int]||' '||
 (ARRAY['An','Bình','Nam','Linh','Huy','Phúc','Vy','Hà','Sơn','Tâm'])[(1+((seq/100)%10))::int],position_code,
 CASE WHEN team_type='SHIP_CREW' THEN 'CAPSTONE_'||position_code END,
 CASE WHEN team_type='SHIP_CREW' THEN 'CASMS-CAPSTONE/INTERNAL-TRAINING/'||member_id END,
 CASE WHEN team_type='SHIP_CREW' THEN x.ends END,'ACTIVE',1
FROM cp_member CROSS JOIN cp_settings x ON CONFLICT(member_id) DO NOTHING;
INSERT INTO public."SupplierWorkforceTeamMember"(team_id,member_id)
SELECT new_team_id,member_id FROM cp_member ON CONFLICT DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CAPSTONE_TEAM',new_team_id::text,'ESTIMATE',team_id::text,'Đội ngũ và tham chiếu đào tạo hư cấu phục vụ chức năng đồ án; không phải giấy phép hàng hải.',x.starts FROM cp_team CROSS JOIN cp_settings x ON CONFLICT DO NOTHING;
-- Apply the existing S/M/L scenario bands to actual existing ships <= 400 persons.
-- No ship status change, no fake ship registration, no revision overwrite.
INSERT INTO public."ShipWorkforceRequirement"(requirement_id,requirement_code,revision,ship_id,traffic_scope,max_service_passengers,min_crew,min_housekeeping,minimum_role_counts,credential_requirements,evidence,effective_from,effective_to,status,approved_by,approved_at)
SELECT md5('CASMS-CAPSTONE:REQ:'||sh.ship_id)::uuid,'CP26-REQ-'||substr(md5(sh.ship_id::text),1,20),1,sh.ship_id,'DOMESTIC',r.max_service_passengers,r.min_crew,r.min_housekeeping,r.minimum_role_counts,
 '{"CAPTAIN":"CAPSTONE_CAPTAIN"}'::jsonb,'CAPSTONE: định mức mô phỏng theo sức chứa; không phải định biên an toàn được cơ quan hàng hải phê duyệt.',x.starts,x.ends+1,'APPROVED',x.actor_id,now()
FROM public."Ship" sh CROSS JOIN cp_settings x JOIN LATERAL(SELECT * FROM public."ShipWorkforceRequirement" r
 WHERE r.requirement_code IN ('PRD26-REQ-S','PRD26-REQ-M','PRD26-REQ-L') AND r.max_service_passengers>=sh.total_capacity
 ORDER BY r.max_service_passengers,r.revision DESC LIMIT 1) r ON true
WHERE sh.archived_at IS NULL AND sh.status IN ('READY','IN_SERVICE') AND NOT EXISTS(SELECT 1 FROM public."ShipWorkforceRequirement" a
 WHERE a.status='APPROVED' AND (a.ship_id=sh.ship_id OR (a.ship_id IS NULL AND a.ship_type_id=sh.ship_type_id))
 AND a.traffic_scope IN ('DOMESTIC','ALL') AND a.effective_from<=x.ends AND (a.effective_to IS NULL OR a.effective_to>x.starts))
ON CONFLICT(requirement_code,revision) DO NOTHING;
-- 7. Insurance master data (reference schema supports ESTIMATE/RETIRED only).
-- Actual selections are created per cruise through Finance, not by creating fake passenger policies.
INSERT INTO public."InsuranceReferencePlan"(plan_code,supplier_id,name_vi,name_en,scope,risk_level,premium_per_person_day_vnd,target_sum_insured_vnd,effective_from,effective_to,coverage_note,status)
SELECT 'CP26-INS-'||substr(md5(q.supplier_id::text),1,16)||'-'||v.risk,q.supplier_id,
 'Bảo hiểm du lịch nội địa - '||v.label,'Domestic travel cover - '||v.risk,'DOMESTIC',v.risk,v.premium,v.insured,x.starts,x.ends,
 'CAPSTONE: phí/người/ngày và quyền lợi giả định phục vụ đồ án; áp dụng toàn chuyến, điều khoản do Finance thiết lập khi chọn.', 'ESTIMATE'
FROM cp_qualified q CROSS JOIN cp_settings x CROSS JOIN (VALUES ('LOW','cơ bản',15000,100000000),('MEDIUM','mở rộng',30000,200000000),('HIGH','nâng cao',50000,300000000)) v(risk,label,premium,insured)
WHERE EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=q.supplier_id AND c.capability='INSURANCE') ON CONFLICT(plan_code) DO NOTHING;
-- 8. Activate complete shore DEFINITIONS, never change occurrence lifecycle to OPEN.
UPDATE public."ShoreExcursion" e SET definition_status='ACTIVE',updated_at=now()
WHERE e.definition_status='DRAFT' AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL
 AND e.estimated_duration_minutes>0 AND e.minimum_participants>0 AND e.maximum_capacity>=e.minimum_participants
 AND e.required_staff_count>0 AND e.price>=0 AND e.currency_code='VND' AND NULLIF(btrim(e.meeting_point),'') IS NOT NULL
 AND e.port_id IS NOT NULL AND e.destination_id IS NOT NULL
 AND EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id)
 AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" p WHERE p.entity_kind='PLAN_SHORE' AND p.entity_code=e.excursion_code AND p.source_kind='ESTIMATE')
 AND EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" s USING(supplier_id)
 WHERE o.excursion_id=e.shore_excursion_id AND s.supplier_id=e.supplier_id AND k.status='ACTIVE' AND o.retired_at IS NULL AND s.status='ACTIVE' AND s.verification_status='VERIFIED')
 AND NOT EXISTS(SELECT 1 FROM public."CruiseSupplyAssignment" a WHERE a.excursion_id=e.shore_excursion_id);
-- Hard assertions only for inserted capstone entities; report remaining ship-/trip-specific gaps separately.
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM cp_qualified q JOIN public."Supplier" s USING(supplier_id) WHERE s.engagement_type IS NULL OR s.status<>'ACTIVE' OR s.verification_status<>'VERIFIED') THEN RAISE EXCEPTION 'Capstone supplier qualification incomplete'; END IF;
 IF EXISTS(SELECT 1 FROM cp_team t JOIN public."SupplierWorkforceTeam" a ON a.team_id=t.new_team_id WHERE a.planned_headcount<>(SELECT count(*) FROM public."SupplierWorkforceTeamMember" m JOIN public."SupplierWorkforceMember" u USING(member_id) WHERE m.team_id=a.team_id AND u.supplier_id=a.supplier_id AND u.status='ACTIVE')) THEN RAISE EXCEPTION 'Capstone roster incomplete'; END IF;
END $$;
SELECT 'capstone_qualified_suppliers' metric,count(*) value FROM cp_qualified
UNION ALL SELECT 'capstone_scenario_offerings',count(*) FROM cp_offer
UNION ALL SELECT 'capstone_scenario_teams',count(*) FROM cp_team
UNION ALL SELECT 'capstone_scenario_roster',count(*) FROM cp_member;

-- 9. Commercial menu completion. Product lines are the product scope of the
-- existing offering. Do not create a second independent product price/contract.
-- For selected external workshop activities, seed a genuine activity-context menu.
CREATE TEMP TABLE cp_activity_product(code text PRIMARY KEY,product_code text NOT NULL,name text NOT NULL,portion text NOT NULL,sale numeric NOT NULL,cost numeric NOT NULL) ON COMMIT DROP;
INSERT INTO cp_activity_product VALUES
('MD-ACT-005','CP26-KIT-COOK','Bộ nguyên liệu thực hành bổ sung','Một bộ nguyên liệu cho một khách',95000,55000),
('MD-ACT-012','CP26-KIT-ORIGAMI','Bộ giấy gấp nghệ thuật','Một bộ 30 tờ giấy màu',45000,22000),
('MD-ACT-013','CP26-KIT-PAINT','Bộ màu và giấy vẽ bổ sung','Một bộ màu và 5 tờ giấy',95000,50000),
('MD-ACT-016','CP26-KIT-CRAFT','Bộ vật liệu thủ công lưu niệm','Một bộ vật liệu làm sản phẩm',85000,45000),
('OP-ACT-001','CP26-KIT-COFFEE','Cà phê rang xay mang về','Gói 200 g',150000,85000),
('OP-ACT-011','CP26-KIT-POSTCARD','Bộ thiệp biển lưu niệm','Bộ 5 thiệp và phong bì',65000,32000),
('OP-ACT-013','CP26-KIT-SANDART','Bộ tranh cát bổ sung','Một bộ khung và cát màu',90000,48000);
INSERT INTO public."Product"(product_id,product_code,product_name,description,product_type,unit_price,currency_code,status,created_at,updated_at)
SELECT md5('CASMS-CAPSTONE:ACT-PRODUCT:'||product_code)::uuid,product_code,name,'Sản phẩm mua thêm tại hoạt động; '||portion||'.','CAPSTONE_KIT',sale,'VND','ACTIVE',now(),now()
FROM cp_activity_product ON CONFLICT(product_code) DO NOTHING;
-- Copy eligible CAPSTONE activity offers to a new HYBRID option; never mutate an
-- existing commercial assignment's offering. No invented service schedule for activities.
CREATE TEMP TABLE cp_activity_menu_offer ON COMMIT DROP AS
SELECT DISTINCT ON (k.supplier_id,a.onboard_activity_id) k.supplier_id,k.contract_id,a.onboard_activity_id AS activity_id,
 a.activity_code,o.offering_id AS source_offering,md5('CASMS-CAPSTONE:ACT-MENU-OFFER:'||o.offering_id)::uuid AS new_offering_id,
 o.ship_id,o.area_id,o.unit,o.unit_cost,o.max_quantity,o.cost_component,v.product_code,v.name,v.portion,v.sale,v.cost
FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
JOIN public."OnboardActivity" a ON a.onboard_activity_id=o.activity_id JOIN cp_activity_product v ON v.code=a.activity_code
JOIN public."Supplier" s ON s.supplier_id=k.supplier_id CROSS JOIN cp_settings x
WHERE o.retired_at IS NULL AND k.contract_code LIKE 'CP26-%' AND k.status='ACTIVE' AND k.valid_from<=x.starts AND k.valid_to>=x.ends
 AND o.fulfillment_mode='SERVICE_ONLY' AND o.currency='VND' AND a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL
 AND NOT (COALESCE(a.internal_guidance_allowed,false) AND a.price=0) AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='ONBOARD_ACTIVITY')
ORDER BY k.supplier_id,a.onboard_activity_id,o.offering_id;
INSERT INTO public."SupplierContractOffering"(offering_id,contract_id,offering_code,activity_id,ship_id,area_id,unit,unit_cost,currency,max_quantity,terms,cost_component,fulfillment_mode,menu_goods_included_in_contract)
SELECT new_offering_id,contract_id,'CP26-ACTMENU-'||substr(md5(new_offering_id::text),1,20),activity_id,ship_id,area_id,unit,unit_cost,'VND',max_quantity,
 'CAPSTONE: hoạt động có lựa chọn mua thêm sản phẩm; phí hoạt động không bao gồm sản phẩm mua thêm.',cost_component,'HYBRID',false
FROM cp_activity_menu_offer ON CONFLICT(offering_id) DO NOTHING;
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,activity_id,menu_code,menu_name,version,status,effective_from,effective_to,evidence)
SELECT md5('CASMS-CAPSTONE:ACT-MENU:'||v.new_offering_id)::uuid,v.supplier_id,v.new_offering_id,v.activity_id,
 'CP26-ACTMENU-'||substr(md5(v.new_offering_id::text),1,20),left('Danh mục mua thêm - '||a.activity_name,200),1,'ACTIVE',x.starts,x.ends+1,'CAPSTONE: sản phẩm mua thêm cho đúng hoạt động, không phải phí tham dự.'
FROM cp_activity_menu_offer v JOIN public."OnboardActivity" a ON a.onboard_activity_id=v.activity_id CROSS JOIN cp_settings x ON CONFLICT(menu_id) DO NOTHING;
INSERT INTO public."SupplierMenuItem"(menu_item_id,menu_id,product_id,item_code,display_name,portion_description,unit_code,unit_cost_vnd,reference_sale_price_vnd,currency,tax_code,tax_included,enabled,evidence)
SELECT md5('CASMS-CAPSTONE:ACT-MENU-ITEM:'||m.menu_id||':'||v.product_code)::uuid,m.menu_id,p.product_id,v.product_code,v.name,v.portion,'ITEM',v.cost,v.sale,'VND','VAT_STANDARD',false,true,'CAPSTONE: hàng mua thêm tại hoạt động.'
FROM cp_activity_menu_offer v JOIN public."SupplierMenu" m ON m.menu_id=md5('CASMS-CAPSTONE:ACT-MENU:'||v.new_offering_id)::uuid JOIN public."Product" p ON p.product_code=v.product_code
ON CONFLICT(menu_id,item_code) DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CAPSTONE_OFFER',new_offering_id::text,'ESTIMATE',source_offering::text,jsonb_build_object('origin','CAPSTONE_SCENARIO','scope','DOMESTIC','operationalInApplication',true,'menuContext','ACTIVITY')::text,x.starts
FROM cp_activity_menu_offer CROSS JOIN cp_settings x ON CONFLICT DO NOTHING;
-- Complete product menus for active CAPSTONE service MENU_ONLY/HYBRID offerings
-- that have no active menu, using category-compatible products only.
CREATE TEMP TABLE cp_menu_gap ON COMMIT DROP AS
SELECT o.offering_id,k.supplier_id,o.service_id,sv.service_code,sv.service_name,sc.category_code,GREATEST(k.valid_from,x.starts) AS menu_from,LEAST(k.valid_to,x.ends)+1 AS menu_to,
 md5('CASMS-CAPSTONE:MENU-GAP-V2:'||o.offering_id)::uuid menu_id
FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
JOIN public."Service" sv USING(service_id) JOIN public."ServiceCategory" sc USING(service_category_id)
JOIN public."Supplier" s ON s.supplier_id=k.supplier_id CROSS JOIN cp_settings x
WHERE k.status='ACTIVE' AND k.valid_from<=x.ends AND k.valid_to>=x.starts
 AND EXISTS(SELECT 1 FROM cp_qualified q WHERE q.supplier_id=k.supplier_id)
 AND o.retired_at IS NULL AND o.fulfillment_mode IN ('MENU_ONLY','HYBRID') AND sv.status='ACTIVE' AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='ONBOARD_SERVICE')
 AND sc.category_code IN ('MD-DINING','MD-BEVERAGE','MD-RETAIL','MD-PHOTO')
 AND NOT EXISTS(SELECT 1 FROM public."SupplierMenu" m WHERE m.offering_id=o.offering_id AND m.status='ACTIVE' AND m.supplier_id=k.supplier_id AND m.service_id=o.service_id AND EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=m.menu_id AND i.enabled));
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,service_id,menu_code,menu_name,version,status,effective_from,effective_to,evidence)
SELECT menu_id,supplier_id,offering_id,service_id,'CP26-MENU2-'||substr(md5(offering_id::text),1,20),left('Danh mục - '||service_name,200),1,'ACTIVE',menu_from,menu_to,'CAPSTONE: danh mục sản phẩm theo phạm vi cung ứng.'
FROM cp_menu_gap CROSS JOIN cp_settings x ON CONFLICT(menu_id) DO NOTHING;
INSERT INTO public."SupplierMenuItem"(menu_item_id,menu_id,product_id,item_code,display_name,portion_description,unit_code,unit_cost_vnd,reference_sale_price_vnd,currency,tax_code,tax_included,enabled,evidence)
SELECT md5('CASMS-CAPSTONE:MENU-GAP-ITEM:'||m.menu_id||':'||p.product_id)::uuid,m.menu_id,p.product_id,p.product_code,p.product_name,
 left(COALESCE(NULLIF(btrim(p.description),''),'Một đơn vị theo tên và quy cách sản phẩm'),250),'ITEM',GREATEST(1,round(p.unit_price*0.6)),round(p.unit_price),'VND','VAT_STANDARD',false,true,'CAPSTONE: đơn giá vốn theo tỷ lệ 60% giá tham chiếu.'
FROM cp_menu_gap m CROSS JOIN public."Product" p
WHERE p.status='ACTIVE' AND p.currency_code='VND' AND p.unit_price>0 AND (
 (m.category_code='MD-DINING' AND p.product_code LIKE 'CP26-FOOD-%')
 OR (m.category_code='MD-BEVERAGE' AND p.product_code ~ '^OP-PROD-(00[1-9]|01[0-9]|020)$')
 OR (m.category_code='MD-PHOTO' AND p.product_type IN ('PHOTO','PHOTO_PRODUCT','PHOTOGRAPHY') AND p.product_code LIKE 'OP-PROD-%')
 OR (m.category_code='MD-RETAIL' AND (p.product_code ~ '^OP-PROD-[0-9]{3}$' OR p.product_code='MD-PROD-001') AND CASE m.service_code WHEN 'OP-SVC-033' THEN p.product_type='SOUVENIR' OR p.product_code='MD-PROD-001' WHEN 'OP-SVC-034' THEN p.product_type IN ('TRAVEL','ACCESSORY') WHEN 'OP-SVC-035' THEN p.product_type='BEACH' WHEN 'OP-SVC-036' THEN p.product_type='PERSONAL_CARE' ELSE p.product_type IN ('SOUVENIR','TRAVEL','ACCESSORY','BEACH','PERSONAL_CARE') END))
ON CONFLICT(menu_id,item_code) DO NOTHING;
-- Service/activity menu entries reuse program offerings. No new TourPackage, no
-- duplicate sale-price authority. SERVICE_ONLY = program list; HYBRID = program + product;
-- MENU_ONLY = product rows only (no charge for the anchor as a standalone service).
CREATE TEMP TABLE cp_program_menu ON COMMIT DROP AS
SELECT DISTINCT ON(k.contract_id,CASE WHEN o.service_id IS NOT NULL THEN 'SERVICE' ELSE 'ACTIVITY' END)
 k.contract_id,k.supplier_id,o.offering_id,o.service_id,o.activity_id,GREATEST(k.valid_from,x.starts) AS menu_from,LEAST(k.valid_to,x.ends)+1 AS menu_to,
 CASE WHEN o.service_id IS NOT NULL THEN 'SERVICE' ELSE 'ACTIVITY' END kind,
 md5('CASMS-CAPSTONE:PROGRAM-MENU:'||k.contract_id||':'||CASE WHEN o.service_id IS NOT NULL THEN 'SERVICE' ELSE 'ACTIVITY' END)::uuid menu_id
FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" s ON s.supplier_id=k.supplier_id CROSS JOIN cp_settings x
WHERE o.retired_at IS NULL AND k.status='ACTIVE' AND k.valid_from<=x.ends AND k.valid_to>=x.starts
 AND EXISTS(SELECT 1 FROM cp_qualified q WHERE q.supplier_id=k.supplier_id)
 AND s.status='ACTIVE' AND s.verification_status='VERIFIED' AND o.fulfillment_mode='SERVICE_ONLY' AND (o.service_id IS NOT NULL OR o.activity_id IS NOT NULL)
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability=CASE WHEN o.service_id IS NOT NULL THEN 'ONBOARD_SERVICE' ELSE 'ONBOARD_ACTIVITY' END)
ORDER BY k.contract_id,CASE WHEN o.service_id IS NOT NULL THEN 'SERVICE' ELSE 'ACTIVITY' END,o.offering_id;
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,service_id,activity_id,menu_code,menu_name,version,status,effective_from,effective_to,evidence)
SELECT menu_id,supplier_id,offering_id,service_id,activity_id,'CP26-PROGRAM-'||substr(md5(menu_id::text),1,20),CASE kind WHEN 'SERVICE' THEN 'Danh mục dịch vụ theo hợp đồng' ELSE 'Danh mục hoạt động theo hợp đồng' END,
 1,'ACTIVE',menu_from,menu_to,'CAPSTONE: các lựa chọn dịch vụ/hoạt động; giá bán lấy từ danh mục và cấu hình chuyến hiện có.'
FROM cp_program_menu CROSS JOIN cp_settings x ON CONFLICT(menu_id) DO NOTHING;
INSERT INTO public."SupplierMenuProgramItem"(menu_id,offering_id,sort_order)
SELECT m.menu_id,o.offering_id,(row_number() OVER(PARTITION BY m.menu_id ORDER BY o.offering_code,o.offering_id))::int
FROM cp_program_menu m JOIN public."SupplierContractOffering" o ON o.contract_id=m.contract_id
WHERE o.retired_at IS NULL AND o.fulfillment_mode='SERVICE_ONLY' AND CASE m.kind WHEN 'SERVICE' THEN o.service_id IS NOT NULL ELSE o.activity_id IS NOT NULL END
ON CONFLICT(menu_id,offering_id) DO NOTHING;
INSERT INTO public."SupplierMenuProgramItem"(menu_id,offering_id,sort_order)
SELECT m.menu_id,o.offering_id,0 FROM public."SupplierMenu" m JOIN public."SupplierContractOffering" o USING(offering_id) JOIN public."SupplierContract" k USING(contract_id)
WHERE m.status='ACTIVE' AND m.menu_code LIKE 'CP26-%' AND o.retired_at IS NULL AND o.fulfillment_mode='HYBRID' AND k.supplier_id=m.supplier_id
 AND o.service_id IS NOT DISTINCT FROM m.service_id AND o.activity_id IS NOT DISTINCT FROM m.activity_id
ON CONFLICT(menu_id,offering_id) DO NOTHING;
-- Menu readiness cannot be achieved by an empty header. Retire generated empty
-- product-only menus, retaining history; audit will expose missing product mappings.
UPDATE public."SupplierMenu" m SET status='RETIRED' WHERE m.menu_code LIKE 'CP26-%' AND m.status='ACTIVE'
 AND NOT EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=m.menu_id AND i.enabled)
 AND NOT EXISTS(SELECT 1 FROM public."SupplierMenuProgramItem" i WHERE i.menu_id=m.menu_id);
-- New selection integrity assertions. Do not rewrite snapshots, financial history,
-- or confirmed assignments. Retired invalid references must never be offered again by BE.
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM public."SupplierMenu" m JOIN public."SupplierContractOffering" o USING(offering_id) JOIN public."SupplierContract" k USING(contract_id)
 WHERE m.status='ACTIVE' AND m.menu_code LIKE 'CP26-%' AND (o.retired_at IS NOT NULL OR k.supplier_id<>m.supplier_id OR o.service_id IS DISTINCT FROM m.service_id OR o.activity_id IS DISTINCT FROM m.activity_id)) THEN RAISE EXCEPTION 'Capstone menu context mismatch'; END IF;
 IF EXISTS(SELECT 1 FROM public."SupplierMenuProgramItem" i JOIN public."SupplierMenu" m USING(menu_id) JOIN public."SupplierContractOffering" anchor ON anchor.offering_id=m.offering_id
 JOIN public."SupplierContractOffering" o ON o.offering_id=i.offering_id JOIN public."SupplierContract" k ON k.contract_id=o.contract_id
 WHERE m.status='ACTIVE' AND (o.retired_at IS NOT NULL OR o.contract_id<>anchor.contract_id OR k.supplier_id<>m.supplier_id OR o.fulfillment_mode='MENU_ONLY' OR (o.service_id IS NULL AND o.activity_id IS NULL))) THEN RAISE EXCEPTION 'Invalid program-menu item'; END IF;
 IF EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN cp_wrong365 s USING(supplier_id)
 WHERE o.retired_at IS NULL AND (o.service_id IS NOT NULL OR o.activity_id IS NOT NULL OR o.workforce_position IS NOT NULL)) THEN RAISE EXCEPTION '365Aplus invalid offer still selectable'; END IF;
END $$;
SELECT entity_kind,action,count(*) FROM cp_cleanup_log GROUP BY entity_kind,action ORDER BY entity_kind,action;
SELECT 'capstone_active_product_menu' metric,count(DISTINCT m.menu_id) value FROM public."SupplierMenu" m JOIN public."SupplierMenuItem" i USING(menu_id) WHERE m.status='ACTIVE' AND m.menu_code LIKE 'CP26-%' AND i.enabled
UNION ALL SELECT 'capstone_active_program_menu',count(DISTINCT m.menu_id) FROM public."SupplierMenu" m JOIN public."SupplierMenuProgramItem" i USING(menu_id) WHERE m.status='ACTIVE' AND m.menu_code LIKE 'CP26-%'
UNION ALL SELECT 'capstone_activity_product_menu',count(DISTINCT m.menu_id) FROM public."SupplierMenu" m JOIN public."SupplierMenuItem" i USING(menu_id) WHERE m.status='ACTIVE' AND m.activity_id IS NOT NULL AND m.menu_code LIKE 'CP26-%' AND i.enabled;
