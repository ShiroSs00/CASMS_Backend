-- ============================================================================
-- P03.1: Residual Hardening (R04 Template Version Composite FK + R06 Aggregate Revision)
-- Preserves V1-V27 byte-for-byte. Zero changes to existing migrations.
-- ============================================================================

SET search_path TO casms_core, public;

-- 1. R04: Enforce cruise(template_version_id, template_id) belongs to the same template at DB level
ALTER TABLE casms_core.cruise_template_version
    ADD CONSTRAINT cruise_template_version_template_ref UNIQUE (id, template_id);

ALTER TABLE casms_core.cruise
    ADD CONSTRAINT cruise_template_version_same_template_fk
    FOREIGN KEY (template_version_id, template_id)
    REFERENCES casms_core.cruise_template_version(id, template_id);

-- 2. R06: Aggregate revision bump trigger for all DRAFT cruise planning child mutations (at most once per transaction per cruise)
CREATE OR REPLACE FUNCTION casms_core.bump_cruise_aggregate_revision() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_cruise_id uuid;
    v_tx_key text;
BEGIN
    IF TG_OP = 'DELETE' THEN
        v_cruise_id := OLD.cruise_id;
    ELSE
        v_cruise_id := NEW.cruise_id;
    END IF;

    IF v_cruise_id IS NOT NULL THEN
        v_tx_key := 'casms.rev_bumped_' || replace(v_cruise_id::text, '-', '');
        IF coalesce(current_setting(v_tx_key, true), '') <> '1' THEN
            PERFORM set_config(v_tx_key, '1', true);
            -- cruise_revision BEFORE UPDATE trigger automatically increments revision := OLD.revision + 1
            UPDATE casms_core.cruise
               SET updated_at = now()
             WHERE id = v_cruise_id
               AND status = 'DRAFT';
        END IF;
    END IF;

    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER cruise_offering_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.cruise_offering
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER offering_window_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.offering_window
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER service_package_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.service_package
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER service_package_offering_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.service_package_offering
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER cruise_cost_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.cruise_cost
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER cruise_cabin_price_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.cruise_cabin_price
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER cruise_team_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.cruise_team
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER cruise_port_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.cruise_port
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();

CREATE TRIGGER cruise_leg_bump_cruise_revision
    AFTER INSERT OR UPDATE OR DELETE ON casms_core.cruise_leg
    FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();
