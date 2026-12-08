-- Read-only audit for the revised V60/V210 (or V61/V211 if the old seed was applied).
BEGIN TRANSACTION READ ONLY;
SELECT version,description,checksum,success FROM public.flyway_schema_history ORDER BY installed_rank DESC LIMIT 12;
-- 1. Profile/readiness counts by capability. Scope-specific eligibility is checked by BE.
WITH suppliers AS (
 SELECT s.supplier_id,s.supplier_name,s.supplier_type,s.engagement_type,s.status,s.verification_status,c.capability
 FROM public."Supplier" s LEFT JOIN public."SupplierCapability" c ON c.supplier_id=s.supplier_id AND c.capability NOT IN ('INTERNAL_SHIP','UNCLASSIFIED')
 WHERE COALESCE(s.supplier_type,'') NOT IN ('INTERNAL_FLEET','INTERNAL_SHIP','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY')
 AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
), eligible AS (
 SELECT o.*,k.supplier_id FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
 WHERE o.retired_at IS NULL AND k.status='ACTIVE' AND CURRENT_DATE BETWEEN k.valid_from AND k.valid_to AND o.currency='VND'
), summary AS (
 SELECT s.*,
 (SELECT count(*) FROM eligible o WHERE o.supplier_id=s.supplier_id AND CASE s.capability WHEN 'ONBOARD_SERVICE' THEN o.service_id IS NOT NULL WHEN 'ONBOARD_ACTIVITY' THEN o.activity_id IS NOT NULL WHEN 'SHORE_TOUR' THEN o.excursion_id IS NOT NULL WHEN 'CREW_SUPPLY' THEN o.workforce_position IS NOT NULL AND upper(o.workforce_position) NOT IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') WHEN 'HOUSEKEEPING_CREW' THEN upper(o.workforce_position) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') ELSE false END) AS active_offerings,
 (SELECT count(*) FROM public."SupplierMenu" m JOIN eligible o ON o.offering_id=m.offering_id AND o.supplier_id=m.supplier_id WHERE m.supplier_id=s.supplier_id AND m.status='ACTIVE' AND m.effective_from<=CURRENT_DATE AND (m.effective_to IS NULL OR m.effective_to>CURRENT_DATE) AND (s.capability='ONBOARD_SERVICE' AND m.service_id IS NOT NULL OR s.capability='ONBOARD_ACTIVITY' AND m.activity_id IS NOT NULL) AND (EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=m.menu_id AND i.enabled) OR EXISTS(SELECT 1 FROM public."SupplierMenuProgramItem" i WHERE i.menu_id=m.menu_id))) AS active_menus,
 (SELECT count(*) FROM public."SupplierWorkforceTeam" t JOIN eligible o ON o.offering_id=t.offering_id AND o.supplier_id=t.supplier_id WHERE t.supplier_id=s.supplier_id AND t.status='ACTIVE' AND t.team_type=CASE s.capability WHEN 'CREW_SUPPLY' THEN 'SHIP_CREW' WHEN 'HOUSEKEEPING_CREW' THEN 'HOUSEKEEPING' ELSE '' END AND t.planned_headcount=(SELECT count(*) FROM public."SupplierWorkforceTeamMember" tm JOIN public."SupplierWorkforceMember" r USING(member_id) WHERE tm.team_id=t.team_id AND r.supplier_id=t.supplier_id AND r.status='ACTIVE')) AS active_teams,
 (SELECT count(*) FROM public."InsuranceReferencePlan" p WHERE p.supplier_id=s.supplier_id AND p.status='ESTIMATE' AND p.effective_from<=CURRENT_DATE AND (p.effective_to IS NULL OR p.effective_to>=CURRENT_DATE)) AS insurance_plans
 FROM suppliers s
)
SELECT *,array_remove(ARRAY[
 CASE WHEN engagement_type IS NULL THEN 'ENGAGEMENT_MISSING' END, CASE WHEN capability IS NULL THEN 'CAPABILITY_MISSING' END,
 CASE WHEN status<>'ACTIVE' THEN 'SUPPLIER_INACTIVE' END,CASE WHEN verification_status<>'VERIFIED' THEN 'SUPPLIER_NOT_VERIFIED' END,
 CASE WHEN capability<>'INSURANCE' AND active_offerings=0 THEN 'NO_CURRENT_OFFERING' END,
 CASE WHEN capability IN ('ONBOARD_SERVICE','ONBOARD_ACTIVITY') AND active_menus=0 THEN 'NO_CURRENT_MENU' END,
 CASE WHEN capability IN ('CREW_SUPPLY','HOUSEKEEPING_CREW') AND active_teams=0 THEN 'NO_COMPLETE_TEAM' END,
 CASE WHEN capability='INSURANCE' AND insurance_plans=0 THEN 'NO_INSURANCE_PLAN' END],NULL) AS blockers FROM summary ORDER BY supplier_name,capability;
-- 2. Broken current associations: every query in this section should return zero rows.
SELECT s.supplier_name,c.capability FROM public."Supplier" s JOIN public."SupplierCapability" c USING(supplier_id)
WHERE lower(btrim(s.supplier_name))='365aplus travel' AND s.supplier_type='TOUR_OPERATOR' AND c.capability IN ('ONBOARD_SERVICE','ONBOARD_ACTIVITY','CREW_SUPPLY','HOUSEKEEPING_CREW');
SELECT k.supplier_id,s.supplier_name,k.contract_code,o.offering_id,o.offering_code,o.service_id,o.activity_id,o.excursion_id,o.workforce_position
FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" s USING(supplier_id)
WHERE o.retired_at IS NULL AND k.status IN ('DRAFT','ACTIVE') AND NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=k.supplier_id AND c.capability=CASE WHEN o.service_id IS NOT NULL THEN 'ONBOARD_SERVICE' WHEN o.activity_id IS NOT NULL THEN 'ONBOARD_ACTIVITY' WHEN o.excursion_id IS NOT NULL THEN 'SHORE_TOUR' WHEN upper(o.workforce_position) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END);
SELECT m.menu_id,m.menu_code,m.supplier_id,m.service_id,m.activity_id,m.status,o.offering_code
FROM public."SupplierMenu" m LEFT JOIN public."SupplierContractOffering" o USING(offering_id) LEFT JOIN public."SupplierContract" k USING(contract_id)
WHERE m.status IN ('ACTIVE','DRAFT','ESTIMATE') AND (
 NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=m.supplier_id AND c.capability=CASE WHEN m.activity_id IS NOT NULL THEN 'ONBOARD_ACTIVITY' ELSE 'ONBOARD_SERVICE' END)
 OR m.offering_id IS NOT NULL AND (k.supplier_id IS DISTINCT FROM m.supplier_id OR o.service_id IS DISTINCT FROM m.service_id OR o.activity_id IS DISTINCT FROM m.activity_id OR o.retired_at IS NOT NULL)
 OR m.status='ACTIVE' AND (m.offering_id IS NULL OR k.status<>'ACTIVE' OR m.effective_from<k.valid_from OR (m.effective_to IS NULL OR m.effective_to>k.valid_to+1))
 OR m.status='ACTIVE' AND NOT EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=m.menu_id AND i.enabled) AND NOT EXISTS(SELECT 1 FROM public."SupplierMenuProgramItem" p WHERE p.menu_id=m.menu_id)
 OR EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=m.menu_id AND i.enabled) AND o.fulfillment_mode='SERVICE_ONLY'
 OR EXISTS(SELECT 1 FROM public."SupplierMenuProgramItem" p WHERE p.menu_id=m.menu_id) AND o.fulfillment_mode='MENU_ONLY');
SELECT m.menu_code,o.offering_code,m.supplier_id,k.supplier_id AS offering_supplier FROM public."SupplierMenuProgramItem" i JOIN public."SupplierMenu" m USING(menu_id)
JOIN public."SupplierContractOffering" anchor ON anchor.offering_id=m.offering_id JOIN public."SupplierContractOffering" o ON o.offering_id=i.offering_id JOIN public."SupplierContract" k ON k.contract_id=o.contract_id
WHERE m.status<>'RETIRED' AND (m.supplier_id<>k.supplier_id OR o.contract_id<>anchor.contract_id OR o.retired_at IS NOT NULL OR o.fulfillment_mode='MENU_ONLY' OR (o.service_id IS NULL AND o.activity_id IS NULL));
SELECT m.menu_code,i.item_code,p.product_code,p.status AS product_status,i.tax_code FROM public."SupplierMenu" m JOIN public."SupplierMenuItem" i USING(menu_id) JOIN public."Product" p USING(product_id)
WHERE m.status='ACTIVE' AND i.enabled AND (p.status<>'ACTIVE' OR p.currency_code<>'VND' OR i.reference_sale_price_vnd<=0 OR (i.tax_code IS NOT NULL AND NOT EXISTS(SELECT 1 FROM public."TaxRateCatalog" t WHERE t.tax_code=i.tax_code AND t.active)));
SELECT t.team_id,t.team_code,t.supplier_id,t.team_type,t.status FROM public."SupplierWorkforceTeam" t LEFT JOIN public."SupplierContractOffering" o USING(offering_id) LEFT JOIN public."SupplierContract" k USING(contract_id)
WHERE t.status<>'RETIRED' AND (NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=t.supplier_id AND c.capability=CASE t.team_type WHEN 'HOUSEKEEPING' THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END) OR t.offering_id IS NOT NULL AND (k.supplier_id IS DISTINCT FROM t.supplier_id OR o.retired_at IS NOT NULL OR o.workforce_position IS NULL));
SELECT m.member_id,m.member_code,m.supplier_id,m.position_code,m.status FROM public."SupplierWorkforceMember" m WHERE m.status<>'INACTIVE' AND NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=m.supplier_id AND c.capability=CASE WHEN upper(m.position_code) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END);
SELECT t.team_code,t.planned_headcount,count(m.member_id) FILTER(WHERE m.supplier_id=t.supplier_id AND m.status='ACTIVE') actual_headcount FROM public."SupplierWorkforceTeam" t LEFT JOIN public."SupplierWorkforceTeamMember" tm USING(team_id) LEFT JOIN public."SupplierWorkforceMember" m USING(member_id)
WHERE t.status='ACTIVE' GROUP BY t.team_id,t.team_code,t.planned_headcount HAVING count(m.member_id) FILTER(WHERE m.supplier_id=t.supplier_id AND m.status='ACTIVE')<>t.planned_headcount;
-- 3. Catalog coverage, including offerings that advertise a menu but have no product lines.
WITH resource AS (
 SELECT 'SERVICE' kind,s.service_code code,s.service_id id FROM public."Service" s WHERE s.status='ACTIVE' AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.entity_kind='PLAN_CATALOG' AND e.entity_code='SERVICE:'||s.service_code)
 UNION ALL SELECT 'ACTIVITY',a.activity_code,a.onboard_activity_id FROM public."OnboardActivity" a WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.status='PLANNED' AND NOT (COALESCE(a.internal_guidance_allowed,false) AND a.price=0) AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.entity_kind='PLAN_CATALOG' AND e.entity_code='ACTIVITY:'||a.activity_code)
 UNION ALL SELECT 'SHORE',e.excursion_code,e.shore_excursion_id FROM public."ShoreExcursion" e WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" p WHERE p.entity_kind='PLAN_SHORE' AND p.entity_code=e.excursion_code)
)
SELECT r.* FROM resource r WHERE NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" s USING(supplier_id)
 WHERE o.retired_at IS NULL AND k.status='ACTIVE' AND CURRENT_DATE BETWEEN k.valid_from AND k.valid_to AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
 AND COALESCE(s.supplier_type,'') NOT IN ('INTERNAL_FLEET','INTERNAL_SHIP','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY') AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
 AND CASE r.kind WHEN 'SERVICE' THEN o.service_id=r.id WHEN 'ACTIVITY' THEN o.activity_id=r.id ELSE o.excursion_id=r.id END
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability=CASE r.kind WHEN 'SERVICE' THEN 'ONBOARD_SERVICE' WHEN 'ACTIVITY' THEN 'ONBOARD_ACTIVITY' ELSE 'SHORE_TOUR' END));
SELECT k.contract_code,o.offering_code,k.supplier_id,o.service_id,o.activity_id,o.fulfillment_mode FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
WHERE k.status='ACTIVE' AND CURRENT_DATE BETWEEN k.valid_from AND k.valid_to AND o.retired_at IS NULL AND o.fulfillment_mode IN ('MENU_ONLY','HYBRID') AND NOT EXISTS(SELECT 1 FROM public."SupplierMenu" m JOIN public."SupplierMenuItem" i USING(menu_id) WHERE m.offering_id=o.offering_id AND m.supplier_id=k.supplier_id AND m.status='ACTIVE' AND m.effective_from<=CURRENT_DATE AND (m.effective_to IS NULL OR m.effective_to>CURRENT_DATE) AND i.enabled);
SELECT sv.service_code,k.contract_code,o.offering_code,o.fulfillment_mode FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Service" sv USING(service_id) WHERE o.retired_at IS NULL AND k.status IN ('DRAFT','ACTIVE') AND sv.service_code IN ('MD-SVC-003','MD-SVC-029') AND o.fulfillment_mode='SERVICE_ONLY';
-- 4. Rows preserved for history; BE must return blocker for future use, not silently mutate them.
SELECT a.assignment_id,a.cruise_id,a.status,o.offering_id,o.retired_reason FROM public."CruiseSupplyAssignment" a JOIN public."SupplierContractOffering" o USING(offering_id) WHERE o.retired_at IS NOT NULL;
SELECT entity_code,assumption,captured_on FROM public."MasterDataSourceEvidence" WHERE entity_kind='CAPSTONE_CLEANUP' ORDER BY captured_on,entity_code;
-- 5. Metrics (counts on real DB, not fabricated targets).
SELECT 'active_supplier' AS metric,count(*) AS total FROM public."Supplier" WHERE status='ACTIVE' AND verification_status='VERIFIED'
UNION ALL SELECT 'active_contract',count(*) FROM public."SupplierContract" WHERE status='ACTIVE' AND CURRENT_DATE BETWEEN valid_from AND valid_to
UNION ALL SELECT 'current_offering',count(*) FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) WHERE o.retired_at IS NULL AND k.status='ACTIVE' AND CURRENT_DATE BETWEEN k.valid_from AND k.valid_to
UNION ALL SELECT 'active_product_menu',count(DISTINCT m.menu_id) FROM public."SupplierMenu" m JOIN public."SupplierMenuItem" i USING(menu_id) WHERE m.status='ACTIVE' AND i.enabled
UNION ALL SELECT 'active_program_menu',count(DISTINCT m.menu_id) FROM public."SupplierMenu" m JOIN public."SupplierMenuProgramItem" i USING(menu_id) WHERE m.status='ACTIVE'
UNION ALL SELECT 'activity_product_menu',count(DISTINCT m.menu_id) FROM public."SupplierMenu" m JOIN public."SupplierMenuItem" i USING(menu_id) WHERE m.status='ACTIVE' AND m.activity_id IS NOT NULL AND i.enabled
UNION ALL SELECT 'active_team',count(*) FROM public."SupplierWorkforceTeam" WHERE status='ACTIVE'
UNION ALL SELECT 'active_roster',count(*) FROM public."SupplierWorkforceMember" WHERE status='ACTIVE'
UNION ALL SELECT 'approved_requirement',count(*) FROM public."ShipWorkforceRequirement" WHERE status='APPROVED'
UNION ALL SELECT 'retired_offering',count(*) FROM public."SupplierContractOffering" WHERE retired_at IS NOT NULL;
ROLLBACK;
