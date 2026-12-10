-- BE-P0-06: Read-only executable QA source-to-domain verification SQL.
-- Compares casms_history_input baseline expectations directly against materialized domain tables.

-- 1. Full Flyway lineage check (all versions, no LIMIT truncation)
SELECT version, script, checksum, success, installed_on
FROM public.flyway_schema_history
WHERE version IN ('63', '64', '213', '214')
ORDER BY installed_rank;

-- 2. Staging vs Domain counts reconciliation
SELECT
    (SELECT COUNT(*) FROM casms_history_input.voyage) AS exp_voyages,
    (SELECT COUNT(*) FROM casms_history_input.import_journal j JOIN public."Cruise" c ON c.cruise_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='CRUISE' AND c.status='COMPLETED') AS act_completed_voyages,
    (SELECT COUNT(*) FROM casms_history_input.booking WHERE target_status='CONFIRMED') AS exp_confirmed_bookings,
    (SELECT COUNT(*) FROM casms_history_input.import_journal j JOIN public."Booking" b ON b.booking_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='BOOKING' AND b.booking_status='Confirmed') AS act_confirmed_bookings,
    (SELECT COUNT(*) FROM casms_history_input.booking WHERE target_status='CANCELLED') AS exp_cancelled_bookings,
    (SELECT COUNT(*) FROM casms_history_input.import_journal j JOIN public."Booking" b ON b.booking_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='BOOKING' AND b.booking_status='Cancelled') AS act_cancelled_bookings,
    (SELECT COUNT(*) FROM casms_history_input.passenger) AS exp_passengers,
    (SELECT COUNT(*) FROM casms_history_input.import_journal j JOIN public."Passenger" p ON p.passenger_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='PASSENGER') AS act_passengers,
    (SELECT COUNT(*) FROM casms_history_input.onboard_account) AS exp_accounts,
    (SELECT COUNT(*) FROM casms_history_input.import_journal j JOIN public."OnboardAccount" a ON a.onboard_account_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='ONBOARD_ACCOUNT') AS act_accounts,
    (SELECT COUNT(*) FROM casms_history_input.payment) AS exp_payments,
    (SELECT COUNT(*) FROM casms_history_input.import_journal j JOIN public."Payment" p ON p.payment_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='PAYMENT') AS act_payments,
    (SELECT COUNT(*) FROM casms_history_input.v4_workforce_order) AS exp_wf_order_sets,
    (SELECT COUNT(DISTINCT split_part(j.source_key, ':', 1)) FROM casms_history_input.import_journal j
     JOIN public."CruiseSupplyAssignment" a ON a.assignment_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='WORKFORCE_PACKAGE_ORDER' AND a.status <> 'CANCELLED') AS act_wf_order_sets,
    (SELECT COUNT(*) FROM casms_history_input.v4_internal_staff_assignment) AS exp_internal_staff,
    (SELECT COUNT(*) FROM casms_history_input.import_journal j JOIN public."CruiseStaff" s ON s.cruise_staff_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='INTERNAL_STAFF') AS act_internal_staff;

-- 3. Monetary reconciliation (gross fare, onboard net, workforce costs)
SELECT
    (SELECT COALESCE(SUM(expected_fare_gross_vnd), 0) FROM casms_history_input.booking WHERE target_status='CONFIRMED') AS exp_gross_fare_vnd,
    (SELECT COALESCE(SUM(b.agreed_fare_amount), 0) FROM casms_history_input.import_journal j
     JOIN public."Booking" b ON b.booking_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='BOOKING' AND b.booking_status='Confirmed') AS act_gross_fare_vnd,
    (SELECT COALESCE(SUM(signed_amount_vnd), 0) FROM casms_history_input.ledger) AS exp_onboard_net_vnd,
    (SELECT COALESCE(SUM(CASE WHEN t.transaction_type='CHARGE' THEN t.amount ELSE -t.amount END), 0)
     FROM casms_history_input.import_journal j
     JOIN public."OnboardTransaction" t ON t.transaction_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='ONBOARD_TX' AND t.status='POSTED') AS act_onboard_net_vnd;

-- 4. Zero commercial roster fabrication & zero synthetic Edge outbox
SELECT
    (SELECT COUNT(*) FROM casms_history_input.import_journal j
     JOIN public."CruiseSupplierWorkforceMember" m ON m.assignment_id = j.domain_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='WORKFORCE_PACKAGE_ORDER') AS fabricated_commercial_roster_rows,
    (SELECT COUNT(*) FROM public."SyncOutbox" o
     JOIN casms_history_input.import_journal j ON j.domain_id = o.cruise_id
     WHERE j.dataset_id='CASMS-HIST-2026-06-11' AND j.entity_type='CRUISE') AS synthetic_sync_outbox_rows;
