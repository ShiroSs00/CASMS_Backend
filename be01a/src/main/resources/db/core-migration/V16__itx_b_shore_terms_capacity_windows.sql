SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V16: ITX-B — Shore Offering Terms, Exclusive/Shared Ship Area Occupancy,
-- and Database-Enforced ONSHORE Offering Window Location & Shore-Window Guards
-- ============================================================================

-- 1. Shore Offering Terms (ITX-01H, ITX-05, ITX-07)
CREATE TABLE shore_offering_terms (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    offering_id uuid NOT NULL UNIQUE REFERENCES offering(id),
    duration_basis varchar(24) NOT NULL CHECK (duration_basis IN ('TOTAL_INCLUSIVE', 'COMPONENT_BASED')),
    outbound_transfer_minutes integer CHECK (outbound_transfer_minutes IS NULL OR outbound_transfer_minutes >= 0),
    activity_duration_minutes integer CHECK (activity_duration_minutes IS NULL OR activity_duration_minutes > 0),
    return_transfer_minutes integer CHECK (return_transfer_minutes IS NULL OR return_transfer_minutes >= 0),
    tour_buffer_minutes integer NOT NULL DEFAULT 0 CHECK (tour_buffer_minutes >= 0),
    total_duration_minutes integer CHECK (total_duration_minutes IS NULL OR total_duration_minutes > 0),
    availability_windows_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    confirmed_capacity integer CHECK (confirmed_capacity IS NULL OR confirmed_capacity > 0),
    effective_from date,
    effective_to date,
    source_reference varchar(500),
    confirmed_by_external varchar(200),
    confirmed_at timestamptz,
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (effective_from IS NULL OR effective_to IS NULL OR effective_to >= effective_from),
    CHECK (
        (duration_basis = 'TOTAL_INCLUSIVE' AND total_duration_minutes IS NOT NULL)
        OR (duration_basis = 'COMPONENT_BASED'
            AND outbound_transfer_minutes IS NOT NULL
            AND activity_duration_minutes IS NOT NULL
            AND return_transfer_minutes IS NOT NULL)
    )
);

-- 2. Distinguish exclusive vs shared ship areas for ITX-06 area overlap checks
ALTER TABLE ship_area
    ADD COLUMN exclusive_occupancy boolean NOT NULL DEFAULT true;

-- 3. Database-enforced ONSHORE offering window location & shore-window guard (F05, AC-16, AC-17)
CREATE FUNCTION guard_offering_window_shore_integrity() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_location_type varchar(16);
    v_offering_id uuid;
    v_dest_port_id uuid;
    v_stop cruise_port%ROWTYPE;
BEGIN
    SELECT o.location_type, o.id
      INTO v_location_type, v_offering_id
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

        SELECT d.port_id INTO v_dest_port_id
        FROM offering_placement op
        JOIN destination d ON d.id = op.destination_id
        WHERE op.offering_id = v_offering_id AND op.destination_id IS NOT NULL
        LIMIT 1;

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
CREATE TRIGGER offering_window_shore_integrity_guard
    BEFORE INSERT OR UPDATE ON offering_window
    FOR EACH ROW EXECUTE FUNCTION guard_offering_window_shore_integrity();

GRANT SELECT, INSERT, UPDATE ON shore_offering_terms TO casms_be01a_runtime;
