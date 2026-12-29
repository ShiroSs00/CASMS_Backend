-- V48:
-- 1. BE-W2-03: Sync fleet_standard_catalog_policy allowed_standard_model_codes with live 3D model codes
-- 2. BE-W2-02: Widen payment_reconciliation.resolution_note to 2000 chars
-- 3. BE-PLAN-04: Update guard_offering_window_shore_integrity() to prioritize cruise_offering.placement_id
--    and only fall back to an ACTIVE offering_placement when placement_id IS NULL.

ALTER TABLE casms_core.fleet_standard_catalog_policy
    ALTER COLUMN allowed_standard_model_codes
    SET DEFAULT 'BHAYA_SOUL,CAPELLA_CRUISE,BHAYA-SOUL-V1.1,CAPELLA-V1.1'::character varying;

UPDATE casms_core.fleet_standard_catalog_policy
   SET allowed_standard_model_codes = 'BHAYA_SOUL,CAPELLA_CRUISE,BHAYA-SOUL-V1.1,CAPELLA-V1.1',
       updated_at = now()
 WHERE id = 1
   AND allowed_standard_model_codes = 'BHAYA_SOUL,CAPELLA_CRUISE';

ALTER TABLE casms_core.payment_reconciliation
    ALTER COLUMN resolution_note TYPE character varying(2000);

CREATE OR REPLACE FUNCTION casms_core.guard_offering_window_shore_integrity() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    v_location_type varchar(16);
    v_offering_id uuid;
    v_placement_id uuid;
    v_dest_port_id uuid;
    v_stop cruise_port%ROWTYPE;
BEGIN
    SELECT o.location_type, o.id, co.placement_id
      INTO v_location_type, v_offering_id, v_placement_id
    FROM cruise_offering co
    JOIN offering o ON o.id = co.offering_id
    WHERE co.id = NEW.cruise_offering_id;

    IF v_location_type = 'ONSHORE' THEN
        IF NEW.cruise_port_id IS NULL THEN
            RAISE EXCEPTION 'ONSHORE offering window requires a valid cruise_port_id' USING ERRCODE = '23514';
        END IF;

        SELECT * INTO v_stop FROM cruise_port WHERE id = NEW.cruise_port_id AND cruise_id = NEW.cruise_id;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Cruise port does not belong to cruise' USING ERRCODE = '23514';
        END IF;

        IF NOT v_stop.shore_access_applicable THEN
            RAISE EXCEPTION 'Selected stop does not allow shore access' USING ERRCODE = '23514';
        END IF;

        IF v_placement_id IS NOT NULL THEN
            SELECT d.port_id INTO v_dest_port_id
            FROM offering_placement op
            JOIN destination d ON d.id = op.destination_id
            WHERE op.id = v_placement_id AND op.destination_id IS NOT NULL;
        ELSE
            SELECT d.port_id INTO v_dest_port_id
            FROM offering_placement op
            JOIN destination d ON d.id = op.destination_id
            WHERE op.offering_id = v_offering_id
              AND op.destination_id IS NOT NULL
              AND op.status = 'ACTIVE'
            ORDER BY op.id
            LIMIT 1;
        END IF;

        IF v_dest_port_id IS NULL OR v_dest_port_id <> v_stop.port_id THEN
            RAISE EXCEPTION 'ONSHORE tour destination port does not match cruise stop port' USING ERRCODE = '23514';
        END IF;

        IF v_stop.earliest_disembark_at IS NOT NULL AND NEW.starts_at < v_stop.earliest_disembark_at THEN
            RAISE EXCEPTION 'ONSHORE offering window starts before earliest_disembark_at' USING ERRCODE = '23514';
        END IF;
        IF v_stop.all_aboard_deadline_at IS NOT NULL AND NEW.ends_at > v_stop.all_aboard_deadline_at THEN
            RAISE EXCEPTION 'ONSHORE offering window ends after all_aboard_deadline_at' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
