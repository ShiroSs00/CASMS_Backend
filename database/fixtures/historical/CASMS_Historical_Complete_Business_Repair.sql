-- =============================================================================
-- CASMS — LIVE-LINKED IN-PLACE HISTORICAL BUSINESS RECONSTRUCTION GUARD & SPEC
-- Dataset: CASMS-HIST-2026-06-11 (June–November 2026, 12 COMPLETED Cruises)
-- Manifest: database/fixtures/historical/CASMS_Live_Scenario_Manifest.json
--           SHA-256: 47dee0051aab151e84bd80cf7b8ed23eae23d193ed413053b075059c833feb55
-- Budget:   database/fixtures/historical/CASMS_Live_Voyage_Budget_Candidates.csv
--           SHA-256: 7528ba1642846776552f1cbe947fead15577888b11a138511b3b99166882b8ca
--
-- EXECUTION BOUNDARY:
--   1. This SQL file is the deterministic, read-only preflight/reference guard
--      bound by SHA-256 into HistoricalIntegrityRepairService.buildRepairPlan().
--   2. Complex domain mutations (ShipTypeService.provisionForHistoricalReconstruction,
--      12 distinct Trip/TripScheduleVersion routes, in-place Cruise/Itinerary/Stop/
--      DestinationVisit/Program/Supply/POS/Insurance/FarePackage/SaleTerms/Guidance/
--      Regulation reconstruction, CruiseMainflowService.planSnapshotForArchival, and
--      in-transaction verifyRepair()) execute atomically via the Spring Boot runner:
--        --casms.historical.import.mode=repair-r1-plan
--        --casms.historical.import.mode=repair-r1-apply (requires approved planHash)
--        --casms.historical.import.mode=repair-r1-verify
--   3. NEVER execute raw unguarded SQL to bypass domain provisioning, immutable
--      snapshots, advisory locks, TLS, or owner planHash approval.
-- =============================================================================
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '120s';
SET LOCAL TIME ZONE 'Asia/Ho_Chi_Minh';

DO $preflight$
DECLARE
    v_target_count   int;
    v_lineage_count  int;
    v_cruise_count   int;
    v_missing_ports  int;
    v_missing_svcs   int;
    v_missing_acts   int;
    v_missing_excs   int;
    v_gross_fare     bigint;
    v_onboard_net    bigint;
    v_wf_cost        bigint;
BEGIN
    -- 1. Target isolation guard (must be QA, DEMO, or RECOVERY; never PRODUCTION)
    SELECT count(*) INTO v_target_count
    FROM public.casms_target_identity
    WHERE environment_classification IN ('QA', 'DEMO', 'RECOVERY')
      AND NULLIF(btrim(target_database_id), '') IS NOT NULL
      AND NULLIF(btrim(isolated_target_marker), '') IS NOT NULL;
    IF v_target_count <> 1 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: target identity missing or classified as PRODUCTION (valid rows=%)', v_target_count;
    END IF;

    -- 2. Flyway lineage guard (LEGACY_V214 or NATIVE_V64)
    SELECT count(*) INTO v_lineage_count
    FROM public.flyway_schema_history
    WHERE success
      AND ((version = '214' AND script = 'V214__supplier_workforce_service_packages.sql' AND checksum = 609709580)
        OR (version = '64'  AND script = 'V64__supplier_workforce_service_packages.sql'));
    IF v_lineage_count <> 1 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: expected LEGACY_V214 or NATIVE_V64 lineage, found %', v_lineage_count;
    END IF;

    -- 3. In-place 12 historical COMPLETED cruises guard
    SELECT count(*) INTO v_cruise_count
    FROM casms_history_input.import_journal j
    JOIN public."Cruise" c ON c.cruise_id = j.domain_id
    WHERE j.dataset_id = 'CASMS-HIST-2026-06-11'
      AND j.entity_type = 'CRUISE'
      AND c.status::text = 'COMPLETED';
    IF v_cruise_count <> 12 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: expected 12 existing COMPLETED historical cruises in place, found %', v_cruise_count;
    END IF;

    -- 4. Master ShipType (conquest) and CenLaVi (SH-1359) guard
    IF NOT EXISTS (
        SELECT 1 FROM public."ShipType"
        WHERE ship_type_id = '5ab66a15-dfbb-41a6-af4d-a743da303315'::uuid AND active
    ) THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: active Conquest ShipType 5ab66a15-dfbb-41a6-af4d-a743da303315 not found';
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM public."Ship"
        WHERE ship_id = 'd70766e1-1922-47d2-9705-03286e7fefb3'::uuid AND ship_code = 'SH-1359'
    ) THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: CenLaVi ship SH-1359 not found';
    END IF;

    -- 5. All 10 live master ports referenced by the 12 scenarios
    SELECT count(*) INTO v_missing_ports
    FROM (VALUES
        ('b1000000-0000-0000-0000-000000000007'::uuid, 'VNHLG'),
        ('b1000000-0000-0000-0000-000000000008'::uuid, 'VNHPH'),
        ('b1000000-0000-0000-0000-000000000009'::uuid, 'VNDAD'),
        ('b1000000-0000-0000-0000-000000000011'::uuid, 'VNSGN'),
        ('b1000000-0000-0000-0000-000000000012'::uuid, 'VNVUT'),
        ('b1000000-0000-0000-0000-000000000014'::uuid, 'VNNHA'),
        ('b1000000-0000-0000-0000-000000000015'::uuid, 'VNHUE'),
        ('b1000000-0000-0000-0000-000000000019'::uuid, 'VNCAM'),
        ('b1000000-0000-0000-0000-000000000021'::uuid, 'VNUIH'),
        ('b1000000-0000-0000-0000-000000000022'::uuid, 'VNCNA')
    ) AS req(port_id, port_code)
    LEFT JOIN public."Port" p ON p.port_id = req.port_id AND p.port_code = req.port_code AND p.status::text = 'ACTIVE'
    WHERE p.port_id IS NULL;
    IF v_missing_ports <> 0 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: % required master ports missing or inactive', v_missing_ports;
    END IF;

    -- 6. All 14 live master services
    SELECT count(*) INTO v_missing_svcs
    FROM (VALUES
        ('530d944c-555d-513d-b04c-2108cb076d72'::uuid, 'MD-SVC-001'),
        ('25b7dc4b-8061-547d-9851-964651300c73'::uuid, 'MD-SVC-002'),
        ('eda1341d-b8ee-5747-9f1a-d35a8271d3cb'::uuid, 'MD-SVC-006'),
        ('851216a7-410a-5eca-aa32-2e6ff48009b9'::uuid, 'MD-SVC-009'),
        ('3616525f-9f79-5b6f-a560-804cb1b1043e'::uuid, 'MD-SVC-011'),
        ('41f26055-e7c8-5409-963e-b87a12f9835a'::uuid, 'MD-SVC-015'),
        ('f04ba571-9f38-5132-8ff5-dd739194d933'::uuid, 'MD-SVC-019'),
        ('f19ed59c-dc45-54de-8c40-d273977cbc95'::uuid, 'MD-SVC-023'),
        ('6b1fd783-8e45-50bc-bb8c-6844f4d021d7'::uuid, 'MD-SVC-024'),
        ('ff6a83d7-81b6-5a60-adaa-e05a8fb87349'::uuid, 'MD-SVC-025'),
        ('9b71fbbb-951c-54ea-a8ca-c2c0e4000eca'::uuid, 'MD-SVC-026'),
        ('6cd0fa83-106e-505f-894c-100a51f267ba'::uuid, 'MD-SVC-035'),
        ('d4d6d401-dadb-58c9-8ac6-09fa37858c42'::uuid, 'OP-SVC-001'),
        ('d7d617f6-1b60-5133-bc46-96562d571201'::uuid, 'OP-SVC-003')
    ) AS req(service_id, service_code)
    LEFT JOIN public."Service" s ON s.service_id = req.service_id AND s.service_code = req.service_code AND s.status::text = 'ACTIVE'
    WHERE s.service_id IS NULL;
    IF v_missing_svcs <> 0 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: % required master services missing or inactive', v_missing_svcs;
    END IF;

    -- 7. All 8 live activity catalog definitions
    SELECT count(*) INTO v_missing_acts
    FROM (VALUES
        ('49eb1bba-5b43-5954-8b3f-09fe4b078a87'::uuid, 'MD-ACT-001'),
        ('fb31995f-853e-5fd2-a9e4-e36195e8cfc2'::uuid, 'MD-ACT-002'),
        ('97759043-ca69-5506-b9d3-58f7dbc06b0c'::uuid, 'MD-ACT-003'),
        ('c9fe2d34-f09d-5b15-8b45-dc6be36a6111'::uuid, 'MD-ACT-007'),
        ('730bd8ea-36b9-5bd2-b364-847ba2018929'::uuid, 'MD-ACT-008'),
        ('2449519b-cbda-5354-b94b-1b1c897b0ed6'::uuid, 'MD-ACT-014'),
        ('e0dd99f5-a931-5f8f-9479-6b79717d7328'::uuid, 'OP-ACT-003'),
        ('b9135785-58c9-5396-9453-1b2e8716d173'::uuid, 'OP-ACT-005')
    ) AS req(activity_id, activity_code)
    LEFT JOIN public."OnboardActivity" a ON a.onboard_activity_id = req.activity_id AND a.activity_code = req.activity_code AND a.catalog_entry
    WHERE a.onboard_activity_id IS NULL;
    IF v_missing_acts <> 0 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: % required activity catalog definitions missing', v_missing_acts;
    END IF;

    -- 8. All 10 live shore excursion catalog definitions
    SELECT count(*) INTO v_missing_excs
    FROM (VALUES
        ('4d3570d4-d663-5483-9a25-77ad59807ce7'::uuid, 'MD-EX-001'),
        ('097e9a7e-3d06-5f84-8be9-2c19fd27d41f'::uuid, 'MD-EX-002'),
        ('93ea5d54-4d4b-55ac-b3e4-1e399d50b126'::uuid, 'MD-EX-004'),
        ('6f8ae1c6-872c-524f-b30e-25eafb87f91e'::uuid, 'MD-EX-007'),
        ('16782865-c6c3-58cc-b30b-8217de828b54'::uuid, 'MD-EX-010'),
        ('a2ff6d9d-9e9e-59bf-a593-584e41dd7a54'::uuid, 'MD-EX-014'),
        ('eaab5ca5-c1d4-559f-8a5c-474a672b75fc'::uuid, 'MD-EX-015'),
        ('4c395bca-1565-55c5-a00f-479afa644b5c'::uuid, 'MD-EX-017'),
        ('385de189-5903-57da-ad7a-6229400e8938'::uuid, 'MD-EX-018'),
        ('4a583aad-a124-5f9f-b7dd-4c219268b060'::uuid, 'MD-EX-020')
    ) AS req(exc_id, exc_code)
    LEFT JOIN public."ShoreExcursion" e ON e.shore_excursion_id = req.exc_id AND e.excursion_code = req.exc_code AND e.cruise_stop_id IS NULL AND e.definition_status = 'ACTIVE'
    WHERE e.shore_excursion_id IS NULL;
    IF v_missing_excs <> 0 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: % required excursion definitions missing', v_missing_excs;
    END IF;

    -- 9. Preserve canonical financial baseline (7,068,000,000 gross fare; 214,495,000 onboard net; 1,160,800,000 workforce cost)
    SELECT COALESCE(SUM(b.agreed_fare_amount)::bigint, 0) INTO v_gross_fare
    FROM public."Booking" b
    JOIN casms_history_input.import_journal j ON j.domain_id = b.booking_id
    WHERE j.dataset_id = 'CASMS-HIST-2026-06-11' AND j.entity_type = 'BOOKING' AND b.booking_status = 'Confirmed';

    SELECT COALESCE(SUM(CASE WHEN t.transaction_type::text = 'CHARGE' THEN t.amount ELSE -t.amount END)::bigint, 0) INTO v_onboard_net
    FROM public."OnboardTransaction" t
    JOIN casms_history_input.import_journal j ON j.domain_id = t.transaction_id
    WHERE j.dataset_id = 'CASMS-HIST-2026-06-11' AND j.entity_type = 'ONBOARD_TX';

    SELECT COALESCE(SUM(cl.estimated_vnd)::bigint, 0) INTO v_wf_cost
    FROM public."CruiseCostLine" cl
    JOIN casms_history_input.import_journal j ON j.domain_id = cl.cost_line_id
    WHERE j.dataset_id = 'CASMS-HIST-2026-06-11' AND j.entity_type = 'WORKFORCE_COST_LINE';

    IF v_gross_fare <> 7068000000 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: confirmed gross fare mismatch (expected 7068000000, got %)', v_gross_fare;
    END IF;
    IF v_onboard_net <> 214495000 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: onboard net mismatch (expected 214495000, got %)', v_onboard_net;
    END IF;
    IF v_wf_cost <> 1160800000 THEN
        RAISE EXCEPTION 'PREFLIGHT_BLOCKED: existing workforce cost mismatch (expected 1160800000, got %)', v_wf_cost;
    END IF;
END;
$preflight$;

SELECT 'CASMS_LIVE_RECONSTRUCTION_PREFLIGHT_PASS' AS status,
       current_database() AS database_name,
       now() AT TIME ZONE 'Asia/Ho_Chi_Minh' AS checked_at_vn;

ROLLBACK;
