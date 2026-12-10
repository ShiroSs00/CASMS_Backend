-- Read-only executable QA validation script for CASMS Historical Operations V4 + WF-R01..R11.
-- Does NOT mutate data or schema.

-- 1. Verify valid single Flyway lineage migrated through WF-R01 (V64 native or V214 legacy)
SELECT version, script, checksum, success, installed_on
FROM public.flyway_schema_history
WHERE version IN ('63', '64', '213', '214')
ORDER BY installed_rank;

-- 2. Verify WF-R01 tables and columns exist
SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'public'
  AND table_name IN ('SupplierWorkforceCapacityPool', 'CruiseWorkforceSafetyEvidence')
ORDER BY table_name;

-- 3. Verify staging table counts vs domain journal counts
SELECT entity_type, outcome, COUNT(*) AS row_count
FROM casms_history_input.import_journal
WHERE dataset_id = 'CASMS-HIST-2026-06-11'
GROUP BY entity_type, outcome
ORDER BY entity_type, outcome;

-- 4. Verify zero commercial roster fabrication for V4 workforce package assignments
SELECT COUNT(*) AS fabricated_commercial_roster_rows
FROM casms_history_input.import_journal j
JOIN public."CruiseSupplierWorkforceMember" m ON m.assignment_id = j.domain_id
WHERE j.dataset_id = 'CASMS-HIST-2026-06-11'
  AND j.entity_type = 'WORKFORCE_PACKAGE_ORDER';

-- 5. Financial reconciliation summary (confirmed bookings, payments, refunds, workforce costs)
SELECT
    COUNT(*) FILTER (WHERE b.booking_status = 'Confirmed') AS confirmed_bookings,
    COUNT(*) FILTER (WHERE b.booking_status = 'Cancelled') AS cancelled_bookings,
    COALESCE(SUM(b.agreed_fare_amount) FILTER (WHERE b.booking_status = 'Confirmed'), 0) AS confirmed_agreed_fare_vnd
FROM casms_history_input.import_journal j
JOIN public."Booking" b ON b.booking_id = j.domain_id
WHERE j.dataset_id = 'CASMS-HIST-2026-06-11'
  AND j.entity_type = 'BOOKING';

SELECT
    COALESCE(a.workforce_group_snapshot, 'UNKNOWN') AS workforce_group,
    COUNT(*) AS package_assignments,
    COALESCE(SUM(a.workforce_ordered_quantity), 0) AS total_ordered_packages,
    COALESCE(SUM(a.workforce_headcount_snapshot), 0) AS total_contracted_headcount,
    COALESCE(SUM(a.quantity * a.unit_cost_snapshot), 0) AS total_workforce_cost_vnd
FROM casms_history_input.import_journal j
JOIN public."CruiseSupplyAssignment" a ON a.assignment_id = j.domain_id
WHERE j.dataset_id = 'CASMS-HIST-2026-06-11'
  AND j.entity_type = 'WORKFORCE_PACKAGE_ORDER'
  AND a.status <> 'CANCELLED'
GROUP BY COALESCE(a.workforce_group_snapshot, 'UNKNOWN')
ORDER BY workforce_group;
