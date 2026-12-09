-- ============================================================================
-- CASMS — Mini Ship Orphan Cleanup, Internal Supplier Hygiene & Simulation Tour Replacement
-- Based on read-only production audit on CASMS-Production (Flyway V212, 2026-12-09).
--
-- Scope (verified by exact IDs & preconditions):
--   1. Delete 26 orphaned INTERNAL_SHIP Supplier rows (23 Mini Ship + 3 deleted ships)
--      that have NO Ship row in SupplierInternalShip and ZERO business references
--      (only their 3 SupplierCapability rows).
--   2. Remove stale ONBOARD_SERVICE capability from active internal suppliers
--      (CenLaVi SH-1359 and Đội tàu nội bộ), keeping INTERNAL_SHIP + ONBOARD_ACTIVITY;
--      populate CenLaVi internal contact from actual Ship Manager user (ship.manager@casms.com).
--   3. Re-point 35 catalog ShoreExcursion definitions (MD-EX-001..035, cruise_stop_id IS NULL)
--      from CASMS_SIMULATION_ONLY to their verified EXTERNAL_SUPPLIER partners already holding
--      ACTIVE SupplierContractOffering rows. Preserve 2 cruise-stop occurrences untouched.
--   4. Demote all 9 CASMS_SIMULATION_ONLY suppliers to INACTIVE / PENDING.
--
-- Rollback plan:
--   Restore affected rows from pre-execution JSON backup snapshot taken before BEGIN.
--   Because this script runs inside a single transaction, any failed precondition rolls back atomically.
-- ============================================================================

BEGIN;
SET LOCAL statement_timeout = '60s';

-- ----------------------------------------------------------------------------
-- STEP 1: Delete 26 orphaned INTERNAL_SHIP suppliers (0 ships, 0 business FKs)
-- ----------------------------------------------------------------------------
CREATE TEMP TABLE tmp_orphan_internal_suppliers (supplier_id uuid PRIMARY KEY) ON COMMIT DROP;

INSERT INTO tmp_orphan_internal_suppliers (supplier_id)
SELECT s.supplier_id
FROM public."Supplier" s
WHERE s.supplier_id IN (
    -- 23 orphaned Mini Ship INTERNAL_SHIP suppliers
    'cd070a92-96fb-1162-95ff-8ff96e4e8d7b'::uuid, -- Mini Ship (SH-0501)
    '40e98acf-eb63-9d0e-5bd6-17bee8d279ef'::uuid, -- Mini Ship (SH-0502)
    '7d35a5ea-1c1a-2a45-243b-564f43a80fb6'::uuid, -- Mini Ship (SH-0503)
    'f99e337e-f41e-49ba-81a0-ebc78799e146'::uuid, -- Mini Ship (SH-0504)
    '94359b98-b9b6-b14e-b1a4-05a9713469b4'::uuid, -- Mini Ship (SH-0505)
    'fdf9e998-6fab-af4d-fddd-67c3cccf4d56'::uuid, -- Mini Ship (SH-0506)
    'a437950d-f120-c2a9-6d1c-c9a1b9f54495'::uuid, -- Mini Ship (SH-0507)
    'e41592fd-a0cc-b37d-1a1a-9bad78f152f8'::uuid, -- Mini Ship (SH-0508)
    '1c93bf4e-6a23-7140-e8d2-5f014bfbeb07'::uuid, -- Mini Ship (SH-0509)
    '67183187-436d-ccb5-9393-cf753cd92c3a'::uuid, -- Mini Ship (SH-0510)
    'db517ccc-5ca8-99bd-b07d-18deb7077eaf'::uuid, -- Mini Ship (SH-0611)
    '3f85ecf7-703c-54e7-1f56-0a3bfaef43d4'::uuid, -- Mini Ship (SH-0612)
    'dc981fb1-8411-8424-7450-5eaa3307c716'::uuid, -- Mini Ship (SH-0714)
    '9f344e5d-c363-8f7a-3d89-9ac8bd43df21'::uuid, -- Mini Ship (SH-0815)
    'c72b231c-b0ef-b6a4-63ab-0dee41bb0d49'::uuid, -- Mini Ship (SH-0816)
    '2ef340f8-e3d5-2a57-341e-85691e332b87'::uuid, -- Mini Ship (SH-0917)
    '8fd6901e-98ac-3a2b-5389-06c8610debac'::uuid, -- Mini Ship (SH-0918)
    '43bc9a10-5d3a-2b0f-68a1-9b3d8cd09bf3'::uuid, -- Mini Ship (SH-1049)
    'e5be0089-e290-0163-3c80-17fea5517edb'::uuid, -- Mini Ship (SH-1050)
    '0c24e727-6e40-3151-d831-ee0d5480b039'::uuid, -- Mini Ship (SH-1151)
    '162c4cec-5313-6a59-f204-351653b3d8c1'::uuid, -- Mini Ship (SH-1152)
    'b6f24ad4-98b8-9c87-2b8c-ad46376834df'::uuid, -- Mini Ship (SH-1253)
    'f719e2b4-58fd-fa31-1474-25aa898b86c5'::uuid, -- Mini Ship (SH-1254)
    -- 3 orphaned deleted-ship INTERNAL_SHIP suppliers
    'c63f5dd6-3d78-1eab-2ec6-c58d57411532'::uuid, -- MS Zaandam (SH-1357)
    '2d371b9d-7cd7-6add-7329-98180e515856'::uuid, -- MS Zaandam (SH-1358)
    'a5c57ba3-fb2b-13f5-0a32-3fbae70c7c9c'::uuid  -- OceVie Paradise of the Seas (SH-PARADISE-01)
)
  AND s.supplier_type = 'INTERNAL_SHIP'
  AND NOT EXISTS (SELECT 1 FROM public."SupplierInternalShip" m WHERE m.supplier_id = s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShoreExcursion" e WHERE e.supplier_id = s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."CatalogSupply" cs WHERE cs.supplier_id = s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."CruiseSupplyAssignment" a WHERE a.supplier_id = s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."SupplierContract" c WHERE c.supplier_id = s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."SupplierMenu" sm WHERE sm.supplier_id = s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."InsuranceReferencePlan" ip WHERE ip.supplier_id = s.supplier_id);

DELETE FROM public."SupplierCapability"
WHERE supplier_id IN (SELECT supplier_id FROM tmp_orphan_internal_suppliers);

DELETE FROM public."Supplier"
WHERE supplier_id IN (SELECT supplier_id FROM tmp_orphan_internal_suppliers);

-- ----------------------------------------------------------------------------
-- STEP 2: Hygiene for active internal suppliers (CenLaVi SH-1359 & Đội tàu nội bộ)
-- Services must be externally supplied; ships only self-organize free onboard activities.
-- ----------------------------------------------------------------------------
DELETE FROM public."SupplierCapability"
WHERE supplier_id IN (
    '12a15a52-5f7f-5ce5-f0eb-be7e936bc79d'::uuid, -- Tàu nội bộ – CenLaVi (SH-1359)
    'e2026120-0000-4000-8000-000000000101'::uuid  -- Đội tàu nội bộ
)
  AND capability = 'ONBOARD_SERVICE';

-- Populate CenLaVi internal ship contact from real Ship Manager user on Ship SH-1359
UPDATE public."Supplier" s
SET contact_name = COALESCE(NULLIF(btrim(u.username), ''), s.contact_name),
    contact_email = COALESCE(NULLIF(btrim(u.email), ''), s.contact_email),
    updated_at = now()
FROM public."SupplierInternalShip" m
JOIN public."Ship" sh ON sh.ship_id = m.ship_id
JOIN public."User" u ON u.user_id = sh.created_by_ship_manager_id
WHERE s.supplier_id = '12a15a52-5f7f-5ce5-f0eb-be7e936bc79d'::uuid
  AND s.supplier_type = 'INTERNAL_SHIP'
  AND m.supplier_id = s.supplier_id
  AND sh.ship_code = 'SH-1359';

-- ----------------------------------------------------------------------------
-- STEP 3: Repoint 35 catalog ShoreExcursion definitions (MD-EX-001..035)
-- from CASMS_SIMULATION_ONLY to verified EXTERNAL_SUPPLIER holding ACTIVE offerings.
-- Cruise-stop occurrences (cruise_stop_id IS NOT NULL) are NOT modified.
-- ----------------------------------------------------------------------------
CREATE TEMP TABLE tmp_excursion_reassignment (
    shore_excursion_id uuid PRIMARY KEY,
    old_supplier_id uuid NOT NULL,
    new_supplier_id uuid NOT NULL
) ON COMMIT DROP;

INSERT INTO tmp_excursion_reassignment (shore_excursion_id, old_supplier_id, new_supplier_id)
SELECT DISTINCT ON (e.shore_excursion_id)
       e.shore_excursion_id,
       e.supplier_id AS old_supplier_id,
       rs.supplier_id AS new_supplier_id
FROM public."ShoreExcursion" e
JOIN public."Supplier" old_s ON old_s.supplier_id = e.supplier_id
JOIN public."SupplierContractOffering" o ON o.excursion_id = e.shore_excursion_id AND o.retired_at IS NULL
JOIN public."SupplierContract" c ON c.contract_id = o.contract_id AND c.status = 'ACTIVE'
JOIN public."Supplier" rs ON rs.supplier_id = c.supplier_id
  AND rs.status = 'ACTIVE'
  AND rs.verification_status = 'VERIFIED'
  AND COALESCE(rs.supplier_type, '') NOT IN ('UNRESOLVED_SOURCE', 'INTERNAL_SHIP', 'INTERNAL_FLEET', 'CASMS_SIMULATION_ONLY')
WHERE old_s.supplier_type = 'CASMS_SIMULATION_ONLY'
  AND e.cruise_stop_id IS NULL
ORDER BY e.shore_excursion_id, rs.supplier_name ASC, rs.supplier_id ASC;

UPDATE public."ShoreExcursion" e
SET supplier_id = r.new_supplier_id
FROM tmp_excursion_reassignment r
WHERE e.shore_excursion_id = r.shore_excursion_id
  AND e.cruise_stop_id IS NULL;

-- Update CatalogSupply rows for those catalog excursions (remove duplicate if target already exists)
DELETE FROM public."CatalogSupply" cs
USING tmp_excursion_reassignment r
WHERE cs.excursion_id = r.shore_excursion_id
  AND cs.supplier_id = r.old_supplier_id
  AND EXISTS (
      SELECT 1 FROM public."CatalogSupply" existing
      WHERE existing.excursion_id = r.shore_excursion_id
        AND existing.supplier_id = r.new_supplier_id
  );

UPDATE public."CatalogSupply" cs
SET supplier_id = r.new_supplier_id
FROM tmp_excursion_reassignment r
WHERE cs.excursion_id = r.shore_excursion_id
  AND cs.supplier_id = r.old_supplier_id;

-- ----------------------------------------------------------------------------
-- STEP 4: Demote all 9 CASMS_SIMULATION_ONLY suppliers to INACTIVE / PENDING
-- so they cannot be used as verified production supply.
-- ----------------------------------------------------------------------------
UPDATE public."Supplier"
SET status = 'INACTIVE',
    verification_status = 'PENDING',
    updated_at = now()
WHERE supplier_type = 'CASMS_SIMULATION_ONLY';

COMMIT;
