-- CASMS live/QA source readiness check (read-only). No domain writes, DDL, or external side effects.
-- Generated from the 35 COPY blocks of V4.1, SHA256 b75f22c951efaaf346146966a81e0ffb41ce1830596f0a0fa6c231d115b9adcc.
-- Works before V214: optional workforce tables checked via to_regclass rather than selected directly.
-- This is a diagnostic, not an authorization or importer. Run with psql -X -v ON_ERROR_STOP=1 -f <file>.
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL statement_timeout = '30s';
SET LOCAL TIME ZONE 'Asia/Ho_Chi_Minh';
WITH voyages(voyage_key,ship_id,route_id,dep,ret,pax,rooms) AS (VALUES
('26H-01','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'d42b7995-8ee8-45f1-ab10-f15e49462441'::uuid,'2026-06-08T10:00:00+07:00'::timestamptz,'2026-06-09T22:00:00+07:00'::timestamptz,300,160),
('26H-02','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'6e48faf9-68fc-429d-bae4-3dddc553c34d'::uuid,'2026-06-22T10:00:00+07:00'::timestamptz,'2026-06-23T22:00:00+07:00'::timestamptz,360,190),
('26H-03','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'d42b7995-8ee8-45f1-ab10-f15e49462441'::uuid,'2026-07-08T10:00:00+07:00'::timestamptz,'2026-07-09T22:00:00+07:00'::timestamptz,420,220),
('26H-04','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'6e48faf9-68fc-429d-bae4-3dddc553c34d'::uuid,'2026-07-22T10:00:00+07:00'::timestamptz,'2026-07-23T22:00:00+07:00'::timestamptz,480,250),
('26H-05','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'d42b7995-8ee8-45f1-ab10-f15e49462441'::uuid,'2026-08-08T10:00:00+07:00'::timestamptz,'2026-08-09T22:00:00+07:00'::timestamptz,500,260),
('26H-06','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'6e48faf9-68fc-429d-bae4-3dddc553c34d'::uuid,'2026-08-22T10:00:00+07:00'::timestamptz,'2026-08-23T22:00:00+07:00'::timestamptz,420,220),
('26H-07','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'d42b7995-8ee8-45f1-ab10-f15e49462441'::uuid,'2026-09-08T10:00:00+07:00'::timestamptz,'2026-09-09T22:00:00+07:00'::timestamptz,360,190),
('26H-08','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'6e48faf9-68fc-429d-bae4-3dddc553c34d'::uuid,'2026-09-22T10:00:00+07:00'::timestamptz,'2026-09-23T22:00:00+07:00'::timestamptz,480,250),
('26H-09','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'d42b7995-8ee8-45f1-ab10-f15e49462441'::uuid,'2026-10-08T10:00:00+07:00'::timestamptz,'2026-10-09T22:00:00+07:00'::timestamptz,500,260),
('26H-10','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'6e48faf9-68fc-429d-bae4-3dddc553c34d'::uuid,'2026-10-22T10:00:00+07:00'::timestamptz,'2026-10-23T22:00:00+07:00'::timestamptz,480,250),
('26H-11','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'d42b7995-8ee8-45f1-ab10-f15e49462441'::uuid,'2026-11-08T10:00:00+07:00'::timestamptz,'2026-11-09T22:00:00+07:00'::timestamptz,420,220),
('26H-12','d70766e1-1922-47d2-9705-03286e7fefb3'::uuid,'6e48faf9-68fc-429d-bae4-3dddc553c34d'::uuid,'2026-11-22T10:00:00+07:00'::timestamptz,'2026-11-23T22:00:00+07:00'::timestamptz,360,190)
), room_need(voyage_key,cabin_type,rooms) AS (VALUES
('26H-01','BALCONY',56),
('26H-01','INTERIOR',53),
('26H-01','OCEAN_VIEW',50),
('26H-01','SUITE',1),
('26H-02','BALCONY',66),
('26H-02','INTERIOR',63),
('26H-02','OCEAN_VIEW',60),
('26H-02','SUITE',1),
('26H-03','BALCONY',77),
('26H-03','INTERIOR',72),
('26H-03','OCEAN_VIEW',69),
('26H-03','SUITE',2),
('26H-04','BALCONY',87),
('26H-04','INTERIOR',82),
('26H-04','OCEAN_VIEW',79),
('26H-04','SUITE',2),
('26H-05','BALCONY',91),
('26H-05','INTERIOR',85),
('26H-05','OCEAN_VIEW',82),
('26H-05','SUITE',2),
('26H-06','BALCONY',77),
('26H-06','INTERIOR',72),
('26H-06','OCEAN_VIEW',69),
('26H-06','SUITE',2),
('26H-07','BALCONY',66),
('26H-07','INTERIOR',63),
('26H-07','OCEAN_VIEW',60),
('26H-07','SUITE',1),
('26H-08','BALCONY',87),
('26H-08','INTERIOR',82),
('26H-08','OCEAN_VIEW',79),
('26H-08','SUITE',2),
('26H-09','BALCONY',91),
('26H-09','INTERIOR',85),
('26H-09','OCEAN_VIEW',82),
('26H-09','SUITE',2),
('26H-10','BALCONY',87),
('26H-10','INTERIOR',82),
('26H-10','OCEAN_VIEW',79),
('26H-10','SUITE',2),
('26H-11','BALCONY',77),
('26H-11','INTERIOR',72),
('26H-11','OCEAN_VIEW',69),
('26H-11','SUITE',2),
('26H-12','BALCONY',66),
('26H-12','INTERIOR',63),
('26H-12','OCEAN_VIEW',60),
('26H-12','SUITE',1)
), catalog_need(kind,code,source_rows) AS (VALUES
('PACKAGE','HIST-DINING',2660),
('SERVICE','MD-SVC-001',2588),
('SERVICE','MD-SVC-002',2588),
('SERVICE','MD-SVC-006',823),
('SERVICE','MD-SVC-009',823),
('PRODUCT','MD-PROD-001',698),
('ACTIVITY','MD-ACT-003',993)
), reqs(req_key,voyage_key,workforce_group,required_as_of) AS (VALUES
('26H-01-SHIP_CREW-REQ','26H-01','SHIP_CREW','2026-04-08T05:00:00+07:00'::timestamptz),
('26H-01-HOUSEKEEPING-REQ','26H-01','HOUSEKEEPING','2026-04-08T05:00:00+07:00'::timestamptz),
('26H-02-SHIP_CREW-REQ','26H-02','SHIP_CREW','2026-04-22T03:00:00+07:00'::timestamptz),
('26H-02-HOUSEKEEPING-REQ','26H-02','HOUSEKEEPING','2026-04-22T03:00:00+07:00'::timestamptz),
('26H-03-SHIP_CREW-REQ','26H-03','SHIP_CREW','2026-05-08T03:00:00+07:00'::timestamptz),
('26H-03-HOUSEKEEPING-REQ','26H-03','HOUSEKEEPING','2026-05-08T03:00:00+07:00'::timestamptz),
('26H-04-SHIP_CREW-REQ','26H-04','SHIP_CREW','2026-05-22T03:00:00+07:00'::timestamptz),
('26H-04-HOUSEKEEPING-REQ','26H-04','HOUSEKEEPING','2026-05-22T03:00:00+07:00'::timestamptz),
('26H-05-SHIP_CREW-REQ','26H-05','SHIP_CREW','2026-06-08T03:00:00+07:00'::timestamptz),
('26H-05-HOUSEKEEPING-REQ','26H-05','HOUSEKEEPING','2026-06-08T03:00:00+07:00'::timestamptz),
('26H-06-SHIP_CREW-REQ','26H-06','SHIP_CREW','2026-06-22T03:00:00+07:00'::timestamptz),
('26H-06-HOUSEKEEPING-REQ','26H-06','HOUSEKEEPING','2026-06-22T03:00:00+07:00'::timestamptz),
('26H-07-SHIP_CREW-REQ','26H-07','SHIP_CREW','2026-07-09T03:00:00+07:00'::timestamptz),
('26H-07-HOUSEKEEPING-REQ','26H-07','HOUSEKEEPING','2026-07-09T03:00:00+07:00'::timestamptz),
('26H-08-SHIP_CREW-REQ','26H-08','SHIP_CREW','2026-07-23T03:00:00+07:00'::timestamptz),
('26H-08-HOUSEKEEPING-REQ','26H-08','HOUSEKEEPING','2026-07-23T03:00:00+07:00'::timestamptz),
('26H-09-SHIP_CREW-REQ','26H-09','SHIP_CREW','2026-08-08T03:00:00+07:00'::timestamptz),
('26H-09-HOUSEKEEPING-REQ','26H-09','HOUSEKEEPING','2026-08-08T03:00:00+07:00'::timestamptz),
('26H-10-SHIP_CREW-REQ','26H-10','SHIP_CREW','2026-08-22T03:00:00+07:00'::timestamptz),
('26H-10-HOUSEKEEPING-REQ','26H-10','HOUSEKEEPING','2026-08-22T03:00:00+07:00'::timestamptz),
('26H-11-SHIP_CREW-REQ','26H-11','SHIP_CREW','2026-09-08T03:00:00+07:00'::timestamptz),
('26H-11-HOUSEKEEPING-REQ','26H-11','HOUSEKEEPING','2026-09-08T03:00:00+07:00'::timestamptz),
('26H-12-SHIP_CREW-REQ','26H-12','SHIP_CREW','2026-09-22T03:00:00+07:00'::timestamptz),
('26H-12-HOUSEKEEPING-REQ','26H-12','HOUSEKEEPING','2026-09-22T03:00:00+07:00'::timestamptz)
), findings AS (
 SELECT 'SCHEMA' AS category,'V64_OR_V214' AS item, CASE WHEN EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE success AND version IN ('64','214')) THEN 'PRESENT' ELSE 'BLOCKED' END AS status, 'Workforce migration' AS detail
 UNION ALL SELECT 'SCHEMA','CAPACITY_POOL',CASE WHEN to_regclass('public."SupplierWorkforceCapacityPool"') IS NULL THEN 'BLOCKED' ELSE 'PRESENT' END,'Physical table existence only'
 UNION ALL SELECT 'SCHEMA','SAFETY_EVIDENCE',CASE WHEN to_regclass('public."CruiseWorkforceSafetyEvidence"') IS NULL THEN 'BLOCKED' ELSE 'PRESENT' END,'Physical table existence only'
 UNION ALL SELECT 'VOYAGE',v.voyage_key,CASE WHEN s.ship_id IS NULL OR s.archived_at IS NOT NULL OR s.total_capacity IS NULL OR s.total_capacity<v.pax OR c.cabins<v.rooms OR coalesce(c.berths,0)<v.pax THEN 'BLOCKED' ELSE 'REFERENCE_PRESENT' END,format('ship=%s capacity=%s available_cabins=%s berths=%s required_pax=%s required_rooms=%s',v.ship_id,s.total_capacity,c.cabins,c.berths,v.pax,v.rooms) FROM voyages v LEFT JOIN public."Ship" s USING(ship_id) CROSS JOIN LATERAL (SELECT count(*) cabins,sum(capacity) berths FROM public."Cabin" c WHERE c.ship_id=v.ship_id AND c.status='AVAILABLE') c
 UNION ALL SELECT 'CABIN_TYPE',n.voyage_key||':'||n.cabin_type,CASE WHEN c.n<n.rooms THEN 'BLOCKED' ELSE 'REFERENCE_PRESENT' END,format('required=%s available=%s; exact occupancy still needs allocation',n.rooms,c.n) FROM room_need n JOIN voyages v USING(voyage_key) CROSS JOIN LATERAL (SELECT count(*) n FROM public."Cabin" c WHERE c.ship_id=v.ship_id AND c.status='AVAILABLE' AND c.cabin_type::text=n.cabin_type) c
 UNION ALL SELECT 'ROUTE',v.voyage_key,CASE WHEN c.cruise_id IS NULL OR c.departure_port_id IS NULL OR c.return_port_id IS NULL OR NOT EXISTS(SELECT 1 FROM public."Itinerary" i WHERE i.cruise_id=c.cruise_id) THEN 'BLOCKED' ELSE 'REFERENCE_ONLY' END,format('reference=%s status=%s scope=%s; no historical approval inferred',v.route_id,c.status,c.planned_scope) FROM voyages v LEFT JOIN public."Cruise" c ON c.cruise_id=v.route_id
 UNION ALL SELECT 'REQUIREMENT',r.req_key,CASE WHEN x.n=0 THEN 'BLOCKED' ELSE 'CANDIDATE_ONLY' END,format('matching effective dated ship/type/scope/pax rows=%s; role, cabin and evidence validation still required',x.n) FROM reqs r JOIN voyages v USING(voyage_key) LEFT JOIN public."Ship" s USING(ship_id) LEFT JOIN public."Cruise" c ON c.cruise_id=v.route_id CROSS JOIN LATERAL (SELECT count(*) n FROM public."ShipWorkforceRequirement" w WHERE w.status IN ('ACTIVE','APPROVED') AND (w.status='ACTIVE' OR (w.approved_at IS NOT NULL AND w.approved_at<=r.required_as_of)) AND w.effective_from<=r.required_as_of::date AND (w.effective_to IS NULL OR w.effective_to>r.required_as_of::date) AND (w.ship_id=v.ship_id OR (w.ship_id IS NULL AND w.ship_type_id=s.ship_type_id)) AND (w.traffic_scope::text='ALL' OR w.traffic_scope::text=c.planned_scope::text) AND w.max_service_passengers>=v.pax) x
 UNION ALL SELECT 'WORKFORCE_CONTRACT',v.voyage_key,CASE WHEN x.n=0 THEN 'BLOCKED' ELSE 'CANDIDATE_ONLY' END,format('active verified supplier offerings valid across service dates=%s; package status, role, scope, capacity and booking-date validity still required',x.n) FROM voyages v CROSS JOIN LATERAL (SELECT count(*) n FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" s USING(supplier_id) WHERE o.workforce_position IS NOT NULL AND o.retired_at IS NULL AND k.status='ACTIVE' AND s.status='ACTIVE' AND s.verification_status='VERIFIED' AND k.valid_from<=v.dep::date AND k.valid_to>=v.ret::date AND (o.ship_id IS NULL OR o.ship_id=v.ship_id)) x
 UNION ALL SELECT 'CATALOG',n.kind||':'||n.code,CASE WHEN x.n=0 THEN 'BLOCKED' WHEN x.n>1 THEN 'AMBIGUOUS' ELSE 'REFERENCE_PRESENT' END,format('source_rows=%s matched=%s; historical eligibility and pricing still required',n.source_rows,x.n) FROM catalog_need n CROSS JOIN LATERAL (SELECT CASE n.kind WHEN 'PACKAGE' THEN (SELECT count(*) FROM public."TourPackage" p WHERE p.package_code=n.code) WHEN 'SERVICE' THEN (SELECT count(*) FROM public."Service" s WHERE s.service_code=n.code) WHEN 'PRODUCT' THEN (SELECT count(*) FROM public."Product" p WHERE p.product_code=n.code) WHEN 'ACTIVITY' THEN (SELECT count(*) FROM public."OnboardActivity" a WHERE a.activity_code=n.code AND a.catalog_entry=true) END n) x
 UNION ALL SELECT 'POS','TARGET_SHIP_TERMINALS',CASE WHEN count(*)=0 THEN 'BLOCKED' ELSE 'REFERENCE_PRESENT' END,format('enabled terminal count=%s; area and device authorization still required',count(*)) FROM public."PosTerminal" WHERE enabled=true AND ship_id='d70766e1-1922-47d2-9705-03286e7fefb3'
 UNION ALL SELECT 'STAFF',r.role,CASE WHEN count(DISTINCT u.user_id)=0 THEN 'BLOCKED' ELSE 'CANDIDATE_ONLY' END,format('active accounts=%s; Employee eligibility, actual shift, duty and qualification checks still required',count(DISTINCT u.user_id)) FROM (VALUES ('CRUISE_MANAGER'),('OPERATIONS_MANAGER'),('SHIP_MANAGER'),('FINANCE_OFFICER'),('ACTIVITY_SERVICE_MANAGER'),('ONBOARD_STAFF'),('POS')) r(role) LEFT JOIN public."UserRole" ur ON ur.role::text=r.role LEFT JOIN public."User" u ON u.user_id=ur.user_id AND u.status='ACTIVE' GROUP BY r.role
)
SELECT category,item,status,detail FROM findings ORDER BY category,item;
COMMIT;
