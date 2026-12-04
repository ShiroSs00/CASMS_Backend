ALTER TABLE public."StaffingRequest"
    ADD COLUMN hr_before_ship boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT staffing_hr_before_ship_v2_check CHECK (NOT hr_before_ship OR workflow_version = 'V2');

ALTER TABLE public."StaffingServiceAssignment"
    DROP CONSTRAINT "StaffingServiceAssignment_request_id_service_id_fkey";

CREATE FUNCTION public.delete_legacy_staffing_service_assignments() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM public."StaffingServiceAssignment" assignment
    USING public."StaffingRequest" request
    WHERE assignment.request_id = OLD.request_id AND assignment.service_id = OLD.service_id
      AND request.request_id = assignment.request_id AND NOT request.hr_before_ship;
    RETURN NULL;
END;
$$;

CREATE TRIGGER delete_legacy_staffing_service_assignments
AFTER DELETE ON public."StaffingServicePlacement"
FOR EACH ROW EXECUTE FUNCTION public.delete_legacy_staffing_service_assignments();

ALTER TABLE public."Employee" ADD COLUMN captain_profile_verified boolean NOT NULL DEFAULT false;

INSERT INTO public."EmployeeProfileOption" (role, department, position)
VALUES ('ONBOARD_STAFF', 'Hàng hải', 'Thuyền trưởng');
