SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V19: RBAC-R1 — 9 HumanRole Alignment, Unified Cruise Role Assignments,
-- and Maker/Checker SQL Guards (Additive over V1-V18; zero checksum drift)
-- ============================================================================

-- 1. Expand app_user.role CHECK constraint to the canonical 9 HumanRoles
DO $$
DECLARE
    v_constraint text;
BEGIN
    SELECT c.conname INTO v_constraint
    FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    WHERE n.nspname = 'casms_core'
      AND t.relname = 'app_user'
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%OPERATIONS_MANAGER%'
    LIMIT 1;

    IF v_constraint IS NOT NULL THEN
        EXECUTE format('ALTER TABLE casms_core.app_user DROP CONSTRAINT %I', v_constraint);
    END IF;
END $$;

ALTER TABLE casms_core.app_user
    ADD CONSTRAINT app_user_role_check CHECK (role IN (
        'ADMIN',
        'CRUISE_MANAGER',
        'OPERATIONS_MANAGER',
        'ACTIVITY_SERVICE_MANAGER',
        'SHIP_MANAGER',
        'STAFF_MANAGER',
        'FINANCE_OFFICER',
        'SUPPLIER',
        'PASSENGER'
    ));

-- 2. Extend cruise_manager into a unified cruise role assignment table
--    Preserves 100% of existing ASM rows via DEFAULT 'ACTIVITY_SERVICE_MANAGER'
ALTER TABLE casms_core.cruise_manager
    ADD COLUMN assignment_type varchar(32) NOT NULL DEFAULT 'ACTIVITY_SERVICE_MANAGER'
        CHECK (assignment_type IN ('CRUISE_MANAGER', 'ACTIVITY_SERVICE_MANAGER', 'STAFF_MANAGER')),
    ADD COLUMN revoked_at timestamptz,
    ADD COLUMN revoked_by uuid REFERENCES casms_core.app_user(id);

DROP INDEX IF EXISTS casms_core.one_active_cruise_manager;
CREATE UNIQUE INDEX one_active_cruise_role_assignment
    ON casms_core.cruise_manager(cruise_id, assignment_type)
    WHERE active;

CREATE INDEX idx_cruise_manager_user_type
    ON casms_core.cruise_manager(manager_user_id, assignment_type)
    WHERE active;

-- 3. SQL guard on cruise_manager assignments (role matching + actor authority)
CREATE OR REPLACE FUNCTION casms_core.guard_cruise_role_assignment() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND NEW.active = true AND OLD.active = false) THEN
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
        ELSE
            IF NOT casms_core.actor_has_role(NEW.assigned_by, 'OPERATIONS_MANAGER') THEN
                RAISE EXCEPTION 'Only OPERATIONS_MANAGER can assign %', NEW.assignment_type
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER cruise_role_assignment_guard
    BEFORE INSERT OR UPDATE ON casms_core.cruise_manager
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_role_assignment();

-- 4. SQL Maker/Checker guard on cruise lifecycle (CRUISE_MANAGER makes/submits; OPS approves)
CREATE OR REPLACE FUNCTION casms_core.guard_cruise_maker_checker() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT casms_core.actor_has_role(NEW.created_by, 'CRUISE_MANAGER') THEN
            RAISE EXCEPTION 'Cruise creation requires active CRUISE_MANAGER role'
                USING ERRCODE = '23514';
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF NEW.status = 'PENDING_APPROVAL' AND OLD.status IS DISTINCT FROM 'PENDING_APPROVAL' THEN
            IF NEW.submitted_by IS NULL
               OR NOT casms_core.actor_has_role(NEW.submitted_by, 'CRUISE_MANAGER') THEN
                RAISE EXCEPTION 'Cruise submission requires active CRUISE_MANAGER role'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
        IF NEW.status = 'APPROVED' AND OLD.status IS DISTINCT FROM 'APPROVED' THEN
            IF NEW.approved_by IS NULL
               OR NOT casms_core.actor_has_role(NEW.approved_by, 'OPERATIONS_MANAGER')
               OR (NEW.submitted_by IS NOT NULL AND NEW.approved_by = NEW.submitted_by) THEN
                RAISE EXCEPTION 'Cruise approval requires distinct active OPERATIONS_MANAGER role'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER cruise_maker_checker_guard
    BEFORE INSERT OR UPDATE ON casms_core.cruise
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_maker_checker();

-- 5. Runtime privileges (explicit, idempotent)
GRANT SELECT, INSERT, UPDATE ON casms_core.cruise_manager TO casms_be01a_runtime;
