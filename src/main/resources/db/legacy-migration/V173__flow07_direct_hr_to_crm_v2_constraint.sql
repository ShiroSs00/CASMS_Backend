-- FLOW-07 (OQ-10 Option A — Proposed Implementation Baseline):
-- Forward-only constraint update allowing direct V2 HR_SUBMITTED -> PLANNER_CONFIRMED transition
-- without requiring a redundant second SHIP_CONFIRMED step, while preserving:
--   1. Existing LEGACY workflow compatibility
--   2. Historical V2 SHIP_CONFIRMED records (no bulk updates, no deleted audit rows)
--   3. Maker-checker separation when ship_confirmed_by is present
-- Does NOT modify V1..V21 and does NOT introduce workflow V3.

ALTER TABLE public."StaffingRequest"
    DROP CONSTRAINT IF EXISTS staffing_v2_ship_confirmation_check;

ALTER TABLE public."StaffingRequest"
    ADD CONSTRAINT staffing_v2_ship_confirmation_check CHECK (
        ((workflow_version)::text <> 'V2'::text)
        OR ((status)::text <> ALL (ARRAY['SHIP_CONFIRMED'::text, 'PLANNER_CONFIRMED'::text, 'OPS_APPROVED'::text]))
        OR (
            (status)::text = 'SHIP_CONFIRMED'::text
            AND ship_confirmed_by IS NOT NULL
            AND hr_submitted_by IS NOT NULL
            AND ship_confirmed_by <> hr_submitted_by
            AND ship_confirmed_by <> requested_by
        )
        OR (
            (status)::text = ANY (ARRAY['PLANNER_CONFIRMED'::text, 'OPS_APPROVED'::text])
            AND hr_submitted_by IS NOT NULL
            AND (
                ship_confirmed_by IS NULL
                OR (ship_confirmed_by <> hr_submitted_by AND ship_confirmed_by <> requested_by)
            )
        )
    ) NOT VALID;
