-- CASMS Forward Migration: Supplier Personnel Ownership Guards & TourGroup Supplier Guide Coverage
-- Paired native V66 / legacy V216 (identical business semantics, additive after V65/V215).
-- Safe, idempotent, preserves all historical records, FKs, and archival columns.
-- Schema note: public."CruiseStop" links to public."Cruise" via public."Itinerary" (itinerary_id -> cruise_id).

-- 1. Remove forbidden Captain / Tour Guide catalog options from internal EmployeeProfileOption
DELETE FROM public."EmployeeProfileOption"
WHERE lower(btrim(position)) IN (
    'captain',
    'thuyền trưởng',
    'tour guide',
    'tour_guide',
    'hướng dẫn viên',
    'hướng dẫn viên du lịch'
);

-- 2. Extend TourGroup with supplier guide coverage & optional named supplier member (legacy guide_id stays archival read-only)
ALTER TABLE public."TourGroup"
    ADD COLUMN IF NOT EXISTS internal_coordinator_user_id UUID REFERENCES public."User"(user_id),
    ADD COLUMN IF NOT EXISTS supplier_guide_reference VARCHAR(250),
    ADD COLUMN IF NOT EXISTS supplier_guide_member_id UUID REFERENCES public."SupplierWorkforceMember"(member_id),
    ADD COLUMN IF NOT EXISTS supplier_guide_assignment_id UUID REFERENCES public."CruiseSupplyAssignment"(assignment_id),
    ADD COLUMN IF NOT EXISTS supplier_guide_confirmed_by UUID REFERENCES public."User"(user_id),
    ADD COLUMN IF NOT EXISTS supplier_guide_confirmed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS supplier_guide_evidence_ref VARCHAR(160);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'public."TourGroup"'::regclass
          AND conname = 'tour_group_guide_confirmation_tuple_ck'
    ) THEN
        ALTER TABLE public."TourGroup"
            ADD CONSTRAINT tour_group_guide_confirmation_tuple_ck CHECK (
                (supplier_guide_assignment_id IS NULL
                 AND supplier_guide_confirmed_by IS NULL
                 AND supplier_guide_confirmed_at IS NULL)
                OR (supplier_guide_assignment_id IS NOT NULL
                    AND supplier_guide_confirmed_by IS NOT NULL
                    AND supplier_guide_confirmed_at IS NOT NULL)
            );
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_tour_group_internal_coordinator
    ON public."TourGroup"(internal_coordinator_user_id)
    WHERE internal_coordinator_user_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_tour_group_supplier_guide_member
    ON public."TourGroup"(supplier_guide_member_id)
    WHERE supplier_guide_member_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_tour_group_supplier_guide_assignment
    ON public."TourGroup"(supplier_guide_assignment_id)
    WHERE supplier_guide_assignment_id IS NOT NULL;

-- Backfill supplier_guide_member_id if legacy guide_id already references a SupplierWorkforceMember of the same supplier
UPDATE public."TourGroup" tg
SET supplier_guide_member_id = m.member_id
FROM public."ShoreExcursion" se,
     public."SupplierWorkforceMember" m
WHERE tg.shore_excursion_id = se.shore_excursion_id
  AND tg.supplier_guide_member_id IS NULL
  AND tg.guide_id IS NOT NULL
  AND m.member_id = tg.guide_id
  AND se.supplier_id IS NOT NULL
  AND m.supplier_id = se.supplier_id;

-- 3. Disable historical synthetic POS terminals so they cannot authenticate runtime POS requests
UPDATE public."PosTerminal"
SET enabled = FALSE
WHERE terminal_code LIKE 'HIST-POS-%'
  AND enabled = TRUE;

-- 3b. HF-06: Clear fabricated committed_vnd / actual_vnd on historical retrospective budget-estimate cost lines
UPDATE public."CruiseCostLine"
SET committed_vnd = NULL,
    actual_vnd = NULL
WHERE evidence_ref LIKE 'SYNTHETIC_HISTORICAL_RECONSTRUCTION:%'
  AND lower(coalesce(estimate_basis, '')) LIKE '%budget estimate%'
  AND (committed_vnd IS NOT NULL OR actual_vnd IS NOT NULL);

-- 3c. HF-05: Sync submitted_revision with revision and separate ready_fingerprint from snapshot fingerprint on historical reviews
UPDATE public."CruisePlanReview" r
SET submitted_revision = r.revision,
    ready_fingerprint = CASE
        WHEN r.ready_fingerprint IS NULL OR r.ready_fingerprint = r.fingerprint
        THEN encode(sha256(convert_to('READY_EVIDENCE:' || r.cruise_id::text || ':' || r.revision::text || ':' || coalesce(r.ready_evidence::text, ''), 'UTF8')), 'hex')
        ELSE r.ready_fingerprint
    END
WHERE r.ready_evidence->>'provenance' LIKE 'SYNTHETIC_HISTORICAL_RECONSTRUCTION:%'
  AND (r.submitted_revision IS DISTINCT FROM r.revision OR r.ready_fingerprint IS NULL OR r.ready_fingerprint = r.fingerprint);

-- 4. Guard Trigger 1: Prevent internal Employee records from claiming Captain / Tour Guide ownership
CREATE OR REPLACE FUNCTION public.casms_guard_internal_profile_ownership()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.captain_profile_verified IS TRUE
       AND (TG_OP = 'INSERT' OR OLD.captain_profile_verified IS NOT TRUE) THEN
        RAISE EXCEPTION 'Internal Employee cannot hold captain_profile_verified=true; Captain belongs to SHIP_CREW supplier package'
            USING ERRCODE = '23514';
    END IF;

    IF NEW.position IS NOT NULL
       AND (TG_OP = 'INSERT' OR NEW.position IS DISTINCT FROM OLD.position)
       AND lower(btrim(NEW.position)) IN (
           'captain',
           'thuyền trưởng',
           'tour guide',
           'tour_guide',
           'hướng dẫn viên',
           'hướng dẫn viên du lịch'
       ) THEN
        RAISE EXCEPTION 'Internal Employee position "%" is supplier-owned (Captain / Tour Guide)', NEW.position
            USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_casms_guard_internal_profile_ownership ON public."Employee";
CREATE TRIGGER trg_casms_guard_internal_profile_ownership
    BEFORE INSERT OR UPDATE ON public."Employee"
    FOR EACH ROW EXECUTE FUNCTION public.casms_guard_internal_profile_ownership();

-- 5. Guard Trigger 2: Prevent CruiseStaff from holding active supplier-owned maritime or tour guide roles
CREATE OR REPLACE FUNCTION public.casms_guard_internal_staff_ownership()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_role text := upper(btrim(coalesce(NEW.role_in_cruise, '')));
BEGIN
    IF v_role IN (
        'CAPTAIN',
        'TOUR_GUIDE',
        'DECK_OFFICER',
        'ENGINE_OFFICER',
        'DECK_RATING',
        'ENGINE_RATING',
        'CHIEF_ENGINEER',
        'CHIEF_OFFICER',
        'SECOND_OFFICER',
        'THIRD_OFFICER',
        'DECK_HAND',
        'DECK_CREW',
        'ENGINE_CREW',
        'SHIP_CREW'
    ) THEN
        IF TG_OP = 'INSERT'
           OR NEW.role_in_cruise IS DISTINCT FROM OLD.role_in_cruise
           OR (upper(coalesce(NEW.status, '')) = 'ACTIVE' AND upper(coalesce(OLD.status, '')) IS DISTINCT FROM 'ACTIVE') THEN
            RAISE EXCEPTION 'CruiseStaff role "%" is supplier-owned and forbidden on internal staff assignments', NEW.role_in_cruise
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_casms_guard_internal_staff_ownership ON public."CruiseStaff";
CREATE TRIGGER trg_casms_guard_internal_staff_ownership
    BEFORE INSERT OR UPDATE ON public."CruiseStaff"
    FOR EACH ROW EXECUTE FUNCTION public.casms_guard_internal_staff_ownership();

-- 6. Guard Trigger 3: Prevent re-inserting forbidden Captain / Tour Guide options into EmployeeProfileOption
CREATE OR REPLACE FUNCTION public.casms_guard_internal_profile_option()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF lower(btrim(coalesce(NEW.position, ''))) IN (
        'captain',
        'thuyền trưởng',
        'tour guide',
        'tour_guide',
        'hướng dẫn viên',
        'hướng dẫn viên du lịch'
    ) THEN
        RAISE EXCEPTION 'EmployeeProfileOption position "%" is supplier-owned and forbidden', NEW.position
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_casms_guard_internal_profile_option ON public."EmployeeProfileOption";
CREATE TRIGGER trg_casms_guard_internal_profile_option
    BEFORE INSERT OR UPDATE ON public."EmployeeProfileOption"
    FOR EACH ROW EXECUTE FUNCTION public.casms_guard_internal_profile_option();

-- 7. Guard Trigger 4: Enforce TourGroup archival guide_id immutability, supplier guide ownership, and internal coordinator scope
CREATE OR REPLACE FUNCTION public.casms_guard_tour_guide_ownership()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_excursion_supplier uuid;
    v_cruise_id uuid;
    v_member_supplier uuid;
    v_member_status text;
    v_assignment_ok boolean;
    v_coord_ok boolean;
BEGIN
    -- Legacy guide_id is strictly archival read-only for new writes
    IF TG_OP = 'INSERT' AND NEW.guide_id IS NOT NULL THEN
        RAISE EXCEPTION 'Legacy TourGroup.guide_id is archival read-only; use supplier_guide_member_id / supplier_guide_assignment_id or internal_coordinator_user_id'
            USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.guide_id IS DISTINCT FROM OLD.guide_id THEN
        RAISE EXCEPTION 'Legacy TourGroup.guide_id is archival read-only and cannot be modified'
            USING ERRCODE = '23514';
    END IF;

    -- Resolve ShoreExcursion supplier and Cruise via CruiseStop -> Itinerary
    SELECT se.supplier_id, it.cruise_id
      INTO v_excursion_supplier, v_cruise_id
    FROM public."ShoreExcursion" se
    LEFT JOIN public."CruiseStop" cs ON cs.cruise_stop_id = se.cruise_stop_id
    LEFT JOIN public."Itinerary" it ON it.itinerary_id = cs.itinerary_id
    WHERE se.shore_excursion_id = NEW.shore_excursion_id;

    -- Optional named supplier guide member must belong to the excursion supplier and be ACTIVE
    IF NEW.supplier_guide_member_id IS NOT NULL
       AND (TG_OP = 'INSERT' OR NEW.supplier_guide_member_id IS DISTINCT FROM OLD.supplier_guide_member_id) THEN
        IF v_excursion_supplier IS NULL THEN
            RAISE EXCEPTION 'Cannot assign supplier_guide_member_id when ShoreExcursion has no supplier_id'
                USING ERRCODE = '23514';
        END IF;
        SELECT m.supplier_id, m.status::text
          INTO v_member_supplier, v_member_status
        FROM public."SupplierWorkforceMember" m
        WHERE m.member_id = NEW.supplier_guide_member_id;

        IF v_member_supplier IS DISTINCT FROM v_excursion_supplier OR upper(coalesce(v_member_status, '')) <> 'ACTIVE' THEN
            RAISE EXCEPTION 'supplier_guide_member_id must be an ACTIVE SupplierWorkforceMember of the excursion supplier'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    -- Supplier guide coverage assignment must belong to the same cruise and excursion supplier and be non-CANCELLED
    IF NEW.supplier_guide_assignment_id IS NOT NULL
       AND (TG_OP = 'INSERT' OR NEW.supplier_guide_assignment_id IS DISTINCT FROM OLD.supplier_guide_assignment_id) THEN
        IF v_excursion_supplier IS NULL OR v_cruise_id IS NULL THEN
            RAISE EXCEPTION 'Cannot confirm supplier_guide_assignment_id without valid ShoreExcursion supplier and cruise context'
                USING ERRCODE = '23514';
        END IF;

        SELECT EXISTS (
            SELECT 1
            FROM public."CruiseSupplyAssignment" a
            LEFT JOIN public."SupplierContractOffering" o ON o.offering_id = a.offering_id
            WHERE a.assignment_id = NEW.supplier_guide_assignment_id
              AND a.cruise_id = v_cruise_id
              AND a.supplier_id = v_excursion_supplier
              AND upper(coalesce(a.status::text, '')) <> 'CANCELLED'
              AND (
                  a.excursion_id IS NULL
                  OR a.excursion_id = NEW.shore_excursion_id
                  OR o.excursion_id = NEW.shore_excursion_id
              )
        ) INTO v_assignment_ok;

        IF NOT coalesce(v_assignment_ok, FALSE) THEN
            RAISE EXCEPTION 'supplier_guide_assignment_id does not match active excursion supplier assignment for this cruise'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    -- Internal coordinator must be an ACTIVE internal CruiseStaff on this cruise with an allowed coordinator role
    IF NEW.internal_coordinator_user_id IS NOT NULL
       AND (TG_OP = 'INSERT' OR NEW.internal_coordinator_user_id IS DISTINCT FROM OLD.internal_coordinator_user_id) THEN
        IF v_cruise_id IS NULL THEN
            RAISE EXCEPTION 'Cannot assign internal_coordinator_user_id without cruise context'
                USING ERRCODE = '23514';
        END IF;

        SELECT EXISTS (
            SELECT 1
            FROM public."CruiseStaff" cs
            WHERE cs.cruise_id = v_cruise_id
              AND cs.user_id = NEW.internal_coordinator_user_id
              AND upper(coalesce(cs.status, '')) = 'ACTIVE'
              AND upper(btrim(coalesce(cs.role_in_cruise, ''))) IN (
                  'ONBOARD_STAFF',
                  'ACTIVITY_SERVICE_MANAGER',
                  'PORT_COORDINATOR',
                  'TOUR_COORDINATOR'
              )
        ) INTO v_coord_ok;

        IF NOT coalesce(v_coord_ok, FALSE) THEN
            RAISE EXCEPTION 'internal_coordinator_user_id must be an ACTIVE internal CruiseStaff coordinator on this cruise'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_casms_guard_tour_guide_ownership ON public."TourGroup";
CREATE TRIGGER trg_casms_guard_tour_guide_ownership
    BEFORE INSERT OR UPDATE ON public."TourGroup"
    FOR EACH ROW EXECUTE FUNCTION public.casms_guard_tour_guide_ownership();
