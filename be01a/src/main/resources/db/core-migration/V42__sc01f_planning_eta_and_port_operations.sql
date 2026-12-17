-- V42: SC01-F Revision 2 — Cruise Manager planning ETA/buffer classification,
-- OPS vessel reference speed provenance, Staff Manager 3-layer operational timeline,
-- narrow timing incidents, append-only actual event corrections, and deduplicated
-- fixed-time activity impact warnings (zero activity mutation).

SET search_path TO casms_core, public;

-- 1. Ship nominal cruising speed provenance (reuses existing cruising_speed_knots & cruising_speed_source)
ALTER TABLE ship
    ADD COLUMN cruising_speed_verified_at timestamptz,
    ADD COLUMN cruising_speed_updated_by uuid REFERENCES app_user(id),
    ADD COLUMN cruising_speed_update_reason varchar(500);

-- 2. Route leg buffer classification & optional reserve (preserves existing MANDATORY semantics by default)
ALTER TABLE route_leg_version
    ADD COLUMN buffer_classification varchar(24) NOT NULL DEFAULT 'MANDATORY'
        CHECK (buffer_classification IN ('MANDATORY', 'OPTIONAL')),
    ADD COLUMN optional_reserve_minutes integer NOT NULL DEFAULT 0
        CHECK (optional_reserve_minutes >= 0);

-- 3. Harden append-only actual_stop_event with idempotency, versioned correction & discrepancy flags
ALTER TABLE actual_stop_event
    ADD COLUMN client_event_id uuid,
    ADD COLUMN supersedes_event_id uuid REFERENCES actual_stop_event(id),
    ADD COLUMN correction_reason varchar(500),
    ADD COLUMN event_version integer NOT NULL DEFAULT 1 CHECK (event_version > 0),
    ADD COLUMN is_canonical boolean NOT NULL DEFAULT true,
    ADD COLUMN exceeds_max_speed_flag boolean NOT NULL DEFAULT false,
    ADD COLUMN discrepancy_note varchar(500);

CREATE UNIQUE INDEX uq_actual_stop_event_client_id
    ON actual_stop_event(client_event_id)
    WHERE client_event_id IS NOT NULL;

CREATE INDEX idx_actual_stop_event_canonical
    ON actual_stop_event(cruise_id, cruise_port_id, event_type)
    WHERE is_canonical = true;

-- Runtime needs UPDATE solely to mark a superseded event is_canonical = false (never DELETE)
GRANT UPDATE (is_canonical) ON actual_stop_event TO casms_be01a_runtime;

-- 4. Narrow voyage timing incident record (trip timing-affecting reports only)
CREATE TABLE voyage_timing_incident (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cruise_port_id uuid REFERENCES cruise_port(id),
    cruise_leg_id uuid REFERENCES cruise_leg(id),
    category varchar(32) NOT NULL
        CHECK (category IN ('WEATHER', 'TECHNICAL_DELAY', 'PORT_RESTRICTION', 'OPERATIONAL', 'OTHER')),
    status varchar(24) NOT NULL DEFAULT 'OPEN'
        CHECK (status IN ('OPEN', 'MONITORING', 'RESOLVED')),
    delay_known boolean NOT NULL DEFAULT false,
    reported_delay_minutes integer CHECK (reported_delay_minutes IS NULL OR reported_delay_minutes >= 0),
    public_safe_summary varchar(500),
    internal_note varchar(1000),
    occurred_at timestamptz NOT NULL,
    reported_at timestamptz NOT NULL DEFAULT now(),
    resolved_at timestamptz,
    reported_by uuid NOT NULL REFERENCES app_user(id),
    resolved_by uuid REFERENCES app_user(id),
    client_request_id uuid,
    revision integer NOT NULL DEFAULT 1 CHECK (revision > 0),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uq_voyage_timing_incident_client_req
    ON voyage_timing_incident(client_request_id)
    WHERE client_request_id IS NOT NULL;
CREATE INDEX idx_voyage_timing_incident_cruise
    ON voyage_timing_incident(cruise_id, status, reported_at DESC);

-- 5. Layer 2 ESTIMATED operational ETD/ETA (separate from immutable cruise_port APPROVED PLAN)
CREATE TABLE operational_stop_estimate (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cruise_port_id uuid NOT NULL REFERENCES cruise_port(id),
    incident_id uuid REFERENCES voyage_timing_incident(id),
    estimate_revision integer NOT NULL CHECK (estimate_revision > 0),
    is_current boolean NOT NULL DEFAULT true,
    estimated_arrival_at timestamptz,
    estimated_departure_at timestamptz,
    source_kind varchar(32) NOT NULL
        CHECK (source_kind IN ('STAFF_REPORTED_ABSOLUTE', 'STAFF_REPORTED_DELTA', 'DOWNSTREAM_PROJECTION')),
    applied_delta_minutes integer,
    base_revision integer,
    public_safe_reason varchar(500),
    internal_note varchar(1000),
    client_request_id uuid,
    recorded_by uuid NOT NULL REFERENCES app_user(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (cruise_port_id, estimate_revision),
    CHECK (estimated_arrival_at IS NOT NULL OR estimated_departure_at IS NOT NULL),
    CHECK (estimated_arrival_at IS NULL OR estimated_departure_at IS NULL OR estimated_departure_at >= estimated_arrival_at)
);

CREATE UNIQUE INDEX uq_operational_stop_estimate_current
    ON operational_stop_estimate(cruise_port_id)
    WHERE is_current = true;
CREATE UNIQUE INDEX uq_operational_stop_estimate_client_req
    ON operational_stop_estimate(client_request_id, cruise_port_id)
    WHERE client_request_id IS NOT NULL;
CREATE INDEX idx_operational_stop_estimate_cruise
    ON operational_stop_estimate(cruise_id, is_current, recorded_at DESC);

-- 6. Deduplicated fixed-time activity impact warnings (never mutates offering_window!)
CREATE TABLE operational_activity_impact_warning (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cruise_port_id uuid NOT NULL REFERENCES cruise_port(id),
    offering_window_id uuid NOT NULL REFERENCES offering_window(id),
    cruise_offering_id uuid NOT NULL REFERENCES cruise_offering(id),
    conflict_code varchar(48) NOT NULL,
    severity varchar(24) NOT NULL DEFAULT 'WARNING'
        CHECK (severity IN ('INFO', 'WARNING', 'HIGH')),
    material_hash varchar(64) NOT NULL,
    status varchar(24) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'CLEARED')),
    effective_stop_arrival_at timestamptz,
    effective_stop_departure_at timestamptz,
    fixed_activity_starts_at timestamptz NOT NULL,
    fixed_activity_ends_at timestamptz NOT NULL,
    summary varchar(1000) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    cleared_at timestamptz
);

CREATE UNIQUE INDEX uq_op_activity_impact_active
    ON operational_activity_impact_warning(offering_window_id, conflict_code)
    WHERE status = 'ACTIVE';
CREATE INDEX idx_op_activity_impact_cruise
    ON operational_activity_impact_warning(cruise_id, status, updated_at DESC);

-- Least-privilege runtime grants (no DELETE)
GRANT SELECT, INSERT, UPDATE ON voyage_timing_incident TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON operational_stop_estimate TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON operational_activity_impact_warning TO casms_be01a_runtime;

-- =============================================================================
-- 7. Narrow OPS reference planning-speed governance permission in guard_ship()
-- =============================================================================
-- Preserves all SHIP_MANAGER / SHIP_DECOMMISSION / SHIP_MANAGER_REASSIGN guards
-- while allowing OPERATIONS_MANAGER to update ONLY cruising_speed_* columns
-- (never name, operating_capacity, status, decommission_reason, or max_speed_*).
CREATE OR REPLACE FUNCTION casms_core.guard_ship()
RETURNS trigger
LANGUAGE plpgsql
SET search_path TO 'pg_catalog', 'casms_core'
AS $function$
DECLARE model_capacity integer;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'ACTIVE' OR NOT casms_core.has_fleet_capability(NEW.created_by, 'SHIP_PROVISION')
            OR NOT casms_core.has_fleet_capability(NEW.created_by, 'SHIP_MANAGER_ASSIGN')
            OR NEW.updated_by <> NEW.created_by THEN
            RAISE EXCEPTION 'Initial ship provisioning requires two explicit capabilities' USING ERRCODE = '23514';
        END IF;
    ELSE
        IF OLD.status = 'DECOMMISSIONED' OR ROW(NEW.id, NEW.code, NEW.model_version_id, NEW.registration_number,
               NEW.registration_country, NEW.created_at, NEW.created_by)
            IS DISTINCT FROM ROW(OLD.id, OLD.code, OLD.model_version_id, OLD.registration_number,
               OLD.registration_country, OLD.created_at, OLD.created_by) THEN
            RAISE EXCEPTION 'Ship identity and model binding are immutable' USING ERRCODE = '23514';
        END IF;
        IF NEW.status = 'DECOMMISSIONED' THEN
            IF NOT casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_DECOMMISSION')
                OR nullif(btrim(NEW.decommission_reason), '') IS NULL
                OR ROW(NEW.name, NEW.operating_capacity) IS DISTINCT FROM ROW(OLD.name, OLD.operating_capacity) THEN
                RAISE EXCEPTION 'Ship decommissioning capability and reason required' USING ERRCODE = '23514';
            END IF;
        ELSIF NOT casms_core.manages_ship(NEW.updated_by, NEW.id) THEN
            IF casms_core.actor_has_role(NEW.updated_by, 'OPERATIONS_MANAGER')
                AND ROW(NEW.name, NEW.operating_capacity, NEW.status, NEW.decommission_reason,
                        NEW.max_speed_knots, NEW.max_speed_source)
                    IS NOT DISTINCT FROM ROW(OLD.name, OLD.operating_capacity, OLD.status, OLD.decommission_reason,
                        OLD.max_speed_knots, OLD.max_speed_source) THEN
                NULL; -- Narrow OPS reference planning-speed governance update allowed
            ELSIF NOT casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_MANAGER_REASSIGN')
                OR ROW(NEW.name, NEW.operating_capacity, NEW.status)
                    IS DISTINCT FROM ROW(OLD.name, OLD.operating_capacity, OLD.status) THEN
                RAISE EXCEPTION 'Ship changes require the assigned manager' USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    SELECT v.capacity INTO model_capacity FROM casms_core.ship_model_version v
        JOIN casms_core.ship_model m ON m.id = v.model_id
        WHERE v.id = NEW.model_version_id AND v.status = 'ACTIVE' AND (TG_OP = 'UPDATE' OR m.status = 'ACTIVE');
    IF NOT FOUND OR NEW.operating_capacity > model_capacity
        OR EXISTS (SELECT 1 FROM casms_core.ship_area a
            WHERE a.ship_id = NEW.id AND a.operating_capacity > NEW.operating_capacity) THEN
        RAISE EXCEPTION 'Ship operating capacity or model is invalid' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$function$;
