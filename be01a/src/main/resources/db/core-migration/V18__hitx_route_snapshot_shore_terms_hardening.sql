SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V18: HITX — Immutable Approved Route & Shore-Terms Snapshots, Supplier
-- Trip-Specific Availability Flag (HITX-05, HITX-06)
-- ============================================================================

-- 1. HITX-05: Distinguish explicit trip-specific supplier confirmation vs unconfirmed availability
ALTER TABLE shore_offering_terms
    ADD COLUMN trip_specific_confirmed boolean NOT NULL DEFAULT false;

-- 2. HITX-05: Freeze shore_offering_terms snapshot onto cruise_offering at approval time
ALTER TABLE cruise_offering
    ADD COLUMN shore_terms_snapshot jsonb;

-- 3. HITX-06: Freeze complete route applicability & status snapshot onto cruise_leg
--    so master route retirement/updates NEVER invalidate approved cruises!
ALTER TABLE cruise_leg
    ADD COLUMN route_status_snapshot varchar(24),
    ADD COLUMN route_effective_from_snapshot date,
    ADD COLUMN route_effective_to_snapshot date,
    ADD COLUMN route_ship_id_snapshot uuid,
    ADD COLUMN route_model_version_id_snapshot uuid;

-- Backfill existing cruise_leg rows cleanly from their referenced route_leg_version
-- (never fabricates routes for rows where route_leg_version_id IS NULL).
-- Temporarily suspend freeze trigger strictly inside DDL owner migration transaction for one-time snapshot backfill.
ALTER TABLE cruise_leg DISABLE TRIGGER cruise_leg_freeze_guard;
UPDATE cruise_leg cl
SET route_status_snapshot = r.status,
    route_effective_from_snapshot = r.effective_from,
    route_effective_to_snapshot = r.effective_to,
    route_ship_id_snapshot = r.ship_id,
    route_model_version_id_snapshot = r.ship_model_version_id
FROM route_leg_version r
WHERE cl.route_leg_version_id = r.id
  AND cl.route_status_snapshot IS NULL;
ALTER TABLE cruise_leg ENABLE TRIGGER cruise_leg_freeze_guard;
