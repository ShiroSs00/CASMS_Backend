SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V25: RBAC-R2 — Responsibility Redistribution & OPS Scope Reduction
-- Additive over V1-V24; zero checksum drift on existing migrations;
-- zero mutation of historical audit columns (created_by/approved_by/assigned_by).
-- ============================================================================

-- 1. R2-F11: Action-specific fleet capability resolution
--    - FLEET_MODEL_PROVISION / FLEET_MODEL_VERSION -> ADMIN only
--    - SHIP_PROVISION / SHIP_MANAGER_ASSIGN        -> SHIP_MANAGER only
--    - SHIP_MANAGER_REASSIGN / SHIP_DECOMMISSION   -> OPERATIONS_MANAGER with capability grant
CREATE OR REPLACE FUNCTION casms_core.has_fleet_capability(actor uuid, action text) RETURNS boolean
LANGUAGE sql STABLE SET search_path = pg_catalog, casms_core AS $$
    SELECT CASE
        WHEN action IN ('FLEET_MODEL_PROVISION', 'FLEET_MODEL_VERSION') THEN
            casms_core.actor_has_role(actor, 'ADMIN')
        WHEN action IN ('SHIP_PROVISION', 'SHIP_MANAGER_ASSIGN') THEN
            casms_core.actor_has_role(actor, 'SHIP_MANAGER')
        WHEN action IN ('SHIP_MANAGER_REASSIGN', 'SHIP_DECOMMISSION') THEN
            casms_core.actor_has_role(actor, 'OPERATIONS_MANAGER') AND EXISTS (
                SELECT 1 FROM casms_core.fleet_capability
                WHERE user_id = actor AND capability = action
            )
        ELSE false
    END
$$;

-- 2. R2-F02: Ship manager self-provision assignment guard
--    - Initial assignment on a new ship MUST be self-assigned by active SHIP_MANAGER (assigned_by = manager_user_id)
--    - Reassignment & decommission close remain OPERATIONS_MANAGER with SHIP_MANAGER_REASSIGN / SHIP_DECOMMISSION
CREATE OR REPLACE FUNCTION casms_core.guard_manager_assignment() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE ship_status text;
DECLARE action text;
BEGIN
    SELECT status INTO ship_status FROM casms_core.ship WHERE id = NEW.ship_id;
    IF TG_OP = 'INSERT' THEN
        action := CASE WHEN EXISTS (SELECT 1 FROM casms_core.ship_manager_assignment WHERE ship_id = NEW.ship_id)
            THEN 'SHIP_MANAGER_REASSIGN' ELSE 'SHIP_MANAGER_ASSIGN' END;
        IF ship_status IS NULL OR ship_status = 'DECOMMISSIONED' OR NEW.assignment_status <> 'ACTIVE'
            OR NEW.effective_from > clock_timestamp()
            OR NOT casms_core.has_fleet_capability(NEW.assigned_by, action)
            OR NOT casms_core.actor_has_role(NEW.manager_user_id, 'SHIP_MANAGER')
            OR (action = 'SHIP_MANAGER_ASSIGN' AND NEW.assigned_by IS DISTINCT FROM NEW.manager_user_id) THEN
            RAISE EXCEPTION 'Invalid ship manager assignment' USING ERRCODE = '23514';
        END IF;
    ELSE
        action := CASE WHEN ship_status = 'DECOMMISSIONED' THEN 'SHIP_DECOMMISSION' ELSE 'SHIP_MANAGER_REASSIGN' END;
        IF OLD.assignment_status <> 'ACTIVE' OR NEW.assignment_status <> 'CLOSED'
            OR (to_jsonb(NEW) - ARRAY['assignment_status','effective_to','ended_by'])
                IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['assignment_status','effective_to','ended_by'])
            OR NOT casms_core.has_fleet_capability(NEW.ended_by, action) THEN
            RAISE EXCEPTION 'Ship manager assignment history cannot be rewritten' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF EXISTS (SELECT 1 FROM casms_core.ship_manager_assignment a WHERE a.ship_id = NEW.ship_id AND a.id <> NEW.id
        AND tstzrange(a.effective_from, a.effective_to, '[)')
            && tstzrange(NEW.effective_from, NEW.effective_to, '[)')) THEN
        RAISE EXCEPTION 'Ship manager effective intervals cannot overlap' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

-- 3. R2-F07: Supplier contract authority — ASM creates/submits, FINANCE_OFFICER approves/terminates
CREATE OR REPLACE FUNCTION casms_core.guard_contract() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' OR NEW.approved_by IS NOT NULL OR NEW.submitted_by IS NOT NULL
            OR NOT casms_core.actor_has_role(NEW.created_by, 'ACTIVITY_SERVICE_MANAGER') THEN
            RAISE EXCEPTION 'Contract starts as an ASM draft' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF NEW.id <> OLD.id OR NEW.supplier_id <> OLD.supplier_id OR NEW.code <> OLD.code
        OR NEW.created_by <> OLD.created_by OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Contract identity cannot change' USING ERRCODE = '23514';
    END IF;
    IF (OLD.submitted_at IS NOT NULL OR OLD.status <> 'DRAFT' OR EXISTS (
            SELECT 1 FROM casms_core.contract_offering r WHERE r.contract_id = OLD.id))
        AND ROW(NEW.valid_from, NEW.valid_to, NEW.signed_on, NEW.document_ref, NEW.terms)
            IS DISTINCT FROM ROW(OLD.valid_from, OLD.valid_to, OLD.signed_on, OLD.document_ref, OLD.terms) THEN
        RAISE EXCEPTION 'Submitted or referenced contract terms cannot change' USING ERRCODE = '23514';
    END IF;
    IF OLD.submitted_at IS NOT NULL AND ROW(NEW.submitted_by, NEW.submitted_at)
            IS DISTINCT FROM ROW(OLD.submitted_by, OLD.submitted_at) THEN
        RAISE EXCEPTION 'Submission audit cannot change' USING ERRCODE = '23514';
    END IF;
    IF OLD.submitted_at IS NULL AND NEW.submitted_at IS NOT NULL
        AND (NEW.status <> 'DRAFT' OR NOT casms_core.actor_has_role(NEW.submitted_by, 'ACTIVITY_SERVICE_MANAGER')
            OR NEW.signed_on IS NULL OR nullif(btrim(NEW.document_ref), '') IS NULL OR nullif(btrim(NEW.terms), '') IS NULL) THEN
        RAISE EXCEPTION 'Signed contract is required for submission' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'ACTIVE' AND OLD.status = 'DRAFT' THEN
        IF OLD.submitted_at IS NULL OR NOT casms_core.actor_has_role(NEW.approved_by, 'FINANCE_OFFICER')
            OR NEW.updated_by <> NEW.approved_by OR NEW.valid_to < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
            OR NOT EXISTS (SELECT 1 FROM casms_core.supplier s WHERE s.id = NEW.supplier_id AND s.status = 'ACTIVE') THEN
            RAISE EXCEPTION 'Invalid contract approval' USING ERRCODE = '23514';
        END IF;
    ELSIF NEW.status IS DISTINCT FROM OLD.status AND NOT (
        OLD.status = 'ACTIVE' AND NEW.status IN ('EXPIRED','TERMINATED')
        AND casms_core.actor_has_role(NEW.updated_by, 'FINANCE_OFFICER')
        AND (NEW.status <> 'EXPIRED' OR NEW.valid_to < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)) THEN
        RAISE EXCEPTION 'Invalid contract transition' USING ERRCODE = '23514';
    END IF;
    IF NOT (NEW.status = 'ACTIVE' AND OLD.status = 'DRAFT')
        AND ROW(NEW.approved_by, NEW.approved_at) IS DISTINCT FROM ROW(OLD.approved_by, OLD.approved_at) THEN
        RAISE EXCEPTION 'Approval audit cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

-- 4. R2-F08: Commercial rate authority — SUPPLIER proposes, FINANCE_OFFICER approves/rejects/retires
CREATE OR REPLACE FUNCTION casms_core.guard_rate() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c
        WHERE c.id = NEW.contract_id AND c.supplier_id = NEW.supplier_id
            AND NEW.effective_from >= c.valid_from AND NEW.effective_to <= c.valid_to) THEN
        RAISE EXCEPTION 'Rate is outside contract dates' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PROPOSED' OR NEW.approved_by IS NOT NULL
            OR NOT casms_core.active_supplier_actor(NEW.proposed_by, NEW.supplier_id) THEN
            RAISE EXCEPTION 'Rate must be proposed by this supplier' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF ROW(NEW.id, NEW.contract_id, NEW.supplier_id, NEW.offering_id, NEW.price_vnd,
           NEW.commission_rate, NEW.effective_from, NEW.effective_to, NEW.proposed_by, NEW.proposed_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.price_vnd,
           OLD.commission_rate, OLD.effective_from, OLD.effective_to, OLD.proposed_by, OLD.proposed_at) THEN
        RAISE EXCEPTION 'Rate content is immutable; propose a successor' USING ERRCODE = '23514';
    END IF;
    IF NOT ((OLD.status = 'PROPOSED' AND NEW.status IN ('APPROVED','REJECTED'))
        OR (OLD.status = 'APPROVED' AND NEW.status = 'RETIRED'))
        OR NOT casms_core.actor_has_role(NEW.updated_by, 'FINANCE_OFFICER') THEN
        RAISE EXCEPTION 'Invalid rate transition' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'APPROVED' THEN
        IF NEW.approved_by IS DISTINCT FROM NEW.updated_by OR NEW.approved_by = NEW.proposed_by
          OR NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c, casms_core.offering o, casms_core.supplier s
             WHERE c.id = NEW.contract_id AND o.id = NEW.offering_id AND s.id = NEW.supplier_id
             AND c.status = 'ACTIVE' AND c.valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
             AND NEW.effective_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
             AND o.status = 'ACTIVE' AND s.status = 'ACTIVE')
          OR EXISTS (SELECT 1 FROM casms_core.contract_offering r
             WHERE r.offering_id = NEW.offering_id AND r.id <> NEW.id AND r.status IN ('APPROVED','RETIRED')
                AND daterange(r.effective_from, r.effective_to, '[]') && daterange(NEW.effective_from, NEW.effective_to, '[]')) THEN
            RAISE EXCEPTION 'Rate is ineligible or overlaps an approved rate' USING ERRCODE = '23514';
        END IF;
    ELSIF ROW(NEW.approved_by, NEW.approved_at) IS DISTINCT FROM ROW(OLD.approved_by, OLD.approved_at) THEN
        RAISE EXCEPTION 'Rate approval audit cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

-- 5. R2-F09: Crew package authority — SUPPLIER or ASM proposes, ACTIVITY_SERVICE_MANAGER approves/retires
--    Relax V2 table CHECK constraint so ASM can confirm ASM-created crew packages directly
--    (SUPPLIER is still strictly blocked from approving via actor_has_role(..., 'ACTIVITY_SERVICE_MANAGER')).
DO $$
DECLARE
    v_conname text;
BEGIN
    SELECT c.conname INTO v_conname
    FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    WHERE n.nspname = 'casms_core'
      AND t.relname = 'supplier_team'
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%approved_by <> proposed_by%'
    LIMIT 1;
    IF v_conname IS NOT NULL THEN
        EXECUTE format('ALTER TABLE casms_core.supplier_team DROP CONSTRAINT %I', v_conname);
    END IF;
END $$;

ALTER TABLE casms_core.supplier_team
    ADD CONSTRAINT supplier_team_approval_actor_check
    CHECK (status = 'PROPOSED' OR approved_by IS NOT NULL);

CREATE OR REPLACE FUNCTION casms_core.guard_team() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status <> 'RETIRED' AND NOT EXISTS (
        SELECT 1 FROM casms_core.supplier s JOIN casms_core.supplier_capability c ON c.supplier_id = s.id
        WHERE s.id = NEW.supplier_id AND s.status = 'ACTIVE' AND s.kind = 'CREW' AND c.capability = NEW.team_type) THEN
        RAISE EXCEPTION 'Team requires an eligible crew supplier' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PROPOSED' OR NEW.approved_by IS NOT NULL OR NEW.proposed_by <> NEW.updated_by
            OR NOT (casms_core.active_supplier_actor(NEW.proposed_by, NEW.supplier_id)
                OR casms_core.actor_has_role(NEW.proposed_by, 'ACTIVITY_SERVICE_MANAGER'))
            OR (NEW.previous_team_id IS NOT NULL AND NOT EXISTS (
                SELECT 1 FROM casms_core.supplier_team t WHERE t.id = NEW.previous_team_id AND t.status IN ('APPROVED','RETIRED')
                    AND t.version + 1 = NEW.version)) THEN
            RAISE EXCEPTION 'Invalid team proposal or version' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF ROW(NEW.id, NEW.supplier_id, NEW.contract_id, NEW.previous_team_id, NEW.code, NEW.name, NEW.team_type,
           NEW.headcount, NEW.contact_name, NEW.price_per_day_vnd, NEW.version, NEW.proposed_by, NEW.proposed_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.supplier_id, OLD.contract_id, OLD.previous_team_id, OLD.code, OLD.name,
           OLD.team_type, OLD.headcount, OLD.contact_name, OLD.price_per_day_vnd, OLD.version, OLD.proposed_by, OLD.proposed_at)
        OR NOT casms_core.actor_has_role(NEW.updated_by, 'ACTIVITY_SERVICE_MANAGER')
        OR NOT ((OLD.status = 'PROPOSED' AND NEW.status = 'APPROVED')
            OR (OLD.status = 'APPROVED' AND NEW.status = 'RETIRED')) THEN
        RAISE EXCEPTION 'Invalid team transition; revise by successor' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'APPROVED' AND (NEW.approved_by IS DISTINCT FROM NEW.updated_by
        OR NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c WHERE c.id = NEW.contract_id
            AND c.supplier_id = NEW.supplier_id AND c.status = 'ACTIVE'
            AND c.valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)) THEN
        RAISE EXCEPTION 'Team approval requires eligible contract and active ASM' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'RETIRED' AND ROW(NEW.approved_by, NEW.approved_at)
        IS DISTINCT FROM ROW(OLD.approved_by, OLD.approved_at) THEN
        RAISE EXCEPTION 'Team approval audit cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

-- 6. R2-F05: Cruise role assignment authority
--    - CRUISE_MANAGER: self-create by CRUISE_MANAGER or handoff by OPERATIONS_MANAGER
--    - ACTIVITY_SERVICE_MANAGER: assigned/reassigned ONLY by the active CRUISE_MANAGER of that cruise
--    - STAFF_MANAGER: assigned/reassigned ONLY by OPERATIONS_MANAGER
CREATE OR REPLACE FUNCTION casms_core.guard_cruise_role_assignment() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.active IS DISTINCT FROM true OR NEW.revoked_at IS NOT NULL OR NEW.revoked_by IS NOT NULL THEN
            RAISE EXCEPTION 'New cruise role assignment must be active without revocation metadata'
                USING ERRCODE = '23514';
        END IF;
        IF NOT casms_core.actor_has_role(NEW.manager_user_id, NEW.assignment_type) THEN
            RAISE EXCEPTION 'Assigned user does not hold active role %', NEW.assignment_type
                USING ERRCODE = '23514';
        END IF;
        IF NEW.assignment_type = 'CRUISE_MANAGER' THEN
            IF NOT (
                casms_core.actor_has_role(NEW.assigned_by, 'OPERATIONS_MANAGER')
                OR (casms_core.actor_has_role(NEW.assigned_by, 'CRUISE_MANAGER')
                    AND NEW.assigned_by = NEW.manager_user_id)
            ) THEN
                RAISE EXCEPTION 'Only CRUISE_MANAGER (self-create) or OPS can assign CRUISE_MANAGER'
                    USING ERRCODE = '23514';
            END IF;
        ELSIF NEW.assignment_type = 'ACTIVITY_SERVICE_MANAGER' THEN
            IF NOT (
                casms_core.actor_has_role(NEW.assigned_by, 'CRUISE_MANAGER')
                AND EXISTS (
                    SELECT 1 FROM casms_core.cruise_manager owner
                    WHERE owner.cruise_id = NEW.cruise_id
                      AND owner.manager_user_id = NEW.assigned_by
                      AND owner.assignment_type = 'CRUISE_MANAGER'
                      AND owner.active = true
                )
            ) THEN
                RAISE EXCEPTION 'Only the assigned CRUISE_MANAGER can assign ACTIVITY_SERVICE_MANAGER'
                    USING ERRCODE = '23514';
            END IF;
        ELSE
            IF NOT casms_core.actor_has_role(NEW.assigned_by, 'OPERATIONS_MANAGER') THEN
                RAISE EXCEPTION 'Only OPERATIONS_MANAGER can assign %', NEW.assignment_type
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF ROW(NEW.id, NEW.cruise_id, NEW.manager_user_id, NEW.assignment_type, NEW.assigned_by, NEW.assigned_at)
           IS DISTINCT FROM
           ROW(OLD.id, OLD.cruise_id, OLD.manager_user_id, OLD.assignment_type, OLD.assigned_by, OLD.assigned_at) THEN
            RAISE EXCEPTION 'Cruise role assignment history fields are immutable; revoke and insert a new assignment'
                USING ERRCODE = '23514';
        END IF;
        IF OLD.active = false THEN
            RAISE EXCEPTION 'Revoked cruise role assignment cannot be modified or reactivated'
                USING ERRCODE = '23514';
        END IF;
        IF OLD.active = true AND NEW.active = false THEN
            IF NEW.revoked_at IS NULL OR NEW.revoked_by IS NULL THEN
                RAISE EXCEPTION 'Revoking a cruise role assignment requires revoked_at and revoked_by'
                    USING ERRCODE = '23514';
            END IF;
            IF NOT (
                casms_core.actor_has_role(NEW.revoked_by, 'OPERATIONS_MANAGER')
                OR casms_core.actor_has_role(NEW.revoked_by, 'ADMIN')
                OR (OLD.assignment_type = 'ACTIVITY_SERVICE_MANAGER'
                    AND casms_core.actor_has_role(NEW.revoked_by, 'CRUISE_MANAGER')
                    AND EXISTS (
                        SELECT 1 FROM casms_core.cruise_manager owner
                        WHERE owner.cruise_id = OLD.cruise_id
                          AND owner.manager_user_id = NEW.revoked_by
                          AND owner.assignment_type = 'CRUISE_MANAGER'
                          AND owner.active = true
                    ))
            ) THEN
                RAISE EXCEPTION 'Unauthorized actor revoking cruise role assignment'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
