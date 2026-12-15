SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V24: CLEAN-02.1 — Deferred Team Supersession SQL Guard
-- Additive over V1-V23; zero checksum drift on existing migrations.
-- Ensures a supplier_team referenced by an APPROVED or IN_PROGRESS cruise
-- CANNOT be retired unless a successor version (previous_team_id = OLD.id)
-- is actually APPROVED by transaction commit time (PROPOSED is rejected).
-- ============================================================================

-- 1. Delegate supplier_team committed-cruise check from immediate BEFORE trigger
--    to the deferred constraint trigger below while keeping immediate checks for
--    supplier_contract, contract_offering, and offering.
CREATE OR REPLACE FUNCTION casms_core.guard_committed_cruise_catalog_dependency() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_TABLE_NAME = 'supplier_contract' THEN
        IF NEW.status = 'TERMINATED' AND OLD.status IS DISTINCT FROM 'TERMINATED' THEN
            IF EXISTS (
                SELECT 1 FROM casms_core.cruise_team ct
                JOIN casms_core.cruise c ON c.id = ct.cruise_id
                WHERE ct.contract_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) OR EXISTS (
                SELECT 1 FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.contract_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) THEN
                RAISE EXCEPTION 'Cannot terminate contract referenced by an APPROVED or IN_PROGRESS cruise'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    ELSIF TG_TABLE_NAME = 'contract_offering' THEN
        IF NEW.status = 'RETIRED' AND OLD.status IS DISTINCT FROM 'RETIRED' THEN
            IF EXISTS (
                SELECT 1 FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.rate_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) THEN
                RAISE EXCEPTION 'Cannot retire commercial rate referenced by an APPROVED or IN_PROGRESS cruise'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    ELSIF TG_TABLE_NAME = 'offering' THEN
        IF NEW.status = 'RETIRED' AND OLD.status IS DISTINCT FROM 'RETIRED' THEN
            IF EXISTS (
                SELECT 1 FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.offering_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) THEN
                RAISE EXCEPTION 'Cannot retire offering referenced by an APPROVED or IN_PROGRESS cruise'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- 2. Deferred commit-time verification for supplier_team retirement:
--    Blocks direct SQL or manual retirement if referenced by an APPROVED/IN_PROGRESS
--    cruise unless an APPROVED successor exists at commit time.
CREATE OR REPLACE FUNCTION casms_core.check_team_supersession_at_commit() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status = 'RETIRED' AND OLD.status IS DISTINCT FROM 'RETIRED' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise_team ct
            JOIN casms_core.cruise c ON c.id = ct.cruise_id
            WHERE ct.supplier_team_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
        ) AND NOT EXISTS (
            SELECT 1 FROM casms_core.supplier_team succ
            WHERE succ.previous_team_id = OLD.id AND succ.status = 'APPROVED'
        ) THEN
            RAISE EXCEPTION 'Cannot retire crew package referenced by an APPROVED or IN_PROGRESS cruise without an APPROVED successor'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER team_committed_cruise_supersession_guard
    AFTER UPDATE ON casms_core.supplier_team
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION casms_core.check_team_supersession_at_commit();
