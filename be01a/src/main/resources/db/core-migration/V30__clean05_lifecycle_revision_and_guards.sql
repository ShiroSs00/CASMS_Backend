-- ============================================================================
-- CLEAN-05: Cruise Lifecycle Aggregate Revision Triggers & Runtime Grants
-- Preserves V1-V29 byte-for-byte. Zero changes to existing migrations.
-- ============================================================================

SET search_path TO casms_core, public;

-- 1. F05 & CLEAN05-04: Ensure shore_trip_confirmation, cruise_cabin, and cruise_manager mutations
-- bump the DRAFT cruise aggregate revision atomically (at most once per transaction).
CREATE TRIGGER shore_trip_confirmation_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.shore_trip_confirmation
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER cruise_cabin_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.cruise_cabin
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER cruise_manager_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.cruise_manager
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

-- 2. CLEAN05-02: Prevent substituting cruise.template_version_id or cruise.template_id once bound
CREATE OR REPLACE FUNCTION casms_core.guard_cruise_template_immutability() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF (OLD.template_id IS NOT NULL AND OLD.template_id IS DISTINCT FROM NEW.template_id)
        OR (OLD.template_version_id IS NOT NULL AND OLD.template_version_id IS DISTINCT FROM NEW.template_version_id) THEN
        RAISE EXCEPTION 'Cruise template_id and template_version_id are immutable after binding'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER cruise_template_immutability_guard
    BEFORE UPDATE ON casms_core.cruise
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_template_immutability();

-- 3. CLEAN05-04: Allow DRAFT ship replacement to cascade cruise.ship_id cleanly to ship_inspection
ALTER TABLE casms_core.ship_inspection
    DROP CONSTRAINT ship_inspection_cruise_ship_fk,
    ADD CONSTRAINT ship_inspection_cruise_ship_fk
        FOREIGN KEY (cruise_id, ship_id) REFERENCES casms_core.cruise(id, ship_id) ON UPDATE CASCADE;

-- 4. Idempotent runtime privileges for DRAFT cleanup/reconciliation & template lifecycle
GRANT DELETE ON casms_core.cruise_cabin TO casms_be01a_runtime;
GRANT DELETE ON casms_core.cruise_cabin_price TO casms_be01a_runtime;
GRANT DELETE ON casms_core.cruise_team TO casms_be01a_runtime;
GRANT UPDATE ON casms_core.cruise_template TO casms_be01a_runtime;
GRANT UPDATE ON casms_core.cruise_template_version TO casms_be01a_runtime;
