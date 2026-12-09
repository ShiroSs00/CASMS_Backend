-- ============================================================================
-- CASMS Laptop Edge-Cloud Offline Sync Core Schema (Legacy Upgrade Track: V213)
-- Creates: CruiseEdgeOwnership, SyncOutbox, SyncInbox, SyncCheckpoint,
--          CruiseScheduleChangeProposal
-- ============================================================================

CREATE TABLE IF NOT EXISTS "CruiseEdgeOwnership" (
    cruise_id UUID PRIMARY KEY REFERENCES "Cruise"(cruise_id),
    node_id VARCHAR(100) NOT NULL,
    ownership_epoch BIGINT NOT NULL DEFAULT 1,
    status VARCHAR(32) NOT NULL DEFAULT 'PREPARING',
    snapshot_watermark TIMESTAMPTZ,
    manifest_checksum VARCHAR(64),
    claimed_at TIMESTAMPTZ,
    activated_at TIMESTAMPTZ,
    returned_at TIMESTAMPTZ,
    last_contact_at TIMESTAMPTZ,
    last_applied_sequence BIGINT NOT NULL DEFAULT 0,
    last_reported_pending_count INT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_cruise_edge_ownership_status
        CHECK (status IN ('PREPARING', 'HANDED_OVER', 'EDGE_ACTIVE', 'RETURNING', 'RETURNED'))
);

CREATE INDEX IF NOT EXISTS idx_cruise_edge_ownership_node_status
    ON "CruiseEdgeOwnership" (node_id, status);

CREATE TABLE IF NOT EXISTS "SyncOutbox" (
    event_id UUID PRIMARY KEY,
    direction VARCHAR(24) NOT NULL,
    node_id VARCHAR(100) NOT NULL,
    cruise_id UUID NOT NULL,
    ownership_epoch BIGINT NOT NULL DEFAULT 0,
    event_type VARCHAR(80) NOT NULL,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id UUID NOT NULL,
    aggregate_revision BIGINT NOT NULL DEFAULT 0,
    sequence_no BIGSERIAL NOT NULL,
    schema_version INT NOT NULL DEFAULT 1,
    actor_id UUID,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    payload JSONB NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    lease_expires_at TIMESTAMPTZ,
    acknowledged_at TIMESTAMPTZ,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_sync_outbox_direction
        CHECK (direction IN ('EDGE_TO_CLOUD', 'CLOUD_TO_EDGE')),
    CONSTRAINT chk_sync_outbox_status
        CHECK (status IN ('PENDING', 'SYNCING', 'SYNCED', 'CONFLICT', 'REJECTED'))
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_sync_outbox_sequence_no
    ON "SyncOutbox" (sequence_no);

CREATE INDEX IF NOT EXISTS idx_sync_outbox_poll
    ON "SyncOutbox" (direction, status, next_retry_at, sequence_no);

CREATE INDEX IF NOT EXISTS idx_sync_outbox_cruise_seq
    ON "SyncOutbox" (cruise_id, direction, sequence_no);

CREATE INDEX IF NOT EXISTS idx_sync_outbox_aggregate
    ON "SyncOutbox" (aggregate_type, aggregate_id, status);

CREATE TABLE IF NOT EXISTS "SyncInbox" (
    event_id UUID PRIMARY KEY,
    direction VARCHAR(24) NOT NULL,
    source_node_id VARCHAR(100) NOT NULL,
    cruise_id UUID NOT NULL,
    ownership_epoch BIGINT NOT NULL DEFAULT 0,
    event_type VARCHAR(80) NOT NULL,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id UUID NOT NULL,
    sequence_no BIGINT NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    apply_status VARCHAR(24) NOT NULL,
    canonical_result JSONB,
    error_code VARCHAR(64),
    error_message TEXT,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_sync_inbox_direction
        CHECK (direction IN ('EDGE_TO_CLOUD', 'CLOUD_TO_EDGE')),
    CONSTRAINT chk_sync_inbox_status
        CHECK (apply_status IN ('APPLIED', 'CONFLICT', 'REJECTED'))
);

CREATE INDEX IF NOT EXISTS idx_sync_inbox_cruise_seq
    ON "SyncInbox" (cruise_id, direction, sequence_no);

CREATE TABLE IF NOT EXISTS "SyncCheckpoint" (
    checkpoint_key VARCHAR(160) PRIMARY KEY,
    direction VARCHAR(24) NOT NULL,
    node_id VARCHAR(100) NOT NULL,
    cruise_id UUID NOT NULL,
    last_sequence_no BIGINT NOT NULL DEFAULT 0,
    last_aggregate_revision BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_sync_checkpoint_direction
        CHECK (direction IN ('EDGE_TO_CLOUD', 'CLOUD_TO_EDGE'))
);

CREATE TABLE IF NOT EXISTS "CruiseScheduleChangeProposal" (
    request_id UUID PRIMARY KEY,
    cruise_id UUID NOT NULL REFERENCES "Cruise"(cruise_id),
    affected_stop_id UUID NOT NULL REFERENCES "CruiseStop"(cruise_stop_id),
    change_type VARCHAR(40) NOT NULL,
    proposed_port_id UUID,
    proposed_arrival TIMESTAMPTZ,
    proposed_departure TIMESTAMPTZ,
    reason TEXT NOT NULL,
    requested_by UUID NOT NULL,
    expected_revision BIGINT NOT NULL DEFAULT 0,
    business_status VARCHAR(32) NOT NULL DEFAULT 'PROPOSED',
    decision_by UUID,
    decision_note TEXT,
    decided_at TIMESTAMPTZ,
    applied_at TIMESTAMPTZ,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_schedule_change_type
        CHECK (change_type IN ('ETA_ETD_CHANGE', 'OMIT_STOP', 'SUBSTITUTE_PORT', 'ACTIVITY_SCHEDULE_CHANGE')),
    CONSTRAINT chk_schedule_change_status
        CHECK (business_status IN ('PROPOSED', 'RECEIVED_BY_CLOUD', 'APPROVED', 'REJECTED', 'APPLIED_ON_EDGE', 'CONFLICT'))
);

CREATE INDEX IF NOT EXISTS idx_schedule_change_proposal_cruise
    ON "CruiseScheduleChangeProposal" (cruise_id, business_status, created_at DESC);
