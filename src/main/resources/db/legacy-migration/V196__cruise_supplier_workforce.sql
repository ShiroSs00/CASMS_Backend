CREATE TABLE IF NOT EXISTS public."CruiseSupplierWorkforceMember" (
 assignment_id uuid NOT NULL REFERENCES public."CruiseSupplyAssignment"(assignment_id),
 member_id uuid NOT NULL REFERENCES public."SupplierWorkforceMember"(member_id),
 duty_role varchar(40) NOT NULL CHECK(duty_role IN ('CAPTAIN','SHIP_CREW','HOUSEKEEPING','OTHER')),
 starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL CHECK(ends_at>starts_at),
 status varchar(20) NOT NULL DEFAULT 'ASSIGNED' CHECK(status IN ('ASSIGNED','CANCELLED','COMPLETED')),
 PRIMARY KEY(assignment_id,member_id)
);
CREATE INDEX IF NOT EXISTS supplier_member_duty_v3_idx ON public."CruiseSupplierWorkforceMember"(member_id,starts_at,ends_at);
ALTER TABLE public."CruiseSupplierWorkforceMember"
    ADD CONSTRAINT supplier_workforce_no_overlap
    EXCLUDE USING gist (member_id WITH =, tstzrange(starts_at,ends_at,'[)') WITH &&)
    WHERE (status='ASSIGNED');
