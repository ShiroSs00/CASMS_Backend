SET search_path = casms_core, public;

-- =============================================================================
-- V44: IAM-R01 PASSENGER Role Immutability & Identity Separation Guard
-- =============================================================================
-- Additive-only migration (preserves B40 & V1..V43 byte-identical).
-- Enforces at database level that PASSENGER accounts can never be converted to
-- any other HumanRole, and non-PASSENGER accounts can never be converted to
-- PASSENGER, even under direct SQL UPDATE by the runtime database role.

CREATE OR REPLACE FUNCTION casms_core.guard_passenger_role_immutability() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF OLD.role = 'PASSENGER' AND NEW.role IS DISTINCT FROM 'PASSENGER' THEN
        RAISE EXCEPTION 'PASSENGER_ROLE_IMMUTABLE: PASSENGER account role cannot be changed to %', NEW.role
            USING ERRCODE = '23514';
    END IF;
    IF OLD.role IS DISTINCT FROM 'PASSENGER' AND NEW.role = 'PASSENGER' THEN
        RAISE EXCEPTION 'PASSENGER_ROLE_IMMUTABLE: Non-PASSENGER account role (%) cannot be changed to PASSENGER', OLD.role
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_app_user_passenger_role_immutable ON casms_core.app_user;
CREATE TRIGGER trg_app_user_passenger_role_immutable
    BEFORE UPDATE OF role ON casms_core.app_user
    FOR EACH ROW
    EXECUTE FUNCTION casms_core.guard_passenger_role_immutability();
