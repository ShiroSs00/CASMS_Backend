SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V22: CLEAN-01 — IAM Account Lifecycle, Admin Safety & Assignment Concurrency
-- Additive over V1-V21; zero checksum drift on existing migrations.
-- ============================================================================

-- 1. Serialize cruise_manager writes through identity_write_lock so concurrent
--    disable/role-change and cruise role assignment cannot violate invariants.
CREATE TRIGGER serialize_cruise_manager_write
    BEFORE INSERT OR UPDATE OR DELETE ON casms_core.cruise_manager
    FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();

-- 2. Forbid hard-deleting user accounts and forbid disabling/demoting the last ACTIVE ADMIN.
--    Because serialize_user_write (BEFORE ... FOR EACH STATEMENT) acquires identity_write_lock
--    before this FOR EACH ROW trigger runs, concurrent ADMIN disable/demote requests are
--    strictly serialized at PostgreSQL level.
CREATE OR REPLACE FUNCTION casms_core.guard_app_user_lifecycle_safety() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'User accounts cannot be hard-deleted'
            USING ERRCODE = '23514';
    END IF;

    -- Last active ADMIN protection
    IF OLD.role = 'ADMIN' AND OLD.status = 'ACTIVE'
       AND (NEW.role IS DISTINCT FROM 'ADMIN' OR NEW.status IS DISTINCT FROM 'ACTIVE') THEN
        IF NOT EXISTS (
            SELECT 1 FROM casms_core.app_user
            WHERE role = 'ADMIN' AND status = 'ACTIVE' AND id <> OLD.id
        ) THEN
            RAISE EXCEPTION 'Cannot disable or demote the last active ADMIN account'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    -- Operational dependency protection on disable or incompatible role change
    IF (NEW.status = 'DISABLED' AND OLD.status IS DISTINCT FROM 'DISABLED')
       OR (NEW.role IS DISTINCT FROM OLD.role) THEN
        IF (NEW.status = 'DISABLED' OR NEW.role IS DISTINCT FROM 'SHIP_MANAGER')
           AND EXISTS (
               SELECT 1 FROM casms_core.ship_manager_assignment
               WHERE manager_user_id = OLD.id AND assignment_status = 'ACTIVE'
           ) THEN
            RAISE EXCEPTION 'Active ship manager assignment blocks account lifecycle change'
                USING ERRCODE = '23514';
        END IF;

        IF EXISTS (
            SELECT 1
            FROM casms_core.cruise_manager cm
            JOIN casms_core.cruise c ON c.id = cm.cruise_id
            WHERE cm.manager_user_id = OLD.id
              AND cm.active = true
              AND c.status NOT IN ('COMPLETED', 'CANCELLED')
              AND (NEW.status = 'DISABLED' OR cm.assignment_type IS DISTINCT FROM NEW.role)
        ) THEN
            RAISE EXCEPTION 'Active cruise role assignment blocks account lifecycle change'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER app_user_lifecycle_safety_guard
    BEFORE UPDATE OR DELETE ON casms_core.app_user
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_app_user_lifecycle_safety();
