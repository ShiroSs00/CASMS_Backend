SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V41: PRE-DATA GATE / SC-01 HARDENING
--   1. SC01-A: Verified vessel maximum speed (separate from nominal cruising speed)
--              + cruise_leg approval snapshot provenance for distance & max speed
--   2. SC01-B: Full port-stay weather interval metadata + unmapped bulletin region state
--   3. SC01-C: Canonical alert episode revision, material_hash, OPS review linkage
--              + append-only weather_alert_history audit table
-- ============================================================================

-- 1. SC01-A: Ship verified maximum speed (knots) — NEVER backfilled from nominal cruising_speed_knots
ALTER TABLE ship
    ADD COLUMN max_speed_knots numeric(6, 2)
        CHECK (max_speed_knots IS NULL OR (max_speed_knots > 0 AND max_speed_knots <= 60)),
    ADD COLUMN max_speed_source varchar(200),
    ADD COLUMN max_speed_verified_at timestamptz,
    ADD CONSTRAINT ship_speed_coherence_chk CHECK (
        cruising_speed_knots IS NULL OR max_speed_knots IS NULL OR cruising_speed_knots <= max_speed_knots
    ),
    ADD CONSTRAINT ship_max_speed_source_chk CHECK (
        max_speed_knots IS NULL OR (max_speed_source IS NOT NULL AND btrim(max_speed_source) <> '')
    );

-- Freeze distance & verified max speed provenance on approved cruise legs
ALTER TABLE cruise_leg
    ADD COLUMN distance_nautical_miles_snapshot numeric(8, 2),
    ADD COLUMN ship_max_speed_knots_snapshot numeric(6, 2),
    ADD COLUMN ship_max_speed_source_snapshot varchar(200);

-- 2. SC01-B: Weather reference interval coverage & actual manual trigger actor
ALTER TABLE weather_reference
    ADD COLUMN valid_from timestamptz,
    ADD COLUMN valid_until timestamptz,
    ADD COLUMN coverage_note varchar(500),
    ADD COLUMN triggered_by_actor_id uuid REFERENCES app_user(id);

-- Expand weather_bulletin status to explicitly mark unmapped regions (never broadcast to all cruises)
ALTER TABLE weather_bulletin
    ALTER COLUMN status TYPE varchar(48),
    DROP CONSTRAINT IF EXISTS weather_bulletin_status_check;
ALTER TABLE weather_bulletin
    ADD CONSTRAINT weather_bulletin_status_check
        CHECK (status IN ('ACTIVE', 'UNMAPPED_REGION_REQUIRES_OPS_MAPPING', 'SUPERSEDED', 'RETRACTED', 'EXPIRED'));

-- 3. SC01-C: Alert episode revisioning, deterministic material_hash, substantive review & lifecycle
ALTER TABLE weather_alert
    ADD COLUMN alert_revision integer NOT NULL DEFAULT 1 CHECK (alert_revision > 0),
    ADD COLUMN material_hash varchar(64) NOT NULL DEFAULT '',
    ADD COLUMN last_material_change_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN contributing_observations_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN resolved_at timestamptz,
    ADD COLUMN superseded_at timestamptz,
    ADD COLUMN review_decision varchar(120),
    ADD COLUMN review_rationale varchar(1000),
    ADD COLUMN reviewed_by uuid REFERENCES app_user(id),
    ADD COLUMN reviewed_at timestamptz,
    ADD COLUMN reviewed_alert_revision integer;

ALTER TABLE weather_alert
    DROP CONSTRAINT IF EXISTS weather_alert_alert_status_check;
ALTER TABLE weather_alert
    ADD CONSTRAINT weather_alert_alert_status_check
        CHECK (alert_status IN ('OPEN', 'ACKNOWLEDGED', 'REVIEW_REQUIRED', 'RESOLVED', 'RETRACTED', 'SUPERSEDED', 'EXPIRED'));

-- Append-only weather alert lifecycle history (no UPDATE/DELETE for runtime role)
CREATE TABLE weather_alert_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    alert_id uuid NOT NULL REFERENCES weather_alert(id),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    alert_revision integer NOT NULL CHECK (alert_revision > 0),
    event_type varchar(32) NOT NULL
        CHECK (event_type IN ('CREATED', 'MATERIAL_UPDATE', 'ACKNOWLEDGED', 'REVIEWED', 'RESOLVED', 'RETRACTED', 'SUPERSEDED', 'EXPIRED')),
    alert_status varchar(24) NOT NULL,
    review_priority varchar(24) NOT NULL,
    material_hash varchar(64) NOT NULL,
    affected_starts_at timestamptz NOT NULL,
    affected_ends_at timestamptz NOT NULL,
    actor_id uuid REFERENCES app_user(id),
    note varchar(1000),
    recorded_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_weather_alert_history_alert ON weather_alert_history(alert_id, alert_revision DESC, recorded_at DESC);
CREATE INDEX idx_weather_alert_history_cruise ON weather_alert_history(cruise_id, recorded_at DESC);

-- Least-privilege runtime grant (append-only: SELECT, INSERT only)
GRANT SELECT, INSERT ON weather_alert_history TO casms_be01a_runtime;
