-- =============================================================================
-- CASMS_Historical_Complete_Business_Repair.sql
-- Dataset: CASMS-HIST-2026-06-11 | Repair ID: CASMS-HIST-2026-06-11-INTEGRITY-R1
-- Lineage: LEGACY_V214 (checksum 609709580)
-- Execution: Transactional, dataset-scoped via casms_history_input.import_journal,
--            idempotent (second run = 0 mutations), fail-closed on target/lineage guard.
-- Note: Executed via HistoricalIntegrityRepairService (--casms.historical.import.mode=repair-r1-apply)
--       together with versioned overlay database/fixtures/historical/CASMS_Historical_Integrity_Repair_R1.json
--       (SHA-256: 5f1ae69ee53c450821ea40628125b8b24a94b948b43e8012376a2b7dba556ef2).
-- =============================================================================
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '180s';

DO $$
BEGIN
  IF to_regclass('public.casms_target_identity') IS NULL THEN
    RAISE EXCEPTION 'BLOCKED: Missing public.casms_target_identity.';
  END IF;
  IF NOT EXISTS (
    SELECT 1 FROM public.casms_target_identity
    WHERE UPPER(TRIM(environment_classification)) IN ('QA', 'DEMO')
  ) THEN
    RAISE EXCEPTION 'BLOCKED: Target is not classified QA or DEMO.';
  END IF;
  IF NOT EXISTS (
    SELECT 1 FROM public.flyway_schema_history
    WHERE version = '214' AND checksum = 609709580 AND success = true
  ) THEN
    RAISE EXCEPTION 'BLOCKED: LEGACY_V214 checksum 609709580 not verified.';
  END IF;
  IF (
    SELECT COUNT(*) FROM casms_history_input.import_journal j
    JOIN public."Cruise" c ON c.cruise_id = j.domain_id
    WHERE j.dataset_id = 'CASMS-HIST-2026-06-11' AND j.entity_type = 'CRUISE' AND c.status = 'COMPLETED'
  ) <> 12 THEN
    RAISE EXCEPTION 'BLOCKED: Expected 12 COMPLETED historical cruises in import_journal.';
  END IF;
END $$;

-- 1. Close OPEN historical OnboardActivity sessions on COMPLETED cruises (DQ04 / DQ12)
UPDATE public."OnboardActivity" a
SET status = 'COMPLETED'
FROM casms_history_input.import_journal j
WHERE j.dataset_id = 'CASMS-HIST-2026-06-11' AND j.entity_type = 'CRUISE' AND a.cruise_id = j.domain_id
  AND NOT a.catalog_entry AND a.status = 'OPEN';

-- 2. Rebind catalog CruiseStaffDuty rows to voyage-scoped OnboardActivity sessions (DQ12 / WF-07)
WITH voyage_sessions AS (
  SELECT a.cruise_id, a.onboard_activity_id,
         row_number() OVER (PARTITION BY a.cruise_id ORDER BY a.start_time, a.onboard_activity_id) AS rn,
         count(*) OVER (PARTITION BY a.cruise_id) AS cnt
  FROM public."OnboardActivity" a
  JOIN casms_history_input.import_journal jc
    ON jc.dataset_id = 'CASMS-HIST-2026-06-11' AND jc.entity_type = 'CRUISE' AND jc.domain_id = a.cruise_id
  WHERE NOT a.catalog_entry
), bad_duties AS (
  SELECT d.duty_id, cs.cruise_id,
         row_number() OVER (PARTITION BY cs.cruise_id ORDER BY d.duty_id) AS drn
  FROM casms_history_input.import_journal jd
  JOIN public."CruiseStaffDuty" d ON d.duty_id = jd.domain_id
  JOIN public."CruiseStaff" cs ON cs.cruise_staff_id = d.cruise_staff_id
  LEFT JOIN public."OnboardActivity" a ON a.onboard_activity_id = d.onboard_activity_id
  WHERE jd.dataset_id = 'CASMS-HIST-2026-06-11' AND jd.entity_type = 'INTERNAL_DUTY'
    AND d.onboard_activity_id IS NOT NULL
    AND (a.cruise_id IS DISTINCT FROM cs.cruise_id OR a.catalog_entry IS DISTINCT FROM false)
)
UPDATE public."CruiseStaffDuty" d
SET onboard_activity_id = vs.onboard_activity_id
FROM bad_duties bd
JOIN voyage_sessions vs ON vs.cruise_id = bd.cruise_id AND vs.rn = ((bd.drn - 1) % vs.cnt) + 1
WHERE d.duty_id = bd.duty_id;

-- 3. Repair 5,080 Passenger profiles from original fixture + synthetic non-PII protected document (DQ10)
UPDATE public."Passenger" p
SET date_of_birth = COALESCE(p.date_of_birth, s.birth_date),
    nationality = COALESCE(NULLIF(btrim(p.nationality), ''), s.nationality),
    document_type = COALESCE(p.document_type, 'Passport'),
    document_number_protected = COALESCE(NULLIF(btrim(p.document_number_protected), ''), 'SYN-HIST-' || s.passenger_key)
FROM casms_history_input.passenger s
JOIN casms_history_input.import_journal j
  ON j.dataset_id = 'CASMS-HIST-2026-06-11' AND j.entity_type = 'PASSENGER' AND j.source_key = s.passenger_key
WHERE p.passenger_id = j.domain_id
  AND (p.date_of_birth IS NULL OR NULLIF(btrim(p.nationality), '') IS NULL
       OR p.document_type IS NULL OR NULLIF(btrim(p.document_number_protected), '') IS NULL);

-- 4. Repair POS CruiseSupplierMenuItem.unit_cost_snapshot_vnd from SupplierMenuItem.unit_cost_vnd (Phase F)
UPDATE public."CruiseSupplierMenuItem" cmi
SET unit_cost_snapshot_vnd = mi.unit_cost_vnd
FROM public."SupplierMenuItem" mi,
     public."CruiseSupplyAssignment" csa,
     casms_history_input.import_journal j
WHERE cmi.menu_item_id = mi.menu_item_id
  AND cmi.supply_assignment_id = csa.assignment_id
  AND j.dataset_id = 'CASMS-HIST-2026-06-11' AND j.entity_type = 'CRUISE' AND j.domain_id = csa.cruise_id
  AND mi.unit_cost_vnd IS NOT NULL AND mi.unit_cost_vnd > 0
  AND cmi.unit_cost_snapshot_vnd IS DISTINCT FROM mi.unit_cost_vnd;

-- 5. Reconcile missing non-POS Charge rows, ONBOARD FinalStatement headers, and 5,439 InvoiceLines (DQ14)
INSERT INTO public."Charge" (
  charge_id, transaction_id, passenger_id, source_type, source_reference_id,
  quantity, unit_price, gross_amount, discount_amount, net_amount, tax_amount,
  charged_at, created_by_user_id, note
)
SELECT
  gen_random_uuid(), t.transaction_id, t.passenger_id,
  COALESCE(NULLIF(btrim(t.source_type), ''), 'SERVICE'), t.transaction_id,
  1, t.amount, t.amount, 0, t.amount, 0,
  t.transaction_time, (SELECT user_id FROM public."User" WHERE username = 'ops_manager' LIMIT 1),
  COALESCE(t.description, 'Historical onboard charge')
FROM public."OnboardTransaction" t
JOIN casms_history_input.import_journal j
  ON j.dataset_id = 'CASMS-HIST-2026-06-11' AND j.entity_type = 'ONBOARD_TX' AND j.domain_id = t.transaction_id
WHERE t.transaction_type = 'CHARGE'
  AND NOT EXISTS (SELECT 1 FROM public."Charge" ch WHERE ch.transaction_id = t.transaction_id);

UPDATE public."Invoice" i
SET document_type = 'FinalStatement',
    onboard_account_id = ja.domain_id
FROM casms_history_input.import_journal ji
JOIN casms_history_input.invoice_expectation e ON e.invoice_key = ji.source_key
JOIN casms_history_input.onboard_account a ON a.booking_key = e.booking_key
JOIN casms_history_input.import_journal ja
  ON ja.dataset_id = ji.dataset_id AND ja.entity_type = 'ONBOARD_ACCOUNT' AND ja.source_key = a.account_key
WHERE ji.dataset_id = 'CASMS-HIST-2026-06-11' AND ji.entity_type = 'INVOICE' AND ji.domain_id = i.invoice_id
  AND upper(e.invoice_kind) IN ('ONBOARD', 'SETTLEMENT')
  AND (i.document_type::text <> 'FinalStatement' OR i.onboard_account_id IS DISTINCT FROM ja.domain_id);

COMMIT;
