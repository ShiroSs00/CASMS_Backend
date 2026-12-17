-- ============================================================================
-- V38: SC-01 Structured Onboard Operational Availability & Approval Snapshots
-- Strictly additive migration preserving V1-V37 bytes/checksums and all
-- existing offering_placement / cruise_offering records.
-- Existing rows default honestly to 'UNCONFIGURED' (never coerced to
-- UNRESTRICTED_DAILY and never inferred from free-text operating_conditions).
-- ============================================================================

SET LOCAL search_path = casms_core, pg_catalog;

-- 1. Structured onboard placement availability on offering_placement (SC-BE01)
ALTER TABLE offering_placement
    ADD COLUMN availability_mode varchar(32) NOT NULL DEFAULT 'UNCONFIGURED'
        CHECK (availability_mode IN (
            'UNCONFIGURED',
            'FIXED_DAILY_WINDOWS',
            'UNRESTRICTED_DAILY',
            'PROGRAM_DETERMINED'
        )),
    ADD COLUMN availability_timezone varchar(64) NOT NULL DEFAULT 'Asia/Ho_Chi_Minh',
    ADD COLUMN availability_windows_json jsonb,
    ADD COLUMN availability_notes varchar(2000),
    ADD CONSTRAINT offering_placement_availability_windows_check CHECK (
        (availability_mode = 'FIXED_DAILY_WINDOWS'
            AND availability_windows_json IS NOT NULL
            AND jsonb_typeof(availability_windows_json) = 'array'
            AND jsonb_array_length(availability_windows_json) > 0)
        OR (availability_mode <> 'FIXED_DAILY_WINDOWS'
            AND availability_windows_json IS NULL)
    );

-- 2. Immutable approval-freeze snapshot of structured availability on cruise_offering (SC-BE02)
ALTER TABLE cruise_offering
    ADD COLUMN availability_mode_snapshot varchar(32)
        CHECK (availability_mode_snapshot IS NULL OR availability_mode_snapshot IN (
            'UNCONFIGURED',
            'FIXED_DAILY_WINDOWS',
            'UNRESTRICTED_DAILY',
            'PROGRAM_DETERMINED'
        )),
    ADD COLUMN availability_timezone_snapshot varchar(64),
    ADD COLUMN availability_windows_snapshot jsonb,
    ADD COLUMN availability_summary_snapshot varchar(1000);
