-- Manual helper for installs already at V1-V5/V154-V156, before V6/V157 activation existed.
-- New installs and upgrades receive the same conservative updates through versioned migrations.
-- Confirm indicative prices and scope before running. No live payment or booking integrations.
BEGIN;
SET LOCAL casms.seed_mode = 'internal-demo';
DO $$ BEGIN IF current_setting('casms.seed_mode',true) IS DISTINCT FROM 'internal-demo' THEN RAISE EXCEPTION 'Explicit approval required'; END IF; END $$;
UPDATE public."Service" SET status='ACTIVE', can_sell_independently=false, can_buy_pre_cruise=false, can_buy_onboard=false, updated_at=now() WHERE (service_code LIKE 'OP-SVC-%' OR service_code LIKE 'MD-SVC-%') AND status='INACTIVE' AND price IS NOT NULL;
UPDATE public."Product" SET status='ACTIVE',updated_at=now() WHERE (product_code LIKE 'OP-PROD-%' OR product_code='MD-PROD-001') AND status='INACTIVE' AND unit_price>0;
-- Package draft retained: activation depends on publish validation and approved commercial terms.
-- Do not activate supplier/port blindly. No schedule, user or POS credentials created here.
COMMIT;
