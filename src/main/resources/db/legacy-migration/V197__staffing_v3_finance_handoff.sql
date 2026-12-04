ALTER TABLE "StaffingRequest"
    DROP CONSTRAINT "StaffingRequest_workflow_version_check",
    DROP CONSTRAINT staffing_request_status_check,
    ADD CONSTRAINT "StaffingRequest_workflow_version_check" CHECK (workflow_version IN ('LEGACY','V2','V3')),
    ADD CONSTRAINT staffing_request_status_check CHECK (
        status IN ('PENDING_ASM','PENDING_SHIP_REVIEW','SENT_TO_HR','HR_SUBMITTED',
            'SHIP_CONFIRMED','PLANNER_CONFIRMED','OPS_APPROVED','RETURNED','CANCELLED')
        OR (workflow_version='LEGACY' AND status='HR_APPROVED')
        OR (workflow_version IN ('V2','V3') AND status='SHIP_REVIEWED')
        OR (workflow_version='V3' AND status='PENDING_FINANCE')
    );
