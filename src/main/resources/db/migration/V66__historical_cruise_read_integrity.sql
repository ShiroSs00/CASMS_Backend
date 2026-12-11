-- Candidate forward migration V66 / V216. Same SQL for both lineages.
-- Run within Flyway's PostgreSQL transaction, AFTER the applied V65/V215 lineage is reconciled.
-- Scope = exact UUID + code + completed voyage + matching source trip/version + all three source/actual ports.
-- Fresh database: no matching voyages means no-op. Partial/mismatched voyages are reported by audit, not guessed.
CREATE TEMP TABLE casms_get_cruise_expected (cruise_id uuid PRIMARY KEY,cruise_code text,trip_code text,dep_port uuid,transit_port uuid,ret_port uuid,route_type text) ON COMMIT DROP;
INSERT INTO casms_get_cruise_expected VALUES
('559d4ec2-3b01-4565-9615-3bb6a7cb0a88'::uuid,'HIST-26H-01','SIM26-TR-26H-01','b1000000-0000-0000-0000-000000000007'::uuid,'b1000000-0000-0000-0000-000000000008'::uuid,'b1000000-0000-0000-0000-000000000007'::uuid,'ROUND_TRIP'),
('92b35cc4-3b55-4f88-b091-86434f91e751'::uuid,'HIST-26H-02','SIM26-TR-26H-02','b1000000-0000-0000-0000-000000000008'::uuid,'b1000000-0000-0000-0000-000000000007'::uuid,'b1000000-0000-0000-0000-000000000008'::uuid,'ROUND_TRIP'),
('e8cdbf6b-b8ba-45c3-883f-4658408c489b'::uuid,'HIST-26H-03','SIM26-TR-26H-03','b1000000-0000-0000-0000-000000000009'::uuid,'b1000000-0000-0000-0000-000000000015'::uuid,'b1000000-0000-0000-0000-000000000009'::uuid,'ROUND_TRIP'),
('1f2191ce-edb5-4b19-8652-bf3dd3e8c1cd'::uuid,'HIST-26H-04','SIM26-TR-26H-04','b1000000-0000-0000-0000-000000000015'::uuid,'b1000000-0000-0000-0000-000000000009'::uuid,'b1000000-0000-0000-0000-000000000015'::uuid,'ROUND_TRIP'),
('74e95d2f-a8f8-41a5-ad04-41411b34f96c'::uuid,'HIST-26H-05','SIM26-TR-26H-05','b1000000-0000-0000-0000-000000000014'::uuid,'b1000000-0000-0000-0000-000000000022'::uuid,'b1000000-0000-0000-0000-000000000014'::uuid,'ROUND_TRIP'),
('882c49a2-8f67-4af7-b5e8-1baa1d2e825c'::uuid,'HIST-26H-06','SIM26-TR-26H-06','b1000000-0000-0000-0000-000000000022'::uuid,'b1000000-0000-0000-0000-000000000014'::uuid,'b1000000-0000-0000-0000-000000000022'::uuid,'ROUND_TRIP'),
('b711cbe6-618d-4a89-b879-261c5cbc1525'::uuid,'HIST-26H-07','SIM26-TR-26H-07','b1000000-0000-0000-0000-000000000011'::uuid,'b1000000-0000-0000-0000-000000000012'::uuid,'b1000000-0000-0000-0000-000000000011'::uuid,'ROUND_TRIP'),
('ff29a9e5-efff-4b34-a508-475f83d52318'::uuid,'HIST-26H-08','SIM26-TR-26H-08','b1000000-0000-0000-0000-000000000012'::uuid,'b1000000-0000-0000-0000-000000000011'::uuid,'b1000000-0000-0000-0000-000000000012'::uuid,'ROUND_TRIP'),
('a7270983-3e0c-425a-b47e-0cfe09cec921'::uuid,'HIST-26H-09','SIM26-TR-26H-09','b1000000-0000-0000-0000-000000000021'::uuid,'b1000000-0000-0000-0000-000000000014'::uuid,'b1000000-0000-0000-0000-000000000021'::uuid,'ROUND_TRIP'),
('97d8c705-344b-42aa-88b1-4675f33b982e'::uuid,'HIST-26H-10','SIM26-TR-26H-10','b1000000-0000-0000-0000-000000000014'::uuid,'b1000000-0000-0000-0000-000000000021'::uuid,'b1000000-0000-0000-0000-000000000014'::uuid,'ROUND_TRIP'),
('c3ec6473-88c5-4f64-bb56-8b1fc8f6a418'::uuid,'HIST-26H-11','SIM26-TR-26H-11','b1000000-0000-0000-0000-000000000019'::uuid,'b1000000-0000-0000-0000-000000000007'::uuid,'b1000000-0000-0000-0000-000000000008'::uuid,'ONE_WAY'),
('ae307631-b74e-4d82-a463-ee6826326979'::uuid,'HIST-26H-12','SIM26-TR-26H-12','b1000000-0000-0000-0000-000000000022'::uuid,'b1000000-0000-0000-0000-000000000014'::uuid,'b1000000-0000-0000-0000-000000000021'::uuid,'ONE_WAY');
CREATE TEMP TABLE casms_get_cruise_scope ON COMMIT DROP AS
SELECT e.*,c.source_trip_id,c.source_version_id,i.itinerary_id
FROM casms_get_cruise_expected e
JOIN public."Cruise" c ON c.cruise_id=e.cruise_id AND c.cruise_code=e.cruise_code AND c.status::text='COMPLETED'
JOIN public."Trip" t ON t.trip_id=c.source_trip_id AND t.trip_code=e.trip_code AND t.duration_days=2 AND t.duration_nights=1
JOIN public."TripScheduleVersion" v ON v.version_id=c.source_version_id AND v.trip_id=t.trip_id AND v.version_number=1 AND v.status::text='PUBLISHED'
JOIN public."Itinerary" i ON i.cruise_id=c.cruise_id
WHERE c.departure_port_id=e.dep_port AND c.return_port_id=e.ret_port
 AND (SELECT count(*) FROM public."Itinerary" x WHERE x.cruise_id=c.cruise_id)=1
 AND (SELECT count(*) FROM public."CruiseStop" s WHERE s.itinerary_id=i.itinerary_id)=3
 AND (SELECT count(*) FROM public."TripPlanStop" s WHERE s.version_id=v.version_id)=3
 AND (SELECT count(*) FROM public."CruiseStop" s JOIN public."TripPlanStop" ts ON ts.stop_id=s.source_stop_id AND ts.version_id=v.version_id AND ts.stop_order=s.stop_order AND ts.port_id=s.port_id WHERE s.itinerary_id=i.itinerary_id AND s.port_id=CASE s.stop_order WHEN 1 THEN e.dep_port WHEN 2 THEN e.transit_port WHEN 3 THEN e.ret_port END)=3
 AND (SELECT count(DISTINCT s.stop_order) FROM public."CruiseStop" s WHERE s.itinerary_id=i.itinerary_id)=3;
DO $$ BEGIN RAISE NOTICE 'CASMS GET repair verified manifest scope: % of 12 (zero expected on fresh DB)',(SELECT count(*) FROM casms_get_cruise_scope); END $$;
-- Repair only known legacy literals; no invalid unknown enum is guessed.
UPDATE public."Trip" t SET duration_group='SHORT',updated_at=NOW() FROM casms_get_cruise_scope x WHERE t.trip_id=x.source_trip_id AND t.duration_group::text='SHORT_2D1N';
UPDATE public."Trip" t SET status='READY',updated_at=NOW() FROM casms_get_cruise_scope x WHERE t.trip_id=x.source_trip_id AND t.status::text='PUBLISHED';
UPDATE public."Trip" t SET trip_type='ROUND_TRIP',updated_at=NOW() FROM casms_get_cruise_scope x WHERE t.trip_id=x.source_trip_id AND x.route_type='ROUND_TRIP' AND t.trip_type::text IN ('COASTAL','ONE_WAY');
UPDATE public."Trip" t SET trip_type='ONE_WAY',updated_at=NOW() FROM casms_get_cruise_scope x WHERE t.trip_id=x.source_trip_id AND x.route_type='ONE_WAY' AND t.trip_type::text IN ('COASTAL','ROUND_TRIP');
-- The reconstructed itinerary still carries the copied route type; synchronize only derived type.
-- Separate literals support both varchar and PostgreSQL enum columns. Do not rewrite approval history.
UPDATE public."Itinerary" i SET itinerary_type='ROUND_TRIP',updated_at=NOW() FROM casms_get_cruise_scope x WHERE i.itinerary_id=x.itinerary_id AND x.route_type='ROUND_TRIP' AND i.itinerary_type::text='ONE_WAY';
UPDATE public."Itinerary" i SET itinerary_type='ONE_WAY',updated_at=NOW() FROM casms_get_cruise_scope x WHERE i.itinerary_id=x.itinerary_id AND x.route_type='ONE_WAY' AND i.itinerary_type::text='ROUND_TRIP';
-- Add only provable missing port identity to existing snapshots; preserve captured text, timestamp and all other keys.
UPDATE public."Itinerary" i SET departure_port_facts=jsonb_set(i.departure_port_facts,'{portId}',to_jsonb(x.dep_port),true),updated_at=NOW()
FROM casms_get_cruise_scope x JOIN public."Port" p ON p.port_id=x.dep_port WHERE i.itinerary_id=x.itinerary_id AND jsonb_typeof(i.departure_port_facts)='object' AND i.departure_port_facts->>'portId' IS NULL AND i.departure_port_facts->>'portCode'=p.port_code;
UPDATE public."Itinerary" i SET return_port_facts=jsonb_set(i.return_port_facts,'{portId}',to_jsonb(x.ret_port),true),updated_at=NOW()
FROM casms_get_cruise_scope x JOIN public."Port" p ON p.port_id=x.ret_port WHERE i.itinerary_id=x.itinerary_id AND jsonb_typeof(i.return_port_facts)='object' AND i.return_port_facts->>'portId' IS NULL AND i.return_port_facts->>'portCode'=p.port_code;
UPDATE public."CruiseStop" s SET port_facts=jsonb_set(s.port_facts,'{portId}',to_jsonb(s.port_id),true)
FROM casms_get_cruise_scope x,public."Port" p WHERE s.itinerary_id=x.itinerary_id AND p.port_id=s.port_id AND jsonb_typeof(s.port_facts)='object' AND s.port_facts->>'portId' IS NULL AND s.port_facts->>'portCode'=p.port_code;
UPDATE public."TripPlanStop" s SET port_facts=jsonb_set(s.port_facts,'{portId}',to_jsonb(s.port_id),true)
FROM casms_get_cruise_scope x,public."Port" p WHERE s.version_id=x.source_version_id AND p.port_id=s.port_id AND jsonb_typeof(s.port_facts)='object' AND s.port_facts->>'portId' IS NULL AND s.port_facts->>'portCode'=p.port_code;
-- V65/V215 and the new writer label stop 1 DEPARTURE but use planned_arrival (06:00 instead of 10:00).
-- Fix only already canonical single-element, explicitly synthetic evidence, not safety status or verification timestamps.
UPDATE public."CruiseStop" s SET port_window_evidence=jsonb_set(s.port_window_evidence,'{0,evaluatedLocalDateTime}',to_jsonb(to_char(s.planned_departure AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYY-MM-DD"T"HH24:MI:SS')),true)
FROM casms_get_cruise_scope x WHERE s.itinerary_id=x.itinerary_id AND s.stop_order=1 AND s.planned_departure IS NOT NULL
 AND jsonb_typeof(s.port_window_evidence)='array'
 AND jsonb_array_length(CASE WHEN jsonb_typeof(s.port_window_evidence)='array' THEN s.port_window_evidence ELSE '[]'::jsonb END)=1
 AND s.port_window_evidence->0->>'movementType'='DEPARTURE' AND s.port_window_evidence->0->>'code'='PORT_WINDOW_CONFIRMED'
 AND s.port_window_evidence->0->>'sourceReference'='SYNTHETIC_HISTORICAL_RECONSTRUCTION:CASMS-HIST-2026-06-11-LIVE-RECONSTRUCTION-V1'
 AND s.port_window_evidence->0->>'portTimeZoneId'='Asia/Ho_Chi_Minh'
 AND s.port_window_evidence->0->>'evaluatedLocalDateTime' IS DISTINCT FROM to_char(s.planned_departure AT TIME ZONE 'Asia/Ho_Chi_Minh','YYYY-MM-DD"T"HH24:MI:SS');
-- Intentionally not changed: immutable review snapshots/events, source content hash/revision, financial records,
-- supplier safety evidence, route dates, booking/passenger/cabin IDs. Resolve any remaining mismatches via canonical domain service and evidence.

-- R07: Remove exact obsolete supplier-owned Captain / Tour Guide options from internal EmployeeProfileOption
DELETE FROM public."EmployeeProfileOption"
WHERE lower(btrim(position)) IN (
    'captain',
    'thuyền trưởng',
    'tour guide',
    'tour_guide',
    'hướng dẫn viên',
    'hướng dẫn viên du lịch'
);