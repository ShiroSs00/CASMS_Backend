-- 2. Supplier duration is distinct from capability, activity/service and pricing unit.
ALTER TABLE public."Supplier" ADD COLUMN IF NOT EXISTS engagement_type varchar(20);
ALTER TABLE public."Supplier" DROP CONSTRAINT IF EXISTS supplier_engagement_type_v3_check;
ALTER TABLE public."Supplier" ADD CONSTRAINT supplier_engagement_type_v3_check CHECK(engagement_type IN ('LONG_TERM','SHORT_TERM'));
ALTER TABLE public."SupplierContract" ADD COLUMN IF NOT EXISTS engagement_type varchar(20);
ALTER TABLE public."SupplierContract" DROP CONSTRAINT IF EXISTS supplier_contract_engagement_v3_check;
ALTER TABLE public."SupplierContract" ADD CONSTRAINT supplier_contract_engagement_v3_check CHECK(engagement_type IN ('LONG_TERM','SHORT_TERM'));
-- NULL means unclassified legacy, not an approved type. No guessing contract status/duration from supplier name.
ALTER TABLE public."SupplierCapability" DROP CONSTRAINT IF EXISTS "SupplierCapability_capability_check";
ALTER TABLE public."SupplierCapability" ADD CONSTRAINT "SupplierCapability_capability_check" CHECK(capability IN ('SHORE_TOUR','ONBOARD_SERVICE','ONBOARD_ACTIVITY','CREW_SUPPLY','HOUSEKEEPING_CREW','INSURANCE','INTERNAL_SHIP','UNCLASSIFIED'));
