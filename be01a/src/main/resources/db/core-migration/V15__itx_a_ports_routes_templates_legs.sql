SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V15: ITX-A — Maritime Port Metadata, Versioned Route Legs, Cruise Template
-- Versions, Cruise Legs with Composite FKs, Shore Timing Columns & Hardened
-- OLD+NEW Post-Approval Freeze Guard (F08)
-- ============================================================================

-- 1. Extend canonical port table with point_kind, coordinates, shore access, status & provenance
ALTER TABLE port
    ADD COLUMN point_kind varchar(24) NOT NULL DEFAULT 'PORT'
        CHECK (point_kind IN ('PORT', 'ANCHORAGE', 'WAYPOINT')),
    ADD COLUMN shore_access_confirmed boolean NOT NULL DEFAULT true,
    ADD COLUMN latitude numeric(9, 6)
        CHECK (latitude IS NULL OR (latitude >= -90 AND latitude <= 90)),
    ADD COLUMN longitude numeric(9, 6)
        CHECK (longitude IS NULL OR (longitude >= -180 AND longitude <= 180)),
    ADD COLUMN status varchar(24) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'RETIRED')),
    ADD COLUMN source_reference varchar(500),
    ADD COLUMN confirmed_by_external varchar(200),
    ADD COLUMN confirmed_at timestamptz,
    ADD COLUMN revision bigint NOT NULL DEFAULT 1,
    ADD COLUMN updated_by uuid REFERENCES app_user(id),
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now(),
    ADD CONSTRAINT port_coordinates_pair_and_nonzero_chk CHECK (
        (latitude IS NULL AND longitude IS NULL)
        OR (latitude IS NOT NULL AND longitude IS NOT NULL AND NOT (latitude = 0 AND longitude = 0))
    ),
    ADD CONSTRAINT port_waypoint_no_shore_access_chk CHECK (
        point_kind <> 'WAYPOINT' OR shore_access_confirmed = false
    );

CREATE FUNCTION guard_port_update() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.updated_by IS NULL OR NOT casms_core.actor_has_role(NEW.updated_by, 'OPERATIONS_MANAGER') THEN
        RAISE EXCEPTION 'Only OPS can update canonical port metadata' USING ERRCODE = '23514';
    END IF;
    IF NEW.id <> OLD.id OR NEW.code <> OLD.code OR NEW.country_code <> OLD.country_code THEN
        RAISE EXCEPTION 'Port immutable identity cannot change' USING ERRCODE = '23514';
    END IF;
    NEW.revision := OLD.revision + 1;
    NEW.updated_at := now();
    RETURN NEW;
END;
$$;
CREATE TRIGGER port_update_guard BEFORE UPDATE ON port
    FOR EACH ROW EXECUTE FUNCTION guard_port_update();

-- 2. Directional, Versioned Route Leg Master (ITX-02)
CREATE TABLE route_leg_version (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    origin_port_id uuid NOT NULL REFERENCES port(id),
    destination_port_id uuid NOT NULL REFERENCES port(id),
    ship_model_version_id uuid REFERENCES ship_model_version(id),
    ship_id uuid REFERENCES ship(id),
    version integer NOT NULL CHECK (version > 0),
    confirmed_travel_minutes integer NOT NULL CHECK (confirmed_travel_minutes > 0),
    planning_buffer_minutes integer NOT NULL DEFAULT 0 CHECK (planning_buffer_minutes >= 0),
    distance_nautical_miles numeric(8, 2) CHECK (distance_nautical_miles IS NULL OR distance_nautical_miles > 0),
    effective_from date NOT NULL,
    effective_to date NOT NULL CHECK (effective_to >= effective_from),
    status varchar(24) NOT NULL DEFAULT 'CONFIRMED' CHECK (status IN ('DRAFT', 'CONFIRMED', 'RETIRED')),
    source_reference varchar(500) NOT NULL CHECK (btrim(source_reference) <> ''),
    confirmed_by_external varchar(200) NOT NULL CHECK (btrim(confirmed_by_external) <> ''),
    confirmed_at timestamptz NOT NULL,
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    revision bigint NOT NULL DEFAULT 1,
    CHECK (origin_port_id <> destination_port_id)
);

CREATE UNIQUE INDEX uq_route_leg_scope_version ON route_leg_version (
    origin_port_id,
    destination_port_id,
    COALESCE(ship_model_version_id, '00000000-0000-0000-0000-000000000000'::uuid),
    COALESCE(ship_id, '00000000-0000-0000-0000-000000000000'::uuid),
    version
);

CREATE INDEX idx_route_leg_lookup ON route_leg_version (origin_port_id, destination_port_id, status);

CREATE FUNCTION guard_route_leg_version_integrity() RETURNS trigger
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
                   NEW.distance_nautical_miles, NEW.effective_from, NEW.effective_to,
                   NEW.source_reference, NEW.confirmed_by_external, NEW.confirmed_at)
               IS DISTINCT FROM
               ROW(OLD.origin_port_id, OLD.destination_port_id, OLD.ship_model_version_id, OLD.ship_id,
                   OLD.version, OLD.confirmed_travel_minutes, OLD.planning_buffer_minutes,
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
            SELECT 1 FROM route_leg_version r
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
CREATE TRIGGER route_leg_version_integrity_guard BEFORE INSERT OR UPDATE ON route_leg_version
    FOR EACH ROW EXECUTE FUNCTION guard_route_leg_version_integrity();

-- 3. Immutable Cruise Template Versions (ITX-03 / ITX-05)
CREATE TABLE cruise_template_version (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    template_id uuid NOT NULL REFERENCES cruise_template(id),
    version integer NOT NULL CHECK (version > 0),
    duration_days integer NOT NULL CHECK (duration_days BETWEEN 1 AND 30),
    duration_nights integer NOT NULL CHECK (duration_nights >= 0 AND duration_nights <= duration_days),
    stops_json jsonb NOT NULL,
    legs_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    standard_regulation_ids jsonb NOT NULL DEFAULT '[]'::jsonb,
    status varchar(24) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('DRAFT', 'ACTIVE', 'RETIRED')),
    source_reference varchar(500),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (template_id, version)
);

CREATE FUNCTION guard_cruise_template_version_immutability() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF OLD.status = 'ACTIVE' AND (
        ROW(NEW.template_id, NEW.version, NEW.duration_days, NEW.duration_nights,
            NEW.stops_json, NEW.legs_json, NEW.standard_regulation_ids, NEW.source_reference)
        IS DISTINCT FROM
        ROW(OLD.template_id, OLD.version, OLD.duration_days, OLD.duration_nights,
            OLD.stops_json, OLD.legs_json, OLD.standard_regulation_ids, OLD.source_reference)
        OR NEW.status = 'DRAFT'
    ) THEN
        RAISE EXCEPTION 'Active cruise template version is immutable; create a new version instead' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER cruise_template_version_immutability_guard BEFORE UPDATE ON cruise_template_version
    FOR EACH ROW EXECUTE FUNCTION guard_cruise_template_version_immutability();

ALTER TABLE cruise
    ADD COLUMN template_version_id uuid REFERENCES cruise_template_version(id);

-- 4. Extend cruise_port with Shore Window Timing & Composite Superkey
ALTER TABLE cruise_port
    ADD COLUMN earliest_disembark_at timestamptz,
    ADD COLUMN all_aboard_deadline_at timestamptz,
    ADD COLUMN shore_access_applicable boolean NOT NULL DEFAULT true,
    ADD COLUMN disembark_prep_minutes integer CHECK (disembark_prep_minutes IS NULL OR disembark_prep_minutes >= 0),
    ADD COLUMN all_aboard_buffer_minutes integer CHECK (all_aboard_buffer_minutes IS NULL OR all_aboard_buffer_minutes >= 0),
    ADD COLUMN timing_source_ref varchar(300),
    ADD CONSTRAINT cruise_port_disembark_after_arrival_chk CHECK (
        earliest_disembark_at IS NULL OR earliest_disembark_at >= arrival_at
    ),
    ADD CONSTRAINT cruise_port_all_aboard_before_dep_chk CHECK (
        all_aboard_deadline_at IS NULL OR all_aboard_deadline_at <= departure_at
    ),
    ADD CONSTRAINT cruise_port_shore_window_order_chk CHECK (
        earliest_disembark_at IS NULL OR all_aboard_deadline_at IS NULL OR earliest_disembark_at <= all_aboard_deadline_at
    ),
    ADD CONSTRAINT cruise_port_cruise_port_ref UNIQUE (id, cruise_id, port_id);

-- 5. Cruise Leg with Composite Stop/Port Ownership & Route Endpoint Integrity
CREATE TABLE cruise_leg (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    seq integer NOT NULL CHECK (seq > 0),
    from_stop_id uuid NOT NULL,
    to_stop_id uuid NOT NULL,
    from_port_id uuid NOT NULL,
    to_port_id uuid NOT NULL,
    route_leg_version_id uuid REFERENCES route_leg_version(id),
    confirmed_duration_minutes_snapshot integer CHECK (confirmed_duration_minutes_snapshot IS NULL OR confirmed_duration_minutes_snapshot > 0),
    buffer_minutes_snapshot integer CHECK (buffer_minutes_snapshot IS NULL OR buffer_minutes_snapshot >= 0),
    provenance_snapshot varchar(500),
    planned_departure_at timestamptz NOT NULL,
    planned_arrival_at timestamptz NOT NULL CHECK (planned_arrival_at > planned_departure_at),
    UNIQUE (cruise_id, seq),
    CHECK (from_stop_id <> to_stop_id),
    CONSTRAINT cruise_leg_from_stop_fk
        FOREIGN KEY (from_stop_id, cruise_id, from_port_id) REFERENCES cruise_port(id, cruise_id, port_id),
    CONSTRAINT cruise_leg_to_stop_fk
        FOREIGN KEY (to_stop_id, cruise_id, to_port_id) REFERENCES cruise_port(id, cruise_id, port_id)
);

CREATE INDEX idx_cruise_leg_cruise ON cruise_leg(cruise_id, seq);

CREATE FUNCTION guard_cruise_leg_route_endpoints() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_route route_leg_version%ROWTYPE;
BEGIN
    IF NEW.route_leg_version_id IS NOT NULL THEN
        SELECT * INTO v_route FROM route_leg_version WHERE id = NEW.route_leg_version_id;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Route leg version not found' USING ERRCODE = '23503';
        END IF;
        IF v_route.origin_port_id <> NEW.from_port_id OR v_route.destination_port_id <> NEW.to_port_id THEN
            RAISE EXCEPTION 'Cruise leg route_leg_version endpoints do not match stop ports' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER cruise_leg_route_endpoints_guard BEFORE INSERT OR UPDATE ON cruise_leg
    FOR EACH ROW EXECUTE FUNCTION guard_cruise_leg_route_endpoints();

-- 6. F08 Fix: Harden guard_approved_cruise_child_freeze() to check BOTH OLD and NEW cruise_id
--    and protect CANCELLED cruises that were previously approved (approved_at IS NOT NULL).
CREATE OR REPLACE FUNCTION guard_approved_cruise_child_freeze() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_old_frozen boolean := false;
    v_new_frozen boolean := false;
BEGIN
    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        SELECT (status IN ('APPROVED', 'IN_PROGRESS', 'COMPLETED')
                OR (status = 'CANCELLED' AND approved_at IS NOT NULL))
          INTO v_old_frozen
        FROM cruise WHERE id = OLD.cruise_id;
    END IF;
    IF TG_OP IN ('INSERT', 'UPDATE') THEN
        SELECT (status IN ('APPROVED', 'IN_PROGRESS', 'COMPLETED')
                OR (status = 'CANCELLED' AND approved_at IS NOT NULL))
          INTO v_new_frozen
        FROM cruise WHERE id = NEW.cruise_id;
    END IF;

    -- Block moving any child row away from or into a frozen cruise!
    IF TG_OP = 'UPDATE' AND OLD.cruise_id <> NEW.cruise_id AND (v_old_frozen OR v_new_frozen) THEN
        RAISE EXCEPTION 'Cannot reassign cruise_id on frozen cruise snapshot table %', TG_TABLE_NAME USING ERRCODE = '23514';
    END IF;

    IF v_old_frozen OR v_new_frozen THEN
        -- Allow operational actual_vnd updates on cruise_cost without touching approved estimated fields
        IF TG_TABLE_NAME = 'cruise_cost' AND TG_OP = 'UPDATE' THEN
            IF ROW(NEW.cruise_id, NEW.cost_group, NEW.cost_type, NEW.description, NEW.estimated_vnd, NEW.derived_source)
               IS NOT DISTINCT FROM
               ROW(OLD.cruise_id, OLD.cost_group, OLD.cost_type, OLD.description, OLD.estimated_vnd, OLD.derived_source) THEN
                RETURN NEW;
            END IF;
        END IF;
        -- Allow inventory status transitions on cruise_cabin while keeping snapshot fields immutable
        IF TG_TABLE_NAME = 'cruise_cabin' AND TG_OP = 'UPDATE' THEN
            IF ROW(NEW.cruise_id, NEW.ship_id, NEW.ship_cabin_id, NEW.cabin_type_id, NEW.cabin_code,
                   NEW.min_occupancy, NEW.max_occupancy, NEW.room_price_vnd)
               IS NOT DISTINCT FROM
               ROW(OLD.cruise_id, OLD.ship_id, OLD.ship_cabin_id, OLD.cabin_type_id, OLD.cabin_code,
                   OLD.min_occupancy, OLD.max_occupancy, OLD.room_price_vnd) THEN
                RETURN NEW;
            END IF;
        END IF;
        RAISE EXCEPTION 'Approved cruise snapshot table % is frozen', TG_TABLE_NAME USING ERRCODE = '23514';
    END IF;

    IF TG_OP = 'UPDATE' AND TG_TABLE_NAME IN ('cruise_cabin_price', 'cruise_team', 'cruise_offering', 'service_package') THEN
        IF OLD.frozen AND NOT NEW.frozen THEN
            RAISE EXCEPTION 'Cannot reset frozen flag on %', TG_TABLE_NAME USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;

CREATE TRIGGER cruise_leg_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_leg
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();

-- 7. Runtime permissions
GRANT UPDATE ON port TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON route_leg_version, cruise_template_version TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON cruise_leg TO casms_be01a_runtime;
