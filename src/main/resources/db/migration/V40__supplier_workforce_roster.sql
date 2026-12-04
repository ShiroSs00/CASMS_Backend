CREATE TABLE IF NOT EXISTS public."SupplierWorkforceMember" (
 member_id uuid PRIMARY KEY DEFAULT gen_random_uuid(), supplier_id uuid NOT NULL REFERENCES public."Supplier"(supplier_id),
 member_code varchar(80) NOT NULL, full_name varchar(180) NOT NULL, position_code varchar(80) NOT NULL,
 credential_reference text, credential_valid_until date, status varchar(20) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','ACTIVE','INACTIVE')),
 UNIQUE(supplier_id,member_code), CHECK(nullif(btrim(full_name),'') IS NOT NULL)
);
ALTER TABLE public."SupplierWorkforceMember" ADD COLUMN revision bigint NOT NULL DEFAULT 1 CHECK(revision>0);
