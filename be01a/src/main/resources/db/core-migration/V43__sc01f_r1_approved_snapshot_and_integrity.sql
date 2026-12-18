SET search_path = casms_core, public;

-- =============================================================================
-- V43: SC01-F-R1 Approved Snapshot Parity & Route Version Immutability Hardening
-- =============================================================================
-- Additive-only migration (preserves V1..V42 & B40 byte-identical, zero trigger disabling,
-- zero mutation of already-approved historical rows).

-- 1. Freeze buffer classification, optional reserve, and verified cruising-speed provenance
--    directly onto cruise_leg at approval so post-approval reads never depend on live master data
--    and never default OPTIONAL buffers to MANDATORY.
ALTER TABLE casms_core.cruise_leg
    ADD COLUMN IF NOT EXISTS buffer_classification_snapshot varchar(24)
        CHECK (buffer_classification_snapshot IS NULL OR buffer_classification_snapshot IN ('MANDATORY', 'OPTIONAL')),
    ADD COLUMN IF NOT EXISTS optional_reserve_minutes_snapshot integer
        CHECK (optional_reserve_minutes_snapshot IS NULL OR optional_reserve_minutes_snapshot >= 0),
    ADD COLUMN IF NOT EXISTS ship_cruising_speed_knots_snapshot numeric(6, 2)
        CHECK (ship_cruising_speed_knots_snapshot IS NULL OR ship_cruising_speed_knots_snapshot > 0),
    ADD COLUMN IF NOT EXISTS ship_cruising_speed_source_snapshot varchar(200);

-- 2. Extend guard_route_leg_version_integrity() so buffer_classification and
--    optional_reserve_minutes are also strictly immutable once a route_leg_version is CONFIRMED.
CREATE OR REPLACE FUNCTION casms_core.guard_route_leg_version_integrity() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT casms_core.actor_has_role(NEW.created_by, 'OPERATIONS_MANAGER') THEN
            RAISE EXCEPTION 'Only OPS can provision route leg versions' USING ERRCODE = '23514';
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF OLD.status = 'CONFIRMED' THEN
            IF ROW(NEW.origin_port_id, NEW.destination_port_id, NEW.ship_model_version_id, NEW.ship_id,
                   NEW.version, NEW.confirmed_travel_minutes, NEW.planning_buffer_minutes,
                   NEW.buffer_classification, NEW.optional_reserve_minutes,
                   NEW.distance_nautical_miles, NEW.effective_from, NEW.effective_to,
                   NEW.source_reference, NEW.confirmed_by_external, NEW.confirmed_at)
               IS DISTINCT FROM
               ROW(OLD.origin_port_id, OLD.destination_port_id, OLD.ship_model_version_id, OLD.ship_id,
                   OLD.version, OLD.confirmed_travel_minutes, OLD.planning_buffer_minutes,
                   OLD.buffer_classification, OLD.optional_reserve_minutes,
                   OLD.distance_nautical_miles, OLD.effective_from, OLD.effective_to,
                   OLD.source_reference, OLD.confirmed_by_external, OLD.confirmed_at) THEN
                RAISE EXCEPTION 'Confirmed route leg version is immutable; create a new version instead' USING ERRCODE = '23514';
            END IF;
            IF NEW.status = 'DRAFT' THEN
                RAISE EXCEPTION 'Cannot downgrade confirmed route leg version to DRAFT' USING ERRCODE = '23514';
            END IF;
        ELSIF OLD.status = 'RETIRED' AND NEW.status <> 'RETIRED' THEN
            RAISE EXCEPTION 'Retired route leg version cannot be reactivated' USING ERRCODE = '23514';
        END IF;
        NEW.revision := OLD.revision + 1;
    END IF;

    -- Prevent ambiguous overlapping CONFIRMED route versions for the exact same directional scope
    IF NEW.status = 'CONFIRMED' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.route_leg_version r
            WHERE r.id <> NEW.id
              AND r.status = 'CONFIRMED'
              AND r.origin_port_id = NEW.origin_port_id
              AND r.destination_port_id = NEW.destination_port_id
              AND r.ship_model_version_id IS NOT DISTINCT FROM NEW.ship_model_version_id
              AND r.ship_id IS NOT DISTINCT FROM NEW.ship_id
              AND r.effective_from <= NEW.effective_to
              AND r.effective_to >= NEW.effective_from
        ) THEN
            RAISE EXCEPTION 'Overlapping CONFIRMED route leg version exists for same scope and effective window' USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;
