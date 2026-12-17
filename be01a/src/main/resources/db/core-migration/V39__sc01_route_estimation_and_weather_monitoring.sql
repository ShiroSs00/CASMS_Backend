SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V39: SC-01 Phase B7A & B8A — Maritime Route Planning Speed,
--      Weather Reference Provenance, Official Weather Bulletins & OPS Alert Inbox
-- ============================================================================

-- 1. SC-BE07: Minimal optional planning cruising speed on ship (knots, planning only)
ALTER TABLE ship
    ADD COLUMN cruising_speed_knots numeric(6, 2)
        CHECK (cruising_speed_knots IS NULL OR (cruising_speed_knots > 0 AND cruising_speed_knots <= 60)),
    ADD COLUMN cruising_speed_source varchar(200);

-- 2. SC-BE08: Weather reference provenance (distinguish SYSTEM_JOB vs MANUAL_USER,
--    MODEL_FORECAST vs OFFICIAL_BULLETIN, PORT_ONLY vs PORT_AND_VERIFIED_LEG)
ALTER TABLE weather_reference
    ALTER COLUMN created_by DROP NOT NULL;

ALTER TABLE weather_reference
    ADD COLUMN source_origin varchar(24) NOT NULL DEFAULT 'MANUAL_USER'
        CHECK (source_origin IN ('MANUAL_USER', 'SYSTEM_JOB', 'OFFICIAL_MANUAL_INGEST')),
    ADD COLUMN source_classification varchar(24) NOT NULL DEFAULT 'MODEL_FORECAST'
        CHECK (source_classification IN ('MODEL_FORECAST', 'OFFICIAL_BULLETIN')),
    ADD COLUMN coverage_scope varchar(24) NOT NULL DEFAULT 'PORT_ONLY'
        CHECK (coverage_scope IN ('PORT_ONLY', 'PORT_AND_VERIFIED_LEG', 'REGION_BULLETIN')),
    ADD COLUMN cruise_schedule_revision bigint;

ALTER TABLE weather_reference
    ADD CONSTRAINT weather_ref_actor_origin_chk CHECK (
        (source_origin = 'SYSTEM_JOB' AND created_by IS NULL)
        OR (source_origin <> 'SYSTEM_JOB' AND created_by IS NOT NULL)
    );

-- 3. SC-BE08: Official Weather Bulletins (manual ingestion when no verified live feed is configured)
CREATE TABLE weather_bulletin (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    external_event_id varchar(120) NOT NULL CHECK (btrim(external_event_id) <> ''),
    bulletin_version integer NOT NULL DEFAULT 1 CHECK (bulletin_version > 0),
    issuer varchar(200) NOT NULL CHECK (btrim(issuer) <> ''),
    source_url varchar(500),
    source_reference varchar(500) NOT NULL CHECK (btrim(source_reference) <> ''),
    ingestion_mode varchar(32) NOT NULL DEFAULT 'MANUAL_INGESTION'
        CHECK (ingestion_mode IN ('MANUAL_INGESTION', 'VERIFIED_FEED')),
    hazard_type varchar(48) NOT NULL CHECK (btrim(hazard_type) <> ''),
    official_severity varchar(32) NOT NULL CHECK (btrim(official_severity) <> ''),
    region_code varchar(64) NOT NULL CHECK (btrim(region_code) <> ''),
    affected_port_ids jsonb NOT NULL DEFAULT '[]'::jsonb,
    title varchar(300) NOT NULL CHECK (btrim(title) <> ''),
    summary varchar(2000) NOT NULL CHECK (btrim(summary) <> ''),
    issued_at timestamptz,
    effective_from timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > effective_from),
    received_at timestamptz NOT NULL DEFAULT now(),
    status varchar(24) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'SUPERSEDED', 'RETRACTED', 'EXPIRED')),
    retracted_at timestamptz,
    retraction_reason varchar(500),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (external_event_id, bulletin_version)
);
CREATE INDEX idx_weather_bulletin_active ON weather_bulletin(status, effective_from, expires_at);

-- 4. SC-BE08: Durable OPS In-App Weather Alert Inbox (deduped, reopenable on material escalation)
CREATE TABLE weather_alert (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cruise_port_id uuid REFERENCES cruise_port(id),
    cruise_leg_id uuid REFERENCES cruise_leg(id),
    weather_reference_id uuid REFERENCES weather_reference(id),
    weather_bulletin_id uuid REFERENCES weather_bulletin(id),
    dedup_key varchar(200) NOT NULL CHECK (btrim(dedup_key) <> ''),
    cruise_schedule_revision bigint NOT NULL CHECK (cruise_schedule_revision > 0),
    source_classification varchar(24) NOT NULL
        CHECK (source_classification IN ('MODEL_FORECAST', 'OFFICIAL_BULLETIN')),
    provider_source varchar(120) NOT NULL CHECK (btrim(provider_source) <> ''),
    hazard_type varchar(48) NOT NULL CHECK (btrim(hazard_type) <> ''),
    review_priority varchar(24) NOT NULL
        CHECK (review_priority IN ('INFO', 'LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    official_severity varchar(32),
    coverage_scope varchar(24) NOT NULL
        CHECK (coverage_scope IN ('PORT_ONLY', 'PORT_AND_VERIFIED_LEG', 'REGION_BULLETIN')),
    availability_status varchar(24) NOT NULL
        CHECK (availability_status IN ('AVAILABLE', 'STALE', 'UNAVAILABLE', 'OUTSIDE_HORIZON')),
    affected_starts_at timestamptz NOT NULL,
    affected_ends_at timestamptz NOT NULL CHECK (affected_ends_at >= affected_starts_at),
    forecast_valid_at timestamptz,
    forecast_issued_at timestamptz,
    fetched_at timestamptz NOT NULL DEFAULT now(),
    values_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    units_json jsonb NOT NULL DEFAULT '{}'::jsonb,
    reason varchar(1000) NOT NULL CHECK (btrim(reason) <> ''),
    alert_status varchar(24) NOT NULL DEFAULT 'OPEN'
        CHECK (alert_status IN ('OPEN', 'ACKNOWLEDGED', 'REVIEW_REQUIRED', 'SUPERSEDED', 'RETRACTED')),
    material_update_count integer NOT NULL DEFAULT 0 CHECK (material_update_count >= 0),
    acknowledged_by uuid REFERENCES app_user(id),
    acknowledged_at timestamptz,
    acknowledgement_note varchar(1000),
    linked_review_id uuid REFERENCES weather_review(id),
    email_delivery_status varchar(32) NOT NULL DEFAULT 'NOT_CONFIGURED'
        CHECK (email_delivery_status IN ('NOT_CONFIGURED', 'SENT', 'FAILED', 'SKIPPED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (cruise_id, dedup_key)
);
CREATE INDEX idx_weather_alert_inbox ON weather_alert(alert_status, review_priority, affected_starts_at);
CREATE INDEX idx_weather_alert_cruise ON weather_alert(cruise_id, updated_at DESC);

-- 5. Least-privilege runtime grants
GRANT SELECT, INSERT, UPDATE ON weather_bulletin, weather_alert TO casms_be01a_runtime;
