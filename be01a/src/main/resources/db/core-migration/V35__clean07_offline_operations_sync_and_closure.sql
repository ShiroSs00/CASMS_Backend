-- ============================================================================
-- V35: CLEAN-07 Offline Operational Foundation, Post-Voyage Sync & Data Closure
-- Additive migration preserving V1-V34 checksums and all historical records.
-- ============================================================================

SET LOCAL search_path = casms_core, pg_catalog;

-- 1. Immutable Versioned Operational Snapshot (CLEAN-07A)
CREATE TABLE offline_operational_snapshot (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    ship_id uuid NOT NULL REFERENCES ship(id),
    actor_type varchar(16) NOT NULL CHECK (actor_type IN ('DEVICE', 'HUMAN')),
    device_id uuid REFERENCES pos_device(id),
    actor_user_id uuid REFERENCES app_user(id),
    pos_placement_id uuid REFERENCES pos_placement(id),
    snapshot_version bigint NOT NULL CHECK (snapshot_version >= 1),
    payload_json jsonb NOT NULL,
    payload_checksum varchar(64) NOT NULL,
    server_signature varchar(64) NOT NULL,
    capture_valid_from timestamptz NOT NULL,
    capture_valid_until timestamptz NOT NULL,
    issued_at timestamptz NOT NULL DEFAULT now(),
    CHECK (capture_valid_until > capture_valid_from),
    CHECK ((actor_type = 'DEVICE' AND device_id IS NOT NULL AND actor_user_id IS NULL)
        OR (actor_type = 'HUMAN' AND actor_user_id IS NOT NULL AND device_id IS NULL))
);

CREATE UNIQUE INDEX uq_offline_snapshot_device_ver
    ON offline_operational_snapshot (cruise_id, device_id, snapshot_version)
    WHERE device_id IS NOT NULL;

CREATE UNIQUE INDEX uq_offline_snapshot_human_ver
    ON offline_operational_snapshot (cruise_id, actor_user_id, snapshot_version)
    WHERE actor_user_id IS NOT NULL;

CREATE INDEX idx_offline_snapshot_cruise ON offline_operational_snapshot (cruise_id, issued_at DESC);

CREATE TRIGGER offline_operational_snapshot_immutable
    BEFORE UPDATE OR DELETE ON offline_operational_snapshot
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();

-- 2. Extend offline_session with snapshot lineage & separated capture/upload validity
ALTER TABLE offline_session
    ADD COLUMN snapshot_id uuid REFERENCES offline_operational_snapshot(id),
    ADD COLUMN capture_valid_from timestamptz,
    ADD COLUMN capture_valid_until timestamptz,
    ADD COLUMN upload_valid_until timestamptz,
    ADD COLUMN revoked_at timestamptz,
    ADD COLUMN revoked_reason varchar(200);

UPDATE offline_session
SET capture_valid_from = issued_at,
    capture_valid_until = expires_at,
    upload_valid_until = expires_at
WHERE capture_valid_from IS NULL;

-- 3. Snapshot traceability on canonical usage & attendance records
ALTER TABLE service_usage_event
    ADD COLUMN snapshot_id uuid REFERENCES offline_operational_snapshot(id);

ALTER TABLE activity_attendance
    ADD COLUMN snapshot_id uuid REFERENCES offline_operational_snapshot(id);

-- 4. Extend offline_event_inbox for deterministic idempotency, sanitized recovery & review resolution
ALTER TABLE offline_event_inbox
    ADD COLUMN snapshot_id uuid REFERENCES offline_operational_snapshot(id),
    ADD COLUMN actor_type varchar(16),
    ADD COLUMN device_id uuid REFERENCES pos_device(id),
    ADD COLUMN actor_user_id uuid REFERENCES app_user(id),
    ADD COLUMN reason_code varchar(64),
    ADD COLUMN domain_entity_id uuid,
    ADD COLUMN normalized_payload jsonb,
    ADD COLUMN is_legacy_v34 boolean NOT NULL DEFAULT false,
    ADD COLUMN resolution_status varchar(24) CHECK (resolution_status IN ('PENDING', 'APPROVED_REPROCESSED', 'REJECTED_CLOSED')),
    ADD COLUMN resolved_by uuid REFERENCES app_user(id),
    ADD COLUMN resolved_at timestamptz,
    ADD COLUMN resolution_note varchar(500);

-- Mark pre-existing V34 inbox records explicitly as legacy without fabricating missing fields
UPDATE offline_event_inbox
SET is_legacy_v34 = true,
    resolution_status = CASE WHEN status = 'NEEDS_REVIEW' THEN 'PENDING' ELSE NULL END
WHERE normalized_payload IS NULL;

CREATE INDEX idx_offline_inbox_cruise_review
    ON offline_event_inbox (cruise_id, status, resolution_status);

-- 5. Independent Voyage Data Synchronization Lifecycle (CLEAN-07B)
CREATE TABLE cruise_sync_state (
    cruise_id uuid PRIMARY KEY REFERENCES cruise(id),
    sync_status varchar(24) NOT NULL DEFAULT 'NOT_STARTED'
        CHECK (sync_status IN ('NOT_STARTED', 'COLLECTING', 'AWAITING_SYNC', 'REVIEW_REQUIRED', 'READY_TO_CLOSE', 'CLOSED')),
    closed_at timestamptz,
    closed_by uuid REFERENCES app_user(id),
    closure_note varchar(500),
    reopened_at timestamptz,
    reopened_by uuid REFERENCES app_user(id),
    reopen_reason varchar(500),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- 6. Expected Capture Sources & Final Manifest Reconciliation (CLEAN-07B)
CREATE TABLE cruise_sync_source (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    source_type varchar(16) NOT NULL CHECK (source_type IN ('DEVICE', 'HUMAN')),
    device_id uuid REFERENCES pos_device(id),
    actor_user_id uuid REFERENCES app_user(id),
    latest_session_id uuid REFERENCES offline_session(id),
    latest_snapshot_id uuid REFERENCES offline_operational_snapshot(id),
    source_status varchar(24) NOT NULL DEFAULT 'EXPECTED'
        CHECK (source_status IN ('EXPECTED', 'UPLOADING', 'RECONCILED', 'MISSING_DIAGNOSTIC')),
    declared_event_count integer CHECK (declared_event_count IS NULL OR declared_event_count >= 0),
    declared_event_ids jsonb,
    manifest_checksum varchar(64),
    acknowledged_at timestamptz,
    diagnostic_note varchar(500),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((source_type = 'DEVICE' AND device_id IS NOT NULL AND actor_user_id IS NULL)
        OR (source_type = 'HUMAN' AND actor_user_id IS NOT NULL AND device_id IS NULL))
);

CREATE UNIQUE INDEX uq_cruise_sync_source_device
    ON cruise_sync_source (cruise_id, device_id)
    WHERE device_id IS NOT NULL;

CREATE UNIQUE INDEX uq_cruise_sync_source_human
    ON cruise_sync_source (cruise_id, actor_user_id)
    WHERE actor_user_id IS NOT NULL;

CREATE INDEX idx_cruise_sync_source_cruise ON cruise_sync_source (cruise_id, source_status);

-- Runtime permissions (append-only on immutable snapshot; read/write on sync state & sources)
GRANT SELECT, INSERT ON offline_operational_snapshot TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON cruise_sync_state, cruise_sync_source TO casms_be01a_runtime;
