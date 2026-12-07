-- CASMS pre/post-import audit, read only; save output to file. Run after V54/V204 and after V55/V205.
-- psql -X -v ON_ERROR_STOP=1 -f CASMS_Production_Readiness_Audit.sql
BEGIN READ ONLY;
SET LOCAL statement_timeout='15min';
SELECT current_database() AS database_name,current_setting('server_version') AS pg_version;
-- Row counts for all business tables without disclosing PII or secrets.
DO $$ DECLARE r record; n bigint; BEGIN
 FOR r IN SELECT schemaname,tablename FROM pg_tables WHERE schemaname='public' ORDER BY tablename LOOP
 EXECUTE format('SELECT count(*) FROM %I.%I',r.schemaname,r.tablename) INTO n;
 RAISE NOTICE 'TABLE %: % rows',r.tablename,n;
 END LOOP;
END $$;
SELECT version,description,success FROM public.flyway_schema_history ORDER BY installed_rank DESC LIMIT 5;
-- Missing descriptive/commercial data, by identifier only. Existing configured historical prices are not converted.
SELECT 'SERVICE' AS kind,service_code AS code,status::text AS status,concat_ws('; ',CASE WHEN nullif(btrim(description),'') IS NULL THEN 'DESCRIPTION_MISSING' END,CASE WHEN price IS NULL THEN 'PRICE_MISSING' END,CASE WHEN price IS NOT NULL AND currency_code IS NULL THEN 'CURRENCY_MISSING' END,CASE WHEN nullif(btrim(unit_code),'') IS NULL THEN 'UNIT_MISSING' END,CASE WHEN requires_schedule AND duration_minutes IS NULL THEN 'DURATION_MISSING' END,CASE WHEN price=0 AND can_sell_independently THEN 'FREE_SELLABILITY_REVIEW' END) AS issue FROM public."Service" WHERE nullif(btrim(description),'') IS NULL OR price IS NULL OR currency_code IS NULL OR nullif(btrim(unit_code),'') IS NULL OR (requires_schedule AND duration_minutes IS NULL) OR (price=0 AND can_sell_independently)
UNION ALL SELECT 'PRODUCT',product_code,status::text,concat_ws('; ',CASE WHEN nullif(btrim(description),'') IS NULL THEN 'DESCRIPTION_MISSING' END,CASE WHEN unit_price<=0 THEN 'REFERENCE_PRICE_REVIEW' END) FROM public."Product" WHERE nullif(btrim(description),'') IS NULL OR unit_price<=0
UNION ALL SELECT 'ACTIVITY',activity_code,status::text,concat_ws('; ',CASE WHEN nullif(btrim(description),'') IS NULL THEN 'DESCRIPTION_MISSING' END,CASE WHEN capacity IS NULL THEN 'CAPACITY_MISSING' END,CASE WHEN price IS NULL THEN 'PRICE_MISSING' END) FROM public."OnboardActivity" WHERE catalog_entry AND cruise_id IS NULL AND (nullif(btrim(description),'') IS NULL OR capacity IS NULL OR price IS NULL)
UNION ALL SELECT 'SHORE_TOUR',excursion_code,definition_status::text,concat_ws('; ',CASE WHEN nullif(btrim(e.description),'') IS NULL THEN 'DESCRIPTION_MISSING' END,CASE WHEN destination_id IS NULL THEN 'DESTINATION_MISSING' END,CASE WHEN estimated_duration_minutes IS NULL THEN 'DURATION_MISSING' END,CASE WHEN price IS NULL THEN 'PRICE_MISSING' END,CASE WHEN nullif(btrim(meeting_point),'') IS NULL OR meeting_point ILIKE '%xác nhận%' THEN 'MEETING_POINT_REVIEW' END,CASE WHEN maximum_capacity IS NULL OR minimum_participants IS NULL OR maximum_capacity<minimum_participants THEN 'CAPACITY_REVIEW' END,CASE WHEN NOT EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id) THEN 'PORT_DESTINATION_LINK_MISSING' END) FROM public."ShoreExcursion" e WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND (nullif(btrim(e.description),'') IS NULL OR destination_id IS NULL OR estimated_duration_minutes IS NULL OR price IS NULL OR nullif(btrim(meeting_point),'') IS NULL OR meeting_point ILIKE '%xác nhận%' OR maximum_capacity IS NULL OR minimum_participants IS NULL OR maximum_capacity<minimum_participants OR NOT EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id)) ORDER BY kind,code;
-- Duplicate names are review candidates, never automatic merges (different portions/providers may be intentional).
SELECT 'SERVICE' AS kind,lower(btrim(service_name)) AS normalized_name,count(*) FROM public."Service" GROUP BY lower(btrim(service_name)) HAVING count(*)>1
UNION ALL SELECT 'PRODUCT',lower(btrim(product_name)),count(*) FROM public."Product" GROUP BY lower(btrim(product_name)) HAVING count(*)>1
UNION ALL SELECT 'SUPPLIER',lower(btrim(supplier_name)),count(*) FROM public."Supplier" GROUP BY lower(btrim(supplier_name)) HAVING count(*)>1;
-- Detect remaining demo master records, not transactional/customer data.
SELECT 'SERVICE' AS kind,service_code AS code,status::text FROM public."Service" WHERE service_code ILIKE 'DEMO-%' UNION ALL SELECT 'PRODUCT',product_code,status::text FROM public."Product" WHERE product_code ILIKE 'DEMO-%' UNION ALL SELECT 'ACTIVITY',activity_code,status::text FROM public."OnboardActivity" WHERE activity_code ILIKE 'DEMO-%' AND catalog_entry UNION ALL SELECT 'SHORE',excursion_code,definition_status::text FROM public."ShoreExcursion" WHERE excursion_code ILIKE 'DEMO-%' AND cruise_stop_id IS NULL UNION ALL SELECT 'PACKAGE',package_code,status::text FROM public."TourPackage" WHERE package_code ILIKE 'DEMO-%';
SELECT supplier_id,supplier_name,supplier_type,status,verification_status FROM public."Supplier" WHERE supplier_type IN ('CASMS_SIMULATION_ONLY','UNRESOLVED_SOURCE','INTERNAL_FLEET','INTERNAL_SHIP') OR status='ACTIVE' AND verification_status<>'VERIFIED';
SELECT p.port_code,p.status,count(f.port_fee_id) FILTER (WHERE f.passenger_scope='CRUISE_PASSENGER' AND f.active) AS active_cruise_fee_rows FROM public."Port" p LEFT JOIN public."PortPassengerFeeCatalog" f ON f.port_id=p.port_id AND f.effective_from<=current_date AND (f.effective_to IS NULL OR f.effective_to>current_date) GROUP BY p.port_code,p.status HAVING count(DISTINCT (f.traffic_scope,f.charge_event)) FILTER(WHERE f.passenger_scope='CRUISE_PASSENGER' AND f.active)<4;
SELECT country_code,tax_code,rate,effective_from,effective_to,source_ref FROM public."TaxRateCatalog" WHERE active ORDER BY country_code,tax_code,effective_from;
SELECT document_code,version,status,effective_from,effective_to FROM public."RegulationDocumentVersion" ORDER BY document_code,version;
SELECT count(*) AS unresolved_shore_provider FROM public."ShoreExcursion" e JOIN public."Supplier" s USING(supplier_id) WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND (s.status<>'ACTIVE' OR s.verification_status<>'VERIFIED' OR s.supplier_type IN ('CASMS_SIMULATION_ONLY','UNRESOLVED_SOURCE'));
-- Additional post-import checks without assuming new tables exist in pre-import database.
DO $$ DECLARE r record; BEGIN
 IF to_regclass('public."SupplierMenu"') IS NOT NULL THEN
 FOR r IN EXECUTE 'SELECT m.menu_code,m.status,count(i.menu_item_id) AS n FROM public."SupplierMenu" m LEFT JOIN public."SupplierMenuItem" i USING(menu_id) GROUP BY m.menu_code,m.status ORDER BY m.menu_code' LOOP RAISE NOTICE 'MENU % % items=%',r.menu_code,r.status,r.n; END LOOP;
 FOR r IN EXECUTE 'SELECT p.product_code,count(DISTINCT m.supplier_id) AS providers,min(i.reference_sale_price_vnd) AS low,max(i.reference_sale_price_vnd) AS high FROM public."SupplierMenuItem" i JOIN public."SupplierMenu" m USING(menu_id) JOIN public."Product" p USING(product_id) GROUP BY p.product_code HAVING count(DISTINCT m.supplier_id)>1 AND min(i.reference_sale_price_vnd)<>max(i.reference_sale_price_vnd) ORDER BY p.product_code' LOOP RAISE NOTICE 'MULTI_VENDOR_PRICE % providers=% min=% max=%',r.product_code,r.providers,r.low,r.high; END LOOP;
 END IF;
 IF to_regclass('public."SupplierWorkforceTeam"') IS NOT NULL THEN
 FOR r IN EXECUTE 'SELECT t.team_code,t.status,t.planned_headcount,count(m.member_id) AS roster_count FROM public."SupplierWorkforceTeam" t LEFT JOIN public."SupplierWorkforceTeamMember" m USING(team_id) GROUP BY t.team_code,t.status,t.planned_headcount ORDER BY t.team_code' LOOP RAISE NOTICE 'TEAM % % reference=% roster=%',r.team_code,r.status,r.planned_headcount,r.roster_count; END LOOP;
 END IF;
END $$;
ROLLBACK;
