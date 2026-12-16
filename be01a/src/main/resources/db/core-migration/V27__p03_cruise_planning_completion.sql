SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V27: P03 Cruise Planning Completion
--   - P03-01 (CF-09): cruise_offering.coverage_mode (FULL_VOYAGE | SCHEDULED_WINDOWS)
--   - P03-07: Append-only cruise_review_event history (SUBMITTED | APPROVED | RETURNED + reason)
-- Additive over V1-V26; zero checksum drift on applied migrations.
-- ============================================================================

-- 1. P03-01 (CF-09): Supply-interval coverage mode on commercial/ship-included cruise offerings
ALTER TABLE cruise_offering
    ADD COLUMN coverage_mode varchar(24) NOT NULL DEFAULT 'FULL_VOYAGE'
        CHECK (coverage_mode IN ('FULL_VOYAGE', 'SCHEDULED_WINDOWS'));

-- 2. P03-07: Append-only review decision history (maker-checker + return reason persistence)
CREATE TABLE cruise_review_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    decision varchar(16) NOT NULL CHECK (decision IN ('SUBMITTED', 'APPROVED', 'RETURNED')),
    actor_user_id uuid NOT NULL REFERENCES app_user(id),
    reviewed_revision bigint NOT NULL CHECK (reviewed_revision >= 0),
    reason varchar(1000),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (decision <> 'RETURNED' OR nullif(btrim(reason), '') IS NOT NULL)
);

CREATE INDEX cruise_review_event_by_cruise
    ON cruise_review_event(cruise_id, created_at DESC, id DESC);

CREATE TRIGGER cruise_review_event_append_only
    BEFORE UPDATE OR DELETE ON cruise_review_event
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();

GRANT SELECT, INSERT ON cruise_review_event TO casms_be01a_runtime;
