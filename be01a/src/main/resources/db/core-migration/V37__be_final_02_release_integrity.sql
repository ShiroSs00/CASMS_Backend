-- ============================================================================
-- V37: BE-FINAL-02 Release Integrity — Honest V35 Source Inventory Provenance
-- Strictly additive migration preserving V1-V36 checksums, CLOSED voyages, and
-- finalized/paid financial records.
-- ============================================================================

SET LOCAL search_path = casms_core, pg_catalog;

-- 1. Widen source_inventory_status to distinguish pre-V36 V35 session-registered
--    source inventories from verified departure-frozen inventories (BEF01-P2-01).
DO $$
DECLARE
    con_name text;
BEGIN
    SELECT c.conname INTO con_name
    FROM pg_catalog.pg_constraint c
    JOIN pg_catalog.pg_class t ON t.oid = c.conrelid
    JOIN pg_catalog.pg_namespace n ON n.oid = t.relnamespace
    WHERE n.nspname = 'casms_core'
      AND t.relname = 'cruise_sync_state'
      AND c.contype = 'c'
      AND pg_catalog.pg_get_constraintdef(c.oid) LIKE '%source_inventory_status%';

    IF con_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE casms_core.cruise_sync_state DROP CONSTRAINT %I', con_name);
    END IF;
END $$;

ALTER TABLE cruise_sync_state
    ADD CONSTRAINT cruise_sync_state_source_inventory_status_check
        CHECK (source_inventory_status IN (
            'FROZEN',
            'VERIFIED_ZERO_SOURCES',
            'LEGACY_PRE_V36',
            'LEGACY_V35_SESSION_ONLY'
        ));

-- 2. Reclassify pre-V36 V35 cruise_sync_state rows that V36 defaulted to 'FROZEN'
--    without departure-freeze evidence (inventory_frozen_at IS NULL and no
--    PREPARATION_FROZEN sources). Preserves sync_status (including CLOSED) and
--    all finalized/paid settlements untouched.
UPDATE cruise_sync_state s
SET source_inventory_status = 'LEGACY_V35_SESSION_ONLY',
    inventory_note = COALESCE(
        s.inventory_note,
        'Pre-V36 V35 session-registered source inventory preserved without fabricated departure-freeze evidence'
    )
WHERE s.source_inventory_status = 'FROZEN'
  AND s.inventory_frozen_at IS NULL
  AND NOT EXISTS (
      SELECT 1
      FROM cruise_sync_source src
      WHERE src.cruise_id = s.cruise_id
        AND src.origin_kind = 'PREPARATION_FROZEN'
  );
