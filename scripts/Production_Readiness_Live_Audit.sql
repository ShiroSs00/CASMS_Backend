-- Read-only readiness report for PostgreSQL 16+, V57/V207 and V58/V208.
-- Exit 0 means the report ran successfully, NOT that all operational prerequisites passed.
-- psql -X -v ON_ERROR_STOP=1 -f Production_Readiness_V58_Audit.sql
BEGIN READ ONLY;
SET LOCAL statement_timeout='15min';
SET LOCAL TIME ZONE 'Asia/Ho_Chi_Minh';
SELECT current_database(),current_setting('server_version');
SELECT version,description,success FROM public.flyway_schema_history ORDER BY installed_rank DESC LIMIT 6;
-- Native records: show real counts rather than assuming the QA seed represents production.
SELECT 'supplier' AS entity,status::text AS state,verification_status::text AS detail,count(*) AS n FROM public."Supplier" GROUP BY status,verification_status
UNION ALL SELECT 'contract',status,'',count(*) FROM public."SupplierContract" GROUP BY status
UNION ALL SELECT 'team',status,'',count(*) FROM public."SupplierWorkforceTeam" GROUP BY status
UNION ALL SELECT 'roster',status,'',count(*) FROM public."SupplierWorkforceMember" GROUP BY status
UNION ALL SELECT 'requirement',status,'',count(*) FROM public."ShipWorkforceRequirement" GROUP BY status
UNION ALL SELECT 'menu',status,'',count(*) FROM public."SupplierMenu" GROUP BY status
UNION ALL SELECT 'shore_definition',definition_status::text,'',count(*) FROM public."ShoreExcursion" WHERE cruise_stop_id IS NULL AND source_excursion_id IS NULL GROUP BY definition_status ORDER BY entity,state,detail;
-- Suppliers: distinguish candidates from operational providers and placeholders. No personal contact data exported.
SELECT s.supplier_id,s.supplier_name,s.status,s.verification_status,s.supplier_type,
 (SELECT count(*) FROM public."SupplierContract" k WHERE k.supplier_id=s.supplier_id AND k.status='ACTIVE' AND k.signed_on IS NOT NULL AND nullif(btrim(k.document_ref),'') IS NOT NULL AND k.valid_from<=current_date AND k.valid_to>=current_date) AS current_signed_contract_count,
 (SELECT string_agg(capability,', ' ORDER BY capability) FROM public."SupplierCapability" p WHERE p.supplier_id=s.supplier_id) AS capabilities
FROM public."Supplier" s WHERE NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
ORDER BY s.supplier_name;
-- Contracts and offerings: missing evidence or invalid scope. Do not infer dates or signed references.
SELECT k.contract_id,k.contract_code,k.supplier_id,k.status,k.valid_from,k.valid_to,
 concat_ws(';',CASE WHEN k.signed_on IS NULL OR nullif(btrim(k.document_ref),'') IS NULL THEN 'SIGNED_EVIDENCE_MISSING' END,
 CASE WHEN k.created_by IS NULL THEN 'CREATOR_MISSING' END,CASE WHEN k.valid_to<current_date THEN 'EXPIRED' END,
 CASE WHEN NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o WHERE o.contract_id=k.contract_id) THEN 'OFFERING_MISSING' END,
 CASE WHEN s.status<>'ACTIVE' OR s.verification_status<>'VERIFIED' THEN 'SUPPLIER_NOT_READY' END) AS blockers
FROM public."SupplierContract" k JOIN public."Supplier" s USING(supplier_id) ORDER BY k.contract_code;
SELECT o.offering_id,k.contract_code,o.offering_code,o.fulfillment_mode,o.menu_goods_included_in_contract,
 concat_ws(';',CASE WHEN o.cost_component IS NULL THEN 'COST_COMPONENT_MISSING' END,
 CASE WHEN o.service_id IS NULL AND o.fulfillment_mode<>'SERVICE_ONLY' THEN 'FULFILLMENT_MODE_INVALID' END,
 CASE WHEN o.menu_goods_included_in_contract AND o.fulfillment_mode='SERVICE_ONLY' THEN 'MENU_SCOPE_INVALID' END,
 CASE WHEN o.fulfillment_mode='MENU_ONLY' AND NOT EXISTS(SELECT 1 FROM public."SupplierMenu" m WHERE m.offering_id=o.offering_id AND m.supplier_id=k.supplier_id AND m.service_id=o.service_id AND m.status='ACTIVE') THEN 'ACTIVE_MENU_MISSING' END) AS blockers
FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) ORDER BY k.contract_code,o.offering_code;
-- Teams: actual roster identity and structured credentials, not names or certificate numbers.
WITH team AS (
 SELECT t.team_id,t.team_code,t.status,t.planned_headcount,t.role_counts,t.pricing_unit,t.reference_unit_cost_vnd,t.offering_id,t.team_type,
 k.status AS contract_status,k.valid_from,k.valid_to,
 (SELECT count(*) FROM public."SupplierWorkforceTeamMember" tm JOIN public."SupplierWorkforceMember" m USING(member_id) WHERE tm.team_id=t.team_id AND m.status='ACTIVE' AND m.supplier_id=t.supplier_id) AS active_roster,
 (SELECT count(*) FROM public."SupplierWorkforceTeamMember" tm JOIN public."SupplierWorkforceMember" m USING(member_id) WHERE tm.team_id=t.team_id AND (m.supplier_id<>t.supplier_id OR m.status<>'ACTIVE' OR (t.team_type='SHIP_CREW' AND (nullif(btrim(m.credential_type),'') IS NULL OR nullif(btrim(m.credential_reference),'') IS NULL OR m.credential_valid_until IS NULL OR m.credential_valid_until<current_date)))) AS invalid_members,
 COALESCE((SELECT jsonb_object_agg(r.role,r.n) FROM (SELECT upper(m.position_code) AS role,count(*) AS n FROM public."SupplierWorkforceTeamMember" tm JOIN public."SupplierWorkforceMember" m USING(member_id) WHERE tm.team_id=t.team_id AND m.status='ACTIVE' AND m.supplier_id=t.supplier_id GROUP BY upper(m.position_code)) r),'{}'::jsonb) AS active_role_counts
 FROM public."SupplierWorkforceTeam" t LEFT JOIN public."SupplierContractOffering" o ON o.offering_id=t.offering_id LEFT JOIN public."SupplierContract" k ON k.contract_id=o.contract_id
 WHERE t.status<>'RETIRED'
)
SELECT team_id,team_code,status,planned_headcount,active_roster,role_counts,active_role_counts,pricing_unit,reference_unit_cost_vnd,
 concat_ws(';',CASE WHEN status<>'ACTIVE' THEN 'TEAM_NOT_ACTIVE' END,CASE WHEN offering_id IS NULL OR contract_status IS DISTINCT FROM 'ACTIVE' THEN 'ACTIVE_OFFERING_MISSING' END,CASE WHEN valid_to<current_date THEN 'CONTRACT_EXPIRED' END,CASE WHEN active_roster<>planned_headcount THEN 'ROSTER_COUNT_MISMATCH' END,CASE WHEN role_counts<>active_role_counts THEN 'ROLE_COUNTS_MISMATCH' END,CASE WHEN invalid_members>0 THEN 'MEMBER_OR_CREDENTIAL_REVIEW' END) AS blockers
FROM team ORDER BY team_code;
SELECT m.supplier_id,m.member_id,m.member_code,m.position_code,m.status,
 concat_ws(';',CASE WHEN nullif(btrim(m.credential_type),'') IS NULL THEN 'CREDENTIAL_TYPE_MISSING' END,CASE WHEN nullif(btrim(m.credential_reference),'') IS NULL THEN 'CREDENTIAL_REFERENCE_MISSING' END,CASE WHEN m.credential_valid_until IS NULL OR m.credential_valid_until<current_date THEN 'CREDENTIAL_DATE_REVIEW' END) AS issues
FROM public."SupplierWorkforceMember" m WHERE EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=m.supplier_id AND c.capability='CREW_SUPPLY') AND (nullif(btrim(m.credential_type),'') IS NULL OR nullif(btrim(m.credential_reference),'') IS NULL OR m.credential_valid_until IS NULL OR m.credential_valid_until<current_date) ORDER BY m.supplier_id,m.member_code;
-- Ship profile: field-level audit with safe input checking; 7-digit IMO arithmetic is format only, never evidence of identity.
WITH ship AS (SELECT ship_id,ship_code,ship_name,status::text AS status,ship_type_id,operational_profile::jsonb AS profile FROM public."Ship" WHERE archived_at IS NULL),
 prof AS (SELECT ship.*,ARRAY(SELECT f FROM unnest(ARRAY['deliveryDate','imoNumber','registrationCountry','registrationNumber','classificationSociety','classificationDate','classificationExpiryDate']) f WHERE nullif(btrim(profile->>f),'') IS NULL) AS missing_fields,
 CASE WHEN profile->>'imoNumber' ~ '^[0-9]{7}$' THEN (SELECT sum(substr(profile->>'imoNumber',i,1)::int*(8-i))%10 FROM generate_series(1,6) i)=substr(profile->>'imoNumber',7,1)::int ELSE false END AS imo_checksum_valid,
 CASE WHEN pg_input_is_valid(profile->>'deliveryDate','date') THEN (profile->>'deliveryDate')::date END AS delivery_date,
 CASE WHEN pg_input_is_valid(profile->>'classificationDate','date') THEN (profile->>'classificationDate')::date END AS classification_date,
 CASE WHEN pg_input_is_valid(profile->>'classificationExpiryDate','date') THEN (profile->>'classificationExpiryDate')::date END AS expiry_date FROM ship)
SELECT ship_id,ship_code,ship_name,status,missing_fields,imo_checksum_valid,
 concat_ws(';',CASE WHEN cardinality(missing_fields)>0 THEN 'PROFILE_FIELDS_MISSING' END,CASE WHEN NOT imo_checksum_valid THEN 'IMO_FORMAT_OR_CHECKSUM_INVALID' END,
 CASE WHEN delivery_date IS NULL OR classification_date IS NULL OR expiry_date IS NULL THEN 'DATE_FORMAT_OR_VALUE_INVALID' END,
 CASE WHEN delivery_date>current_date OR classification_date>current_date THEN 'DATE_IN_FUTURE' END,
 CASE WHEN expiry_date<current_date OR expiry_date<delivery_date OR expiry_date<=classification_date THEN 'CLASSIFICATION_EXPIRED_OR_DATE_ORDER_INVALID' END,
 CASE WHEN NOT EXISTS(SELECT 1 FROM public."ShipWorkforceRequirement" r WHERE r.status='APPROVED' AND (r.ship_id=prof.ship_id OR (r.ship_id IS NULL AND r.ship_type_id=prof.ship_type_id)) AND r.effective_from<=current_date AND (r.effective_to IS NULL OR r.effective_to>current_date)) THEN 'CURRENT_APPROVED_MANNING_REQUIREMENT_MISSING' END) AS blockers
FROM prof ORDER BY ship_code;
-- Requirement scope/role evidence must be verified for the actual planned cruise window; a template is not safe manning.
SELECT requirement_id,requirement_code,revision,status,ship_id,ship_type_id,traffic_scope,max_service_passengers,min_crew,min_housekeeping,minimum_role_counts,credential_requirements,
 concat_ws(';',CASE WHEN status<>'APPROVED' THEN 'NOT_APPROVED' END,CASE WHEN ship_id IS NULL AND ship_type_id IS NULL THEN 'SHIP_SCOPE_MISSING' END,CASE WHEN approved_by IS NULL OR approved_at IS NULL THEN 'APPROVAL_EVIDENCE_MISSING' END) AS blockers
FROM public."ShipWorkforceRequirement" WHERE status<>'RETIRED' ORDER BY requirement_code,revision;
-- Menu/contract linkage, item readiness and tax codes (no automatic tax categorization).
SELECT m.menu_id,m.menu_code,m.version,m.status,m.supplier_id,m.offering_id,
 count(i.menu_item_id) AS item_count,count(*) FILTER(WHERE i.enabled AND p.status='ACTIVE') AS enabled_active_items,
 count(*) FILTER(WHERE i.menu_item_id IS NOT NULL AND (nullif(btrim(i.tax_code),'') IS NULL OR NOT EXISTS(SELECT 1 FROM public."TaxRateCatalog" t WHERE t.tax_code=i.tax_code AND t.country_code='VN' AND t.active AND t.effective_from<=current_date AND (t.effective_to IS NULL OR t.effective_to>current_date)))) AS item_tax_review_count,
 concat_ws(';',CASE WHEN m.status<>'ACTIVE' THEN 'MENU_NOT_ACTIVE' END,CASE WHEN m.offering_id IS NULL OR k.status IS DISTINCT FROM 'ACTIVE' OR k.supplier_id IS DISTINCT FROM m.supplier_id OR o.service_id IS DISTINCT FROM m.service_id OR o.fulfillment_mode NOT IN ('MENU_ONLY','HYBRID') THEN 'OFFERING_LINK_REVIEW' END) AS blockers
FROM public."SupplierMenu" m LEFT JOIN public."SupplierMenuItem" i USING(menu_id) LEFT JOIN public."Product" p USING(product_id) LEFT JOIN public."SupplierContractOffering" o ON o.offering_id=m.offering_id LEFT JOIN public."SupplierContract" k ON k.contract_id=o.contract_id WHERE m.status<>'RETIRED'
GROUP BY m.menu_id,m.menu_code,m.version,m.status,m.supplier_id,m.offering_id,k.status,k.supplier_id,o.service_id,o.fulfillment_mode ORDER BY m.menu_code,m.version;
SELECT p.product_code,count(DISTINCT m.supplier_id) AS suppliers,min(i.reference_sale_price_vnd) AS low_vnd,max(i.reference_sale_price_vnd) AS high_vnd FROM public."SupplierMenuItem" i JOIN public."SupplierMenu" m USING(menu_id) JOIN public."Product" p USING(product_id) WHERE m.status<>'RETIRED' GROUP BY p.product_code HAVING count(DISTINCT m.supplier_id)>1 ORDER BY p.product_code;
-- Shore: candidate references are distinct from verified actual supplier/contract.
SELECT e.excursion_code,p.port_code,e.definition_status,s.supplier_name,s.status AS supplier_status,s.verification_status,
 (SELECT count(DISTINCT x.supplier_id) FROM public."CatalogSupply" x WHERE x.excursion_id=e.shore_excursion_id AND x.status='ESTIMATE' AND x.source_type='OUTSOURCED') AS estimated_alternatives,
 concat_ws(';',CASE WHEN e.definition_status<>'ACTIVE' THEN 'DEFINITION_NOT_ACTIVE' END,CASE WHEN s.supplier_id IS NULL OR s.status<>'ACTIVE' OR s.verification_status<>'VERIFIED' OR s.supplier_type IN ('UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY') THEN 'REAL_SUPPLIER_REQUIRED' END,
 CASE WHEN nullif(btrim(e.meeting_point),'') IS NULL OR e.meeting_point ~* '(dự kiến|xác nhận|chưa xác định)' THEN 'MEETING_POINT_CONFIRMATION_REQUIRED' END,
 CASE WHEN NOT EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id) THEN 'PORT_DESTINATION_LINK_MISSING' END,
 CASE WHEN NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) WHERE o.excursion_id=e.shore_excursion_id AND k.supplier_id=e.supplier_id AND k.status='ACTIVE' AND k.valid_from<=current_date AND k.valid_to>=current_date) THEN 'SIGNED_TOUR_OFFERING_REQUIRED' END) AS blockers
FROM public."ShoreExcursion" e LEFT JOIN public."Port" p USING(port_id) LEFT JOIN public."Supplier" s USING(supplier_id) WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL ORDER BY e.excursion_code;
-- Remaining weak data, scoped to catalogue. Do not auto-merge duplicate names or delete historical rows.
SELECT 'SERVICE' AS kind,service_code AS code,status::text,description IS NULL OR btrim(description)='' AS description_missing,price IS NULL AS price_missing FROM public."Service" WHERE nullif(btrim(description),'') IS NULL OR price IS NULL OR service_code ILIKE 'DEMO-%' OR description ~* '^(demo|sample)([[:space:]:.-]|$)'
UNION ALL SELECT 'PRODUCT',product_code,status::text,description IS NULL OR btrim(description)='',unit_price IS NULL OR unit_price<=0 FROM public."Product" WHERE nullif(btrim(description),'') IS NULL OR unit_price IS NULL OR unit_price<=0 OR product_code ILIKE 'DEMO-%' OR description ~* '^(demo|sample)([[:space:]:.-]|$)'
UNION ALL SELECT 'ACTIVITY',activity_code,status::text,description IS NULL OR btrim(description)='',price IS NULL FROM public."OnboardActivity" WHERE catalog_entry AND cruise_id IS NULL AND (nullif(btrim(description),'') IS NULL OR price IS NULL OR activity_code ILIKE 'DEMO-%' OR description ~* '^(demo|sample)([[:space:]:.-]|$)') ORDER BY kind,code;
-- Operational availability, not legal approval. For each needed scope, zero is a blocker; nonzero is only an existence check.
WITH checks AS (
 SELECT 'ACTIVE_SIGNED_CONTRACTS' AS check_code,count(*) AS n FROM public."SupplierContract" k JOIN public."Supplier" s USING(supplier_id) WHERE k.status='ACTIVE' AND k.valid_from<=current_date AND k.valid_to>=current_date AND k.signed_on IS NOT NULL AND nullif(btrim(k.document_ref),'') IS NOT NULL AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
 UNION ALL SELECT 'ACTIVE_SHIP_CREW_TEAMS',count(*) FROM public."SupplierWorkforceTeam" WHERE status='ACTIVE' AND team_type='SHIP_CREW'
 UNION ALL SELECT 'ACTIVE_HOUSEKEEPING_TEAMS',count(*) FROM public."SupplierWorkforceTeam" WHERE status='ACTIVE' AND team_type='HOUSEKEEPING'
 UNION ALL SELECT 'APPROVED_CURRENT_REQUIREMENTS',count(*) FROM public."ShipWorkforceRequirement" WHERE status='APPROVED' AND effective_from<=current_date AND (effective_to IS NULL OR effective_to>current_date)
 UNION ALL SELECT 'ACTIVE_SUPPLIER_MENUS',count(*) FROM public."SupplierMenu" WHERE status='ACTIVE'
 UNION ALL SELECT 'ACTIVE_SHORE_DEFINITIONS',count(*) FROM public."ShoreExcursion" WHERE definition_status='ACTIVE' AND cruise_stop_id IS NULL AND source_excursion_id IS NULL)
SELECT check_code,n,CASE WHEN n=0 THEN 'BLOCKED_FOR_THIS_SCOPE' ELSE 'EXISTS_REQUIRES_SCOPE_CHECK' END AS readiness FROM checks;
-- Explicitly read the overall reference/confirmation distinction.
SELECT entity_kind,source_kind,count(*) FROM public."MasterDataSourceEvidence" GROUP BY entity_kind,source_kind ORDER BY entity_kind,source_kind;
ROLLBACK;
