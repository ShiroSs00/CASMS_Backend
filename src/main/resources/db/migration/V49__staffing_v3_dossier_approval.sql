ALTER TABLE "StaffingRequest"
    DROP CONSTRAINT staffing_request_ops_approval_check,
    ADD CONSTRAINT staffing_request_ops_approval_check CHECK (
        status <> 'OPS_APPROVED' OR (
            ops_approved_by IS NOT NULL
            AND CASE WHEN workflow_version IN ('V2','V3') THEN
                (workflow_version='V3' OR hr_submitted_by IS NOT NULL)
                AND ship_reviewed_by IS NOT NULL AND dispatched_by IS NOT NULL
                AND planner_confirmed_by IS NOT NULL AND staffing_approved_revision IS NOT NULL
                AND staffing_approved_revision=revision
            ELSE hr_submitted_by IS NOT NULL AND ship_confirmed_by IS NOT NULL AND (
                (ship_review_workflow AND hr_approved_by IS NOT NULL)
                OR (NOT ship_review_workflow AND planner_confirmed_by IS NOT NULL))
            END
        )
    ) NOT VALID;
