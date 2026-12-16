SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V34: P04.2 Passenger Workspace, Ship Map Snapshots & P04.1/P04 Residual Hardening
--   - R03: user_invite.invite_purpose prevents generic /api/auth/activate bypass for auto-provisioned passengers
--   - R05/R06/R09: UNLINKED_ADULT link_kind + unique active user per booking
--   - P04-R03 & P04.2-10: cruise_offering benefit_snapshot_provenance + frozen deck/area map snapshots
--   - P04.2-09: ship_model_version_asset.passenger_safe explicit exposure policy (default false)
-- Additive over V1-V33; zero checksum drift on applied migrations.
-- ============================================================================

-- 1. R03: Distinguish admin/staff invitations from auto-provisioned passenger invites
ALTER TABLE casms_core.user_invite
    ADD COLUMN invite_purpose varchar(32) NOT NULL DEFAULT 'ADMIN_INVITE'
        CHECK (invite_purpose IN ('ADMIN_INVITE', 'PASSENGER_AUTO_PROVISION'));

-- 2. R05/R06/R09: Distinguish UNLINKED_ADULT from MANAGED_COMPANION & forbid duplicate active user per booking
ALTER TABLE casms_core.booking_passenger_account_link
    DROP CONSTRAINT IF EXISTS booking_passenger_account_link_link_kind_check,
    DROP CONSTRAINT IF EXISTS booking_passenger_account_link_check1;

ALTER TABLE casms_core.booking_passenger_account_link
    ADD CONSTRAINT booking_passenger_account_link_link_kind_check
        CHECK (link_kind IN (
            'BOOKER_SELF', 'AUTO_PROVISIONED', 'EXISTING_ACCOUNT',
            'MANAGED_COMPANION', 'UNLINKED_ADULT', 'CLAIMED_HISTORICAL'
        )),
    ADD CONSTRAINT booking_passenger_account_link_user_check
        CHECK (link_kind IN ('MANAGED_COMPANION', 'UNLINKED_ADULT')
            OR link_status = 'IDENTITY_CONFLICT'
            OR linked_user_id IS NOT NULL);

CREATE UNIQUE INDEX uq_bpal_one_active_user_per_booking
    ON casms_core.booking_passenger_account_link(booking_id, linked_user_id)
    WHERE linked_user_id IS NOT NULL AND link_status = 'ACTIVE';

-- 3. P04-R03 & P04.2-10: Frozen map placement snapshots + honest benefit provenance on cruise_offering
ALTER TABLE casms_core.cruise_offering
    ADD COLUMN benefit_snapshot_provenance varchar(24)
        CHECK (benefit_snapshot_provenance IS NULL OR benefit_snapshot_provenance IN ('APPROVAL_FREEZE', 'V32_BACKFILL')),
    ADD COLUMN ship_area_id_snapshot uuid,
    ADD COLUMN model_area_id_snapshot uuid,
    ADD COLUMN deck_code_snapshot varchar(60);

ALTER TABLE casms_core.cruise_offering DISABLE TRIGGER USER;

UPDATE casms_core.cruise_offering co
SET benefit_snapshot_provenance = CASE
        WHEN co.benefit_category_snapshot IS NOT NULL THEN 'V32_BACKFILL'
        ELSE NULL
    END,
    ship_area_id_snapshot = (
        SELECT op.ship_area_id FROM casms_core.offering_placement op WHERE op.id = co.placement_id
    ),
    model_area_id_snapshot = (
        SELECT sa.model_area_id
        FROM casms_core.offering_placement op
        JOIN casms_core.ship_area sa ON sa.id = op.ship_area_id
        WHERE op.id = co.placement_id
    ),
    deck_code_snapshot = (
        SELECT sma.deck_code
        FROM casms_core.offering_placement op
        JOIN casms_core.ship_area sa ON sa.id = op.ship_area_id
        JOIN casms_core.ship_model_area sma ON sma.id = sa.model_area_id
        WHERE op.id = co.placement_id
    )
WHERE co.benefit_snapshot_provenance IS NULL;

ALTER TABLE casms_core.cruise_offering ENABLE TRIGGER USER;

-- 4. P04.2-09: Explicit passenger-safe flag on persisted GLB assets (default false -> fail-closed!)
ALTER TABLE casms_core.ship_model_version_asset
    ADD COLUMN passenger_safe boolean NOT NULL DEFAULT false;
