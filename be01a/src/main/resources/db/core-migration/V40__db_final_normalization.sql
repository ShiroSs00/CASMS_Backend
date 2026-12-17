-- ============================================================================
-- V39: DB-FINAL-01C Evidence-Based Schema Normalization
-- Strictly additive/hygienic migration preserving V1-V38 checksums, all 96
-- base tables, all business constraints, triggers, functions, and data.
-- ============================================================================

SET LOCAL search_path = casms_core, pg_catalog;

-- 1. Drop 2 proven exact-duplicate non-unique indexes shadowed by identical UNIQUE indexes:
--    - cruise_port_by_cruise (cruise_id, seq) shadowed by cruise_port_cruise_id_seq_key
--    - idx_cruise_leg_cruise (cruise_id, seq) shadowed by cruise_leg_cruise_id_seq_key
DROP INDEX IF EXISTS casms_core.cruise_port_by_cruise;
DROP INDEX IF EXISTS casms_core.idx_cruise_leg_cruise;

-- 2. Add composite lookup index supporting SC-BE03 supplier-scoped cruise discovery
CREATE INDEX IF NOT EXISTS idx_cruise_offering_supplier_cruise
    ON casms_core.cruise_offering (supplier_id, cruise_id)
    WHERE supplier_id IS NOT NULL;
