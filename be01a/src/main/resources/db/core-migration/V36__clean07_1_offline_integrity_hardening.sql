-- ============================================================================
-- V36: CLEAN-07.1 Offline Integrity, Bidirectional Reconciliation & Hardening
-- Strictly additive migration preserving V1-V35 checksums and historical data.
-- ============================================================================

SET LOCAL search_path = casms_core, pg_catalog;

-- 1. Snapshot canonical serialization & asymmetric signature metadata (R08)
ALTER TABLE offline_operational_snapshot
    ADD COLUMN canonical_payload text,
    ADD COLUMN signature_algorithm varchar(32) NOT NULL DEFAULT 'HMAC-SHA256',
    ADD COLUMN signing_key_id varchar(64) NOT NULL DEFAULT 'legacy-v35-hmac';

ALTER TABLE offline_operational_snapshot
    ALTER COLUMN server_signature TYPE varchar(512);

-- 2. Expected source inventory preparation provenance & legacy pre-V36 policy (R01)
ALTER TABLE cruise_sync_state
    ADD COLUMN source_inventory_status varchar(32) NOT NULL DEFAULT 'FROZEN'
        CHECK (source_inventory_status IN ('FROZEN', 'VERIFIED_ZERO_SOURCES', 'LEGACY_PRE_V36')),
    ADD COLUMN inventory_frozen_at timestamptz,
    ADD COLUMN inventory_frozen_by uuid REFERENCES app_user(id),
    ADD COLUMN inventory_note varchar(500);

-- Explicitly classify pre-existing V35-or-earlier COMPLETED cruises without sync_state
-- under the explicit LEGACY_PRE_V36 policy (never fabricating closure evidence).
INSERT INTO cruise_sync_state (cruise_id, sync_status, source_inventory_status, inventory_note, updated_at)
SELECT c.id, 'NOT_STARTED', 'LEGACY_PRE_V36',
       'Pre-V36 historical completed cruise preserved under explicit legacy compatibility policy', now()
FROM cruise c
WHERE c.status = 'COMPLETED'
  AND NOT EXISTS (SELECT 1 FROM cruise_sync_state s WHERE s.cruise_id = c.id);

-- 3. Expected source origin tracking (preparation-frozen vs session-registered) (R01/R02)
ALTER TABLE cruise_sync_source
    ADD COLUMN origin_kind varchar(24) NOT NULL DEFAULT 'SESSION_REGISTERED'
        CHECK (origin_kind IN ('PREPARATION_FROZEN', 'SESSION_REGISTERED')),
    ADD COLUMN preparation_placement_id uuid REFERENCES pos_placement(id);

-- 4. Unified canonical payload fingerprints on canonical operational tables (R05)
ALTER TABLE service_usage_event
    ADD COLUMN payload_fingerprint varchar(64);

ALTER TABLE activity_attendance
    ADD COLUMN payload_fingerprint varchar(64);

ALTER TABLE service_usage_reversal
    ADD COLUMN payload_fingerprint varchar(64);

-- 5. Append-only audit trail for sync inventory, reconciliation, review, closure & reopen (R06)
CREATE TABLE cruise_sync_audit_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    event_type varchar(32) NOT NULL CHECK (event_type IN (
        'INVENTORY_FROZEN',
        'ZERO_SOURCES_VERIFIED',
        'SOURCE_ACKNOWLEDGED',
        'SOURCE_INVALIDATED',
        'SOURCE_DIAGNOSTIC',
        'REVIEW_RESOLVED',
        'SYNC_CLOSED',
        'SYNC_REOPENED'
    )),
    actor_type varchar(16) NOT NULL CHECK (actor_type IN ('DEVICE', 'HUMAN', 'SYSTEM')),
    actor_user_id uuid REFERENCES app_user(id),
    device_id uuid REFERENCES pos_device(id),
    source_id uuid REFERENCES cruise_sync_source(id),
    review_id uuid REFERENCES offline_event_inbox(id),
    detail_json jsonb,
    note varchar(500),
    occurred_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_cruise_sync_audit_cruise ON cruise_sync_audit_event (cruise_id, occurred_at DESC);

CREATE TRIGGER cruise_sync_audit_event_immutable
    BEFORE UPDATE OR DELETE ON cruise_sync_audit_event
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();

-- Runtime permissions (append-only on audit table)
GRANT SELECT, INSERT ON cruise_sync_audit_event TO casms_be01a_runtime;
