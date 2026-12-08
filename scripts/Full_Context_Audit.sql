-- Read-only comprehensive context audit. Run before AND after V61/V211; save output.
-- Every public application table is counted and classified. No row values from credentials or transactions are printed.
BEGIN TRANSACTION READ ONLY;
SELECT version,description,checksum,success FROM public.flyway_schema_history ORDER BY installed_rank DESC LIMIT 12;
-- The database itself supplies the complete table inventory, including legacy and newly added tables.
-- Unknown tables are classified as REVIEW_ONLY, never automatically seeded.
DO $$
DECLARE r record; n bigint; grp text;
BEGIN
 FOR r IN SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE' ORDER BY table_name LOOP
  grp:=CASE
   WHEN r.table_name IN ('Ship','ShipType','ShipModel','ShipModelObject','ShipModelAssetBlob','Cabin','Deck','PosTerminal','PosTerminalArea','PosDeviceInventory','SupplierServiceStation','SupplierInternalShip','ShipRegulation','ship_classification_expiry_notice','ship_maintenance_record','ship_operational_profile_history','ModelImportJob','ModelImportIssue','LocationDevice') OR r.table_name ~ '^Ship(?!WorkforceRequirement)' THEN 'PROTECTED_SHIP_ASSET'
   WHEN r.table_name IN ('OnboardActivity','ShoreExcursion','TourPackage','OperationalRegulation') THEN 'MIXED_DEFINITION_ONLY'
   WHEN r.table_name IN ('Supplier','SupplierCapability','SupplierContract','SupplierContractOffering','SupplierMenu','SupplierMenuItem','SupplierMenuProgramItem','SupplierWorkforceMember','SupplierWorkforceTeam','SupplierWorkforceTeamMember','CatalogSupply','MasterDataSourceEvidence','Service','ServiceCategory','Product','ServiceOperationPolicy','ActivityOperationPolicy','ShoreExcursionScheduleTemplate','OnboardActivityScheduleTemplate','Port','Destination','PortDestinationAccess','trip_geography_catalog','TaxRateCatalog','PortPassengerFeeCatalog','EconomicsReferenceRate','ProgramRiskReference','InsuranceReferencePlan','CabinNightlyBaseRate','ShipWorkforceRequirement','CommercialPolicyCatalog','RegulationDocumentVersion','CatalogTranslation','EmployeeProfileOption','OperationalSeedEmployee','OperationalSeedTour','Employee','StaffActivityQualification','StaffAssignmentEmailTemplate','TourPackageService','TourPackageActivity','TourPackageExcursion','PackageEntitlement','FarePackageTemplate','FarePackageTemplateVersion','FarePackageBenefit','RolePermission','RolePermissionMapping','User','UserRole','business_code_rule','code_sequence_tracker','CurrencyExchangeRate','UsdDisplayRate','PortCallWindow','PortCallWindowException','port_call_window_weekday') THEN 'CONTEXT_OR_REFERENCE'
   WHEN r.table_name ~ '^(Cruise|Trip|Itinerary|ServiceSchedule|Staffing|Area|DeckService|Departure|StaffServiceAssignment|StaffActivityAssignment|TourGroup)' THEN 'PROTECTED_VOYAGE'
   WHEN r.table_name ~ '^(Booking|Payment|Passenger|Invoice|Charge|Refund|Settlement|FinalSettlement|PosSale|PosSession|Participation|Registration|OnboardAccount|OnboardTransaction|OnboardAllowance|ServiceRequest|ServiceUsage|ServiceAdditionalCharge|Installment|Feedback|Gangway|Checkin|GuidanceSession|LocationRecord|SpendingLimit|RegisteredPayment|Sepay|OfflineSync|Notification|EmployeeActivation|EmployeeImport|ImpactNotification|StaffAssignmentEmailOutbox|OperationalIssue|IdempotencyRecord|audit_log|booking_cancellation)' THEN 'PROTECTED_TRANSACTION'
   WHEN r.table_name='flyway_schema_history' THEN 'SYSTEM_HISTORY' ELSE 'REVIEW_ONLY_NO_AUTO_SEED' END;
  EXECUTE format('SELECT count(*) FROM public.%I',r.table_name) INTO n;
  RAISE NOTICE 'TABLE | % | % | %',grp,r.table_name,n;
 END LOOP;
END $$;
-- Display-text sweep: count technical placeholders across every text column that is likely user-facing.
-- Exclude hashes/tokens/secrets, immutable snapshots, system identifiers, legal source refs, and provenance tables.
DO $$
DECLARE r record; n bigint; cond text; marker text:='(^|[[:space:][:punct:]])(CAPSTONE|CASMS simulation|demo|sample|placeholder|dummy|test data|đồ án|dữ liệu mẫu|giả lập|chưa xác minh|chờ xác minh|chưa xác nhận|chờ xác nhận|not approved for sale)([[:space:][:punct:]]|$)|@example\.invalid|^ops\+';
BEGIN
 FOR r IN SELECT c.table_name,c.column_name FROM information_schema.columns c JOIN information_schema.tables t USING(table_schema,table_name)
 WHERE c.table_schema='public' AND t.table_type='BASE TABLE' AND c.data_type IN ('character varying','text','character')
 AND c.column_name ~* '(name|description|note|terms|reason|heading|introduction|content|address|contact|email|evidence|assumption|label)'
 AND c.column_name !~* '(password|hash|secret|token|snapshot|reference|source|url|id$|username|recipient|payload|raw|encrypted)'
 AND c.table_name NOT IN ('MasterDataSourceEvidence','flyway_schema_history','User','EmployeeActivationOutbox','EmployeeImportRow')
 ORDER BY c.table_name,c.column_name LOOP
  cond:=CASE r.table_name WHEN 'OnboardActivity' THEN ' AND catalog_entry AND cruise_id IS NULL AND source_activity_id IS NULL' WHEN 'ShoreExcursion' THEN ' AND cruise_stop_id IS NULL AND source_excursion_id IS NULL' WHEN 'TourPackage' THEN ' AND owner_cruise_id IS NULL AND parent_package_id IS NULL' WHEN 'OperationalRegulation' THEN ' AND owning_cruise_id IS NULL' ELSE '' END;
  EXECUTE format('SELECT count(*) FROM public.%I WHERE %I::text ~* $1%s',r.table_name,r.column_name,cond) INTO n USING marker;
  IF n>0 THEN RAISE NOTICE 'DISPLAY_MARKERS | % | % | % (review provenance/historical scope before any edit)',r.table_name,r.column_name,n; END IF;
 END LOOP;
END $$;
-- Master data gaps: these are business conditions, not generic NOT NULL tests on every optional column.
SELECT 'SUPPLIER_PROFILE' check_name,s.supplier_name label,s.supplier_id::text ref,array_remove(ARRAY[CASE WHEN nullif(btrim(s.contact_name),'') IS NULL THEN 'CONTACT_NAME' END,CASE WHEN nullif(btrim(s.contact_phone),'') IS NULL THEN 'CONTACT_PHONE' END,CASE WHEN nullif(btrim(s.contact_email),'') IS NULL THEN 'CONTACT_EMAIL' END,CASE WHEN s.engagement_type IS NULL THEN 'ENGAGEMENT' END,CASE WHEN s.status<>'ACTIVE' THEN 'INACTIVE' END,CASE WHEN s.verification_status<>'VERIFIED' OR s.verified_by IS NULL OR s.verified_at IS NULL OR nullif(btrim(s.verification_notes),'') IS NULL THEN 'VERIFICATION' END,CASE WHEN NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability NOT IN ('UNCLASSIFIED','INTERNAL_SHIP')) THEN 'CAPABILITY' END],NULL) blockers
FROM public."Supplier" s WHERE coalesce(s.supplier_type,'') NOT IN ('INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY') AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id) ORDER BY s.supplier_name;
SELECT 'PORT' check_name,port_code,port_name,status,latitude IS NULL OR longitude IS NULL AS missing_coordinates, nullif(btrim(time_zone_id),'') IS NULL AS missing_timezone FROM public."Port" WHERE status<>'ACTIVE' OR latitude IS NULL OR longitude IS NULL OR latitude NOT BETWEEN -90 AND 90 OR longitude NOT BETWEEN -180 AND 180 OR nullif(btrim(time_zone_id),'') IS NULL OR nullif(btrim(description),'') IS NULL;
SELECT 'DESTINATION' check_name,destination_id,destination_name,country_code,status FROM public."Destination" d WHERE nullif(btrim(description),'') IS NULL OR NOT EXISTS(SELECT 1 FROM public.trip_geography_catalog g WHERE g.kind='COUNTRY' AND g.code=d.country_code AND g.status='ACTIVE');
SELECT 'PORT_FEE_COVERAGE' check_name,p.port_code,s.scope,e.event,count(f.port_fee_id) matches FROM public."Port" p CROSS JOIN (VALUES ('DOMESTIC'),('INTERNATIONAL')) s(scope) CROSS JOIN (VALUES ('ARRIVAL'),('DEPARTURE')) e(event) LEFT JOIN public."PortPassengerFeeCatalog" f ON f.port_id=p.port_id AND f.traffic_scope=s.scope AND f.charge_event=e.event AND f.passenger_scope='CRUISE_PASSENGER' AND f.active AND f.effective_from<=CURRENT_DATE AND (f.effective_to IS NULL OR f.effective_to>CURRENT_DATE) GROUP BY p.port_id,p.port_code,s.scope,e.event HAVING count(f.port_fee_id)<>1;
SELECT 'SERVICE' check_name,service_code,service_name,status,price,unit_code,requires_schedule,duration_minutes,capacity FROM public."Service" WHERE status='ACTIVE' AND (price IS NULL OR currency_code IS NULL OR service_category_id IS NULL OR nullif(btrim(unit_code),'') IS NULL OR nullif(btrim(description),'') IS NULL OR nullif(btrim(usage_terms),'') IS NULL OR nullif(btrim(cancellation_terms),'') IS NULL OR (requires_schedule AND (duration_minutes IS NULL OR capacity IS NULL)));
SELECT 'ACTIVITY' check_name,a.activity_code,a.activity_name,a.status,a.price,a.capacity FROM public."OnboardActivity" a WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.status='PLANNED' AND (a.price IS NULL OR a.currency_code IS NULL OR a.capacity IS NULL OR nullif(btrim(a.description),'') IS NULL OR NOT EXISTS(SELECT 1 FROM public."OnboardActivityScheduleTemplate" t WHERE t.onboard_activity_id=a.onboard_activity_id));
SELECT 'SHORE_DEFINITION' check_name,e.excursion_code,e.excursion_name,e.definition_status,e.port_id,e.destination_id,e.supplier_id FROM public."ShoreExcursion" e LEFT JOIN public."Port" p USING(port_id) LEFT JOIN public."Destination" d ON d.destination_id=e.destination_id WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND (e.definition_status<>'ACTIVE' OR p.status IS DISTINCT FROM 'ACTIVE' OR d.status IS DISTINCT FROM 'ACTIVE' OR p.country_code IS DISTINCT FROM d.country_code OR e.price IS NULL OR e.currency_code IS NULL OR e.estimated_duration_minutes IS NULL OR e.minimum_participants IS NULL OR e.maximum_capacity IS NULL OR nullif(btrim(e.meeting_point),'') IS NULL OR NOT EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id) OR NOT EXISTS(SELECT 1 FROM public."ShoreExcursionScheduleTemplate" t WHERE t.shore_excursion_id=e.shore_excursion_id));
SELECT 'UNLINKED_PRODUCT' check_name,p.product_code,p.product_name,p.product_type FROM public."Product" p WHERE p.status='ACTIVE' AND NOT EXISTS(SELECT 1 FROM public."SupplierMenuItem" i JOIN public."SupplierMenu" m USING(menu_id) JOIN public."SupplierContractOffering" o ON o.offering_id=m.offering_id JOIN public."SupplierContract" k USING(contract_id) WHERE i.product_id=p.product_id AND i.enabled AND m.status='ACTIVE' AND o.retired_at IS NULL AND k.status='ACTIVE' AND CURRENT_DATE BETWEEN k.valid_from AND k.valid_to AND m.effective_from<=CURRENT_DATE AND (m.effective_to IS NULL OR m.effective_to>CURRENT_DATE));
SELECT 'EMPLOYEE_STAGING' check_name,s.employee_code,s.department,s.position,s.proposed_role,s.status FROM public."OperationalSeedEmployee" s WHERE s.employee_code LIKE 'MD-EMP-%' AND NOT EXISTS(SELECT 1 FROM public."Employee" e JOIN public."User" u USING(user_id) JOIN public."UserRole" r USING(user_id) WHERE e.employee_code=s.employee_code AND e.status='ACTIVE' AND u.status='ACTIVE' AND r.role=s.proposed_role);
SELECT 'EMPLOYEE_PROFILE' check_name,e.employee_code,e.status,e.department,e.position FROM public."Employee" e JOIN public."User" u USING(user_id) WHERE e.status='ACTIVE' AND (u.status<>'ACTIVE' OR nullif(btrim(e.full_name),'') IS NULL OR NOT EXISTS(SELECT 1 FROM public."UserRole" r JOIN public."EmployeeProfileOption" p ON p.role=r.role AND p.department=e.department AND p.position=e.position WHERE r.user_id=e.user_id));
SELECT 'POLICY' check_name,policy_code,status FROM public."CommercialPolicyCatalog" WHERE status='DRAFT' OR (status='APPROVED' AND (approved_by IS NULL OR approved_at IS NULL OR effective_from IS NULL));
SELECT 'REGULATION_DOC' check_name,document_code,version,status,effective_from,effective_to FROM public."RegulationDocumentVersion" WHERE status='DRAFT' OR (status='PUBLISHED' AND (nullif(btrim(content_vi),'') IS NULL OR published_by IS NULL OR published_at IS NULL));
SELECT 'PACKAGE_TEMPLATE' check_name,p.package_code,p.package_name,p.status FROM public."TourPackage" p WHERE p.owner_cruise_id IS NULL AND p.parent_package_id IS NULL AND p.status IN ('DRAFT','ACTIVE') AND (nullif(btrim(p.description),'') IS NULL OR NOT EXISTS(SELECT 1 FROM public."TourPackageService" x WHERE x.tour_package_id=p.tour_package_id) AND NOT EXISTS(SELECT 1 FROM public."TourPackageActivity" x WHERE x.tour_package_id=p.tour_package_id) AND NOT EXISTS(SELECT 1 FROM public."TourPackageExcursion" x WHERE x.tour_package_id=p.tour_package_id));
SELECT 'SHIP_REQUIREMENT_EXISTING_ONLY' check_name,s.ship_id,s.ship_code,s.total_capacity FROM public."Ship" s WHERE s.archived_at IS NULL AND s.status IN ('READY','IN_SERVICE') AND NOT EXISTS(SELECT 1 FROM public."ShipWorkforceRequirement" r WHERE r.status='APPROVED' AND (r.ship_id=s.ship_id OR (r.ship_id IS NULL AND r.ship_type_id=s.ship_type_id)) AND r.max_service_passengers>=s.total_capacity AND r.traffic_scope IN ('DOMESTIC','ALL') AND r.effective_from<=CURRENT_DATE AND (r.effective_to IS NULL OR r.effective_to>CURRENT_DATE));
-- True context states are not all ACTIVE. Reference-only insurance/risk records are intentionally ESTIMATE.
SELECT 'insurance_reference' metric,status,count(*) total FROM public."InsuranceReferencePlan" GROUP BY status UNION ALL SELECT 'program_risk_reference',status,count(*) FROM public."ProgramRiskReference" GROUP BY status;
-- Remaining valid use constraints (no duplicate commercial price authority, no invalid capability, no missing menu).

-- Read-only audit for the revised V60/V210 (or V61/V211 if the old seed was applied).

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
 -- Product menu completeness is checked per offering below.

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
 SELECT 'SERVICE' kind,s.service_code code,s.service_id id FROM public."Service" s WHERE s.status='ACTIVE'
 UNION ALL SELECT 'ACTIVITY',a.activity_code,a.onboard_activity_id FROM public."OnboardActivity" a WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.status='PLANNED' AND NOT (COALESCE(a.internal_guidance_allowed,false) AND a.price=0)
 UNION ALL SELECT 'SHORE',e.excursion_code,e.shore_excursion_id FROM public."ShoreExcursion" e WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.definition_status='ACTIVE'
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
