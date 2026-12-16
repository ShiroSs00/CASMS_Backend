SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V32: P04 Public Package Benefit Snapshots (P04-DEP-01)
--   Freezes customer-facing benefit metadata onto cruise_offering so post-approval
--   master catalog edits NEVER alter an approved cruise's public benefit projection.
--   Additive over V1-V31; zero checksum drift on applied migrations.
--   Preserves all Mobile, POS, offline, usage, attendance, and QR tables untouched.
-- ============================================================================

ALTER TABLE casms_core.cruise_offering
    ADD COLUMN benefit_category_snapshot varchar(24)
        CHECK (benefit_category_snapshot IS NULL OR benefit_category_snapshot IN (
            'ONBOARD_SERVICE', 'ONBOARD_ACTIVITY', 'SHORE_ACTIVITY', 'SHIP_INCLUDED'
        )),
    ADD COLUMN description_snapshot text,
    ADD COLUMN location_summary_snapshot varchar(300),
    ADD COLUMN usage_conditions_snapshot varchar(2000);

-- One-time backfill for existing cruise_offering rows strictly inside DDL owner migration transaction.
ALTER TABLE casms_core.cruise_offering DISABLE TRIGGER USER;

UPDATE casms_core.cruise_offering co
SET benefit_category_snapshot = CASE
        WHEN co.source_kind = 'SHIP_INCLUDED' THEN 'SHIP_INCLUDED'
        WHEN o.location_type = 'ONSHORE' THEN 'SHORE_ACTIVITY'
        WHEN o.kind = 'SERVICE' THEN 'ONBOARD_SERVICE'
        ELSE 'ONBOARD_ACTIVITY'
    END,
    description_snapshot = o.description,
    location_summary_snapshot = COALESCE(
        (SELECT sma.name
         FROM casms_core.offering_placement op
         JOIN casms_core.ship_area sa ON sa.id = op.ship_area_id
         JOIN casms_core.ship_model_area sma ON sma.id = sa.model_area_id
         WHERE op.id = co.placement_id),
        (SELECT d.name || ' (' || p.name || ')'
         FROM casms_core.offering_placement op
         JOIN casms_core.destination d ON d.id = op.destination_id
         JOIN casms_core.port p ON p.id = d.port_id
         WHERE op.id = co.placement_id)
    ),
    usage_conditions_snapshot = (
        SELECT op.operating_conditions
        FROM casms_core.offering_placement op
        WHERE op.id = co.placement_id
    )
FROM casms_core.offering o
WHERE o.id = co.offering_id
  AND co.benefit_category_snapshot IS NULL;

ALTER TABLE casms_core.cruise_offering ENABLE TRIGGER USER;
