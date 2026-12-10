-- WF-R01 (Legacy Track V214): Supplier Workforce Service Packages (commercial service package model,
-- shared capacity pools, immutable assignment snapshots, and voyage-scoped operational safety evidence).
-- Equivalent to native V64__supplier_workforce_service_packages.sql.
-- Preserves all historical assignments, financial snapshots, and legacy roster tables without dropping data.

CREATE TABLE IF NOT EXISTS public."SupplierWorkforceCapacityPool" (
    pool_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    supplier_id uuid NOT NULL REFERENCES public."Supplier"(supplier_id),
    pool_code varchar(80) NOT NULL,
    pool_name varchar(180) NOT NULL,
    workforce_group varchar(20) NOT NULL CHECK (workforce_group IN ('SHIP_CREW', 'HOUSEKEEPING')),
    max_concurrent_personnel int CHECK (max_concurrent_personnel > 0),
    max_concurrent_packages int CHECK (max_concurrent_packages > 0),
    status varchar(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'RETIRED')),
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (supplier_id, pool_code),
    CHECK (max_concurrent_personnel IS NOT NULL OR max_concurrent_packages IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS supplier_wf_pool_supplier_group_idx
    ON public."SupplierWorkforceCapacityPool" (supplier_id, workforce_group, status);

ALTER TABLE public."SupplierContractOffering"
    ADD COLUMN IF NOT EXISTS workforce_group varchar(20)
        CHECK (workforce_group IS NULL OR workforce_group IN ('SHIP_CREW', 'HOUSEKEEPING')),
    ADD COLUMN IF NOT EXISTS workforce_package_name varchar(180),
    ADD COLUMN IF NOT EXISTS headcount_per_package int
        CHECK (headcount_per_package IS NULL OR headcount_per_package > 0),
    ADD COLUMN IF NOT EXISTS role_counts jsonb
        CHECK (role_counts IS NULL OR jsonb_typeof(role_counts) = 'object'),
    ADD COLUMN IF NOT EXISTS shared_pool_id uuid
        REFERENCES public."SupplierWorkforceCapacityPool"(pool_id),
    ADD COLUMN IF NOT EXISTS max_concurrent_personnel int
        CHECK (max_concurrent_personnel IS NULL OR max_concurrent_personnel > 0),
    ADD COLUMN IF NOT EXISTS package_revision bigint NOT NULL DEFAULT 1
        CHECK (package_revision > 0),
    ADD COLUMN IF NOT EXISTS package_status varchar(20)
        CHECK (package_status IS NULL OR package_status IN ('ESTIMATE', 'DRAFT', 'ACTIVE', 'RETIRED', 'INCOMPLETE'));

CREATE INDEX IF NOT EXISTS supplier_offering_wf_pool_idx
    ON public."SupplierContractOffering" (shared_pool_id)
    WHERE shared_pool_id IS NOT NULL;

ALTER TABLE public."SupplierWorkforceTeam"
    ADD COLUMN IF NOT EXISTS shared_pool_id uuid
        REFERENCES public."SupplierWorkforceCapacityPool"(pool_id),
    ADD COLUMN IF NOT EXISTS max_concurrent_packages int
        CHECK (max_concurrent_packages IS NULL OR max_concurrent_packages > 0),
    ADD COLUMN IF NOT EXISTS max_concurrent_personnel int
        CHECK (max_concurrent_personnel IS NULL OR max_concurrent_personnel > 0);

ALTER TABLE public."CruiseSupplyAssignment"
    ADD COLUMN IF NOT EXISTS workforce_group_snapshot varchar(20)
        CHECK (workforce_group_snapshot IS NULL OR workforce_group_snapshot IN ('SHIP_CREW', 'HOUSEKEEPING')),
    ADD COLUMN IF NOT EXISTS workforce_package_code_snapshot varchar(80),
    ADD COLUMN IF NOT EXISTS workforce_package_name_snapshot varchar(180),
    ADD COLUMN IF NOT EXISTS workforce_ordered_quantity int
        CHECK (workforce_ordered_quantity IS NULL OR workforce_ordered_quantity > 0),
    ADD COLUMN IF NOT EXISTS workforce_headcount_per_package_snapshot int
        CHECK (workforce_headcount_per_package_snapshot IS NULL OR workforce_headcount_per_package_snapshot > 0),
    ADD COLUMN IF NOT EXISTS workforce_role_counts_snapshot jsonb
        CHECK (workforce_role_counts_snapshot IS NULL OR jsonb_typeof(workforce_role_counts_snapshot) = 'object'),
    ADD COLUMN IF NOT EXISTS workforce_pricing_unit_snapshot varchar(20)
        CHECK (workforce_pricing_unit_snapshot IS NULL OR workforce_pricing_unit_snapshot IN ('TEAM_TRIP', 'TEAM_DAY', 'PERSON_TRIP', 'PERSON_DAY')),
    ADD COLUMN IF NOT EXISTS workforce_cost_component_snapshot varchar(20)
        CHECK (workforce_cost_component_snapshot IS NULL OR workforce_cost_component_snapshot IN ('ALL_IN', 'DIRECT_NON_LABOR')),
    ADD COLUMN IF NOT EXISTS workforce_capacity_consumption int
        CHECK (workforce_capacity_consumption IS NULL OR workforce_capacity_consumption > 0),
    ADD COLUMN IF NOT EXISTS workforce_shared_pool_id uuid
        REFERENCES public."SupplierWorkforceCapacityPool"(pool_id),
    ADD COLUMN IF NOT EXISTS supply_confirmation_status varchar(30)
        CHECK (supply_confirmation_status IS NULL OR supply_confirmation_status IN ('PENDING_HANDOVER', 'CONFIRMED', 'REJECTED', 'NOT_REQUIRED')),
    ADD COLUMN IF NOT EXISTS safety_evidence_ref text;

CREATE INDEX IF NOT EXISTS cruise_supply_wf_offering_window_idx
    ON public."CruiseSupplyAssignment" (offering_id, starts_at, ends_at)
    WHERE status <> 'CANCELLED' AND workforce_position IS NOT NULL;

CREATE INDEX IF NOT EXISTS cruise_supply_wf_pool_window_idx
    ON public."CruiseSupplyAssignment" (workforce_shared_pool_id, starts_at, ends_at)
    WHERE status <> 'CANCELLED' AND workforce_shared_pool_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS public."CruiseWorkforceSafetyEvidence" (
    evidence_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES public."Cruise"(cruise_id),
    assignment_id uuid REFERENCES public."CruiseSupplyAssignment"(assignment_id),
    workforce_group varchar(20) NOT NULL CHECK (workforce_group IN ('SHIP_CREW', 'HOUSEKEEPING')),
    handover_status varchar(30) NOT NULL DEFAULT 'PENDING'
        CHECK (handover_status IN ('PENDING', 'CONFIRMED', 'VERIFIED', 'REJECTED')),
    captain_confirmed boolean NOT NULL DEFAULT false,
    captain_name text,
    captain_credential_ref text,
    safety_certificates_verified boolean NOT NULL DEFAULT false,
    certificate_evidence jsonb NOT NULL DEFAULT '{}'::jsonb
        CHECK (jsonb_typeof(certificate_evidence) = 'object'),
    confirmed_by uuid REFERENCES public."User"(user_id),
    confirmed_at timestamptz,
    verified_by uuid REFERENCES public."User"(user_id),
    verified_at timestamptz,
    notes text,
    revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS cruise_wf_safety_cruise_group_idx
    ON public."CruiseWorkforceSafetyEvidence" (cruise_id, workforce_group, handover_status);

CREATE INDEX IF NOT EXISTS cruise_wf_safety_assignment_idx
    ON public."CruiseWorkforceSafetyEvidence" (assignment_id)
    WHERE assignment_id IS NOT NULL;

-- Safe deterministic backfill for existing offerings mapped to SupplierWorkforceTeam.
-- Does NOT promote ESTIMATE rows to ACTIVE and does NOT fabricate missing prices or verification.
UPDATE public."SupplierContractOffering" o
SET workforce_group = COALESCE(o.workforce_group, t.team_type),
    workforce_package_name = COALESCE(o.workforce_package_name, t.team_name),
    headcount_per_package = COALESCE(o.headcount_per_package, t.planned_headcount),
    role_counts = COALESCE(o.role_counts, t.role_counts),
    shared_pool_id = COALESCE(o.shared_pool_id, t.shared_pool_id),
    package_revision = GREATEST(o.package_revision, t.revision),
    package_status = COALESCE(o.package_status, t.status)
FROM public."SupplierWorkforceTeam" t
WHERE t.offering_id = o.offering_id
  AND o.workforce_position IS NOT NULL;

-- Safe deterministic backfill for standalone single-person workforce offerings without team metadata.
UPDATE public."SupplierContractOffering" o
SET workforce_group = COALESCE(
        o.workforce_group,
        CASE
            WHEN upper(coalesce(o.workforce_position, '')) IN ('HOUSEKEEPING', 'HOUSEKEEPING_SUPERVISOR', 'LAUNDRY')
                THEN 'HOUSEKEEPING'
            ELSE 'SHIP_CREW'
        END),
    workforce_package_name = COALESCE(o.workforce_package_name, o.offering_code),
    headcount_per_package = COALESCE(o.headcount_per_package, 1),
    role_counts = COALESCE(
        o.role_counts,
        jsonb_build_object(upper(btrim(o.workforce_position)), 1)),
    package_status = COALESCE(
        o.package_status,
        CASE
            WHEN o.retired_at IS NOT NULL THEN 'RETIRED'
            WHEN o.unit_cost IS NULL OR o.unit_cost <= 0 OR upper(coalesce(o.unit, '')) NOT IN ('PERSON_TRIP', 'PERSON_DAY', 'TEAM_TRIP', 'TEAM_DAY')
                THEN 'INCOMPLETE'
            ELSE 'DRAFT'
        END)
WHERE o.workforce_position IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM public."SupplierWorkforceTeam" t WHERE t.offering_id = o.offering_id
  );

-- Safe deterministic backfill for historical CruiseSupplyAssignment workforce snapshots.
-- Preserves existing billable quantity and unit_cost_snapshot unchanged.
UPDATE public."CruiseSupplyAssignment" a
SET workforce_group_snapshot = COALESCE(
        a.workforce_group_snapshot,
        t.team_type,
        o.workforce_group,
        CASE
            WHEN upper(coalesce(a.workforce_position, '')) IN ('HOUSEKEEPING', 'HOUSEKEEPING_SUPERVISOR', 'LAUNDRY')
                THEN 'HOUSEKEEPING'
            ELSE 'SHIP_CREW'
        END),
    workforce_package_code_snapshot = COALESCE(a.workforce_package_code_snapshot, t.team_code, o.offering_code),
    workforce_package_name_snapshot = COALESCE(a.workforce_package_name_snapshot, t.team_name, o.workforce_package_name, o.offering_code),
    workforce_ordered_quantity = COALESCE(
        a.workforce_ordered_quantity,
        CASE WHEN a.workforce_team_id IS NOT NULL THEN 1 ELSE GREATEST(1, COALESCE(a.workforce_headcount_snapshot, 1)) END),
    workforce_headcount_per_package_snapshot = COALESCE(
        a.workforce_headcount_per_package_snapshot,
        t.planned_headcount,
        o.headcount_per_package,
        1),
    workforce_role_counts_snapshot = COALESCE(a.workforce_role_counts_snapshot, t.role_counts, o.role_counts),
    workforce_pricing_unit_snapshot = COALESCE(
        a.workforce_pricing_unit_snapshot,
        CASE WHEN upper(coalesce(t.pricing_unit, o.unit, '')) IN ('TEAM_TRIP', 'TEAM_DAY', 'PERSON_TRIP', 'PERSON_DAY')
            THEN upper(coalesce(t.pricing_unit, o.unit))
            ELSE NULL END),
    workforce_cost_component_snapshot = COALESCE(a.workforce_cost_component_snapshot, t.cost_component, o.cost_component),
    workforce_capacity_consumption = COALESCE(
        a.workforce_capacity_consumption,
        COALESCE(a.workforce_headcount_snapshot, t.planned_headcount, o.headcount_per_package, 1)),
    workforce_shared_pool_id = COALESCE(a.workforce_shared_pool_id, o.shared_pool_id, t.shared_pool_id)
FROM public."SupplierContractOffering" o
LEFT JOIN public."SupplierWorkforceTeam" t ON t.offering_id = o.offering_id
WHERE a.offering_id = o.offering_id
  AND a.workforce_position IS NOT NULL;
