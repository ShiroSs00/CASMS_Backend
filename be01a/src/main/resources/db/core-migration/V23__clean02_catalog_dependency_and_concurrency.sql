SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V23: CLEAN-02 — Supplier & Commercial Catalog Concurrency & Dependency Guards
-- Additive over V1-V22; zero checksum drift on existing migrations.
-- ============================================================================

-- 1. Serialize cruise_team and cruise_offering writes through identity_write_lock
--    so concurrent contract termination / resource retirement and cruise attachment
--    cannot violate invariants.
CREATE TRIGGER serialize_cruise_team_write
    BEFORE INSERT OR UPDATE OR DELETE ON casms_core.cruise_team
    FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();

CREATE TRIGGER serialize_cruise_offering_write
    BEFORE INSERT OR UPDATE OR DELETE ON casms_core.cruise_offering
    FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();

-- 2. Protect committed cruises (APPROVED / IN_PROGRESS) against manual termination
--    or retirement of referenced supplier contracts, commercial rates, offerings,
--    and crew packages (while allowing historical COMPLETED/CANCELLED cruises and
--    allowing team version supersession when a successor version exists).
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
    ELSIF TG_TABLE_NAME = 'supplier_team' THEN
        IF NEW.status = 'RETIRED' AND OLD.status IS DISTINCT FROM 'RETIRED' THEN
            -- Allow supersession when a successor version references this team
            IF NOT EXISTS (
                SELECT 1 FROM casms_core.supplier_team succ WHERE succ.previous_team_id = OLD.id
            ) AND EXISTS (
                SELECT 1 FROM casms_core.cruise_team ct
                JOIN casms_core.cruise c ON c.id = ct.cruise_id
                WHERE ct.supplier_team_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) THEN
                RAISE EXCEPTION 'Cannot retire crew package referenced by an APPROVED or IN_PROGRESS cruise'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER contract_committed_cruise_guard
    BEFORE UPDATE ON casms_core.supplier_contract
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_committed_cruise_catalog_dependency();

CREATE TRIGGER rate_committed_cruise_guard
    BEFORE UPDATE ON casms_core.contract_offering
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_committed_cruise_catalog_dependency();

CREATE TRIGGER offering_committed_cruise_guard
    BEFORE UPDATE ON casms_core.offering
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_committed_cruise_catalog_dependency();

CREATE TRIGGER team_committed_cruise_guard
    BEFORE UPDATE ON casms_core.supplier_team
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_committed_cruise_catalog_dependency();
