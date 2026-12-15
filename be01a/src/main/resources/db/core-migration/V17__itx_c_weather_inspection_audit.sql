SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V17: ITX-C — Itinerary Change Audit, Weather Reference & Review History,
-- and Versioned T-3 Inspection Checklist Templates (F07, ITX-09, ITX-10)
-- ============================================================================

-- 1. Itinerary Change Audit (ITX-07)
CREATE TABLE itinerary_change_audit (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    actor_id uuid NOT NULL REFERENCES app_user(id),
    action_type varchar(48) NOT NULL,
    before_revision bigint NOT NULL,
    after_revision bigint NOT NULL,
    before_snapshot jsonb NOT NULL,
    after_snapshot jsonb NOT NULL,
    reason varchar(1000),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_itinerary_audit_cruise ON itinerary_change_audit(cruise_id, created_at DESC);

-- 2. Weather Reference & Decision Review History (ITX-09, SR-DEC-09)
CREATE TABLE weather_reference (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cruise_port_id uuid REFERENCES cruise_port(id),
    cruise_leg_id uuid REFERENCES cruise_leg(id),
    provider_source varchar(120) NOT NULL,
    location_label varchar(200) NOT NULL,
    latitude numeric(9, 6),
    longitude numeric(9, 6),
    forecast_valid_at timestamptz NOT NULL,
    forecast_issued_at timestamptz,
    fetched_at timestamptz NOT NULL DEFAULT now(),
    values_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    units_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    availability_status varchar(24) NOT NULL
        CHECK (availability_status IN ('AVAILABLE', 'STALE', 'UNAVAILABLE', 'OUTSIDE_HORIZON')),
    source_warning varchar(1000),
    created_by uuid NOT NULL REFERENCES app_user(id)
);
CREATE INDEX idx_weather_ref_cruise ON weather_reference(cruise_id, fetched_at DESC);

CREATE TABLE weather_review (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cruise_port_id uuid REFERENCES cruise_port(id),
    cruise_leg_id uuid REFERENCES cruise_leg(id),
    offering_window_id uuid REFERENCES offering_window(id),
    weather_reference_id uuid REFERENCES weather_reference(id),
    observed_impact varchar(1000) NOT NULL CHECK (btrim(observed_impact) <> ''),
    review_status varchar(24) NOT NULL DEFAULT 'REVIEWED'
        CHECK (review_status IN ('PENDING_REVIEW', 'REVIEWED', 'NEEDS_RE_REVIEW')),
    decision varchar(120) NOT NULL CHECK (btrim(decision) <> ''),
    reason varchar(1000) NOT NULL CHECK (btrim(reason) <> ''),
    actor_id uuid NOT NULL REFERENCES app_user(id),
    actor_role varchar(32) NOT NULL,
    reviewed_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_weather_review_cruise ON weather_review(cruise_id, reviewed_at DESC);

-- 3. Versioned Standard T-3 Ship Inspection Checklist Templates (F07, ITX-10)
CREATE TABLE inspection_checklist_template (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    version integer NOT NULL CHECK (version > 0),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    t3_policy varchar(32) NOT NULL DEFAULT 'HOURS_72'
        CHECK (t3_policy IN ('CALENDAR_DAYS_3_VN', 'HOURS_72')),
    t3_policy_confirmed boolean NOT NULL DEFAULT false,
    status varchar(24) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('DRAFT', 'ACTIVE', 'RETIRED')),
    source_reference varchar(500),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (code, version)
);

CREATE TABLE inspection_checklist_template_item (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    template_id uuid NOT NULL REFERENCES inspection_checklist_template(id),
    item_code varchar(60) NOT NULL CHECK (item_code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    label varchar(200) NOT NULL CHECK (btrim(label) <> ''),
    mandatory boolean NOT NULL DEFAULT true,
    seq integer NOT NULL CHECK (seq > 0),
    UNIQUE (template_id, item_code)
);

ALTER TABLE ship_inspection
    ADD COLUMN checklist_template_id uuid REFERENCES inspection_checklist_template(id),
    ADD COLUMN t3_policy varchar(32) NOT NULL DEFAULT 'HOURS_72'
        CHECK (t3_policy IN ('CALENDAR_DAYS_3_VN', 'HOURS_72'));

ALTER TABLE ship_inspection_item
    ADD COLUMN from_standard_template boolean NOT NULL DEFAULT false;

-- 4. Runtime permissions
GRANT SELECT, INSERT ON itinerary_change_audit TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON weather_reference, weather_review TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON inspection_checklist_template, inspection_checklist_template_item TO casms_be01a_runtime;
