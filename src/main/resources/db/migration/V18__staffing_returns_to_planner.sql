ALTER TABLE "StaffingRequest" DROP CONSTRAINT staffing_v2_ship_confirmation_check;

ALTER TABLE "StaffingRequest" ADD CONSTRAINT staffing_v2_hr_submission_check
    CHECK (workflow_version <> 'V2'
        OR status NOT IN ('HR_SUBMITTED', 'SHIP_CONFIRMED', 'PLANNER_CONFIRMED', 'OPS_APPROVED')
        OR (hr_submitted_by IS NOT NULL AND hr_submitted_by <> requested_by)) NOT VALID;

ALTER TABLE "StaffingRequest" DROP CONSTRAINT staffing_request_ops_approval_check;

ALTER TABLE "StaffingRequest" ADD CONSTRAINT staffing_request_ops_approval_check
    CHECK (status <> 'OPS_APPROVED' OR (
        hr_submitted_by IS NOT NULL AND ops_approved_by IS NOT NULL
        AND CASE WHEN workflow_version='V2' THEN
            ship_reviewed_by IS NOT NULL AND dispatched_by IS NOT NULL
            AND planner_confirmed_by IS NOT NULL AND staffing_approved_revision IS NOT NULL
            AND staffing_approved_revision=revision
        ELSE planner_confirmed_by IS NOT NULL
            OR (ship_review_workflow AND ship_confirmed_by IS NOT NULL AND hr_approved_by IS NOT NULL)
        END
    ));
