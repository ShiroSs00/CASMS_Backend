-- OPTIONAL, ONLY isolated graduation demo; never apply to real HR database.
-- psql -v ON_ERROR_STOP=1 -v approved_admin_uuid=<existing-active-admin-uuid> -f provision_hr_internal_demo.sql
-- Existing approved administrator required. No credentials issued; random secrets discarded.
-- Requires pgcrypto installed and visible in search_path; do not send activation emails.
BEGIN;
SET LOCAL search_path=public,extensions;
SELECT set_config('casms.seed_admin', :'approved_admin_uuid', true);
DO $$
DECLARE actor uuid := current_setting('casms.seed_admin')::uuid;
BEGIN
 IF NOT EXISTS (SELECT 1 FROM public."User" u JOIN public."UserRole" r ON r.user_id=u.user_id WHERE u.user_id=actor AND u.status='ACTIVE' AND r.role='ADMIN') THEN RAISE EXCEPTION 'Existing active admin required'; END IF;
 IF (SELECT count(*) FROM public."OperationalSeedEmployee" WHERE employee_code LIKE 'MD-EMP-%') <> 120 THEN RAISE EXCEPTION 'Expected 120 synthetic records'; END IF;
 IF EXISTS (SELECT 1 FROM public."OperationalSeedEmployee" s JOIN public."User" u ON lower(u.username)=lower(s.proposed_email) OR lower(u.email)=lower(s.proposed_email) WHERE s.employee_code LIKE 'MD-EMP-%' AND NOT EXISTS(SELECT 1 FROM public."Employee" e WHERE e.employee_code=s.employee_code AND e.user_id=u.user_id)) THEN RAISE EXCEPTION 'Account collision; review manually'; END IF;
END $$;
CREATE TEMP TABLE provision_rows ON COMMIT DROP AS
SELECT gen_random_uuid() AS new_user_id,s.* FROM public."OperationalSeedEmployee" s
WHERE s.employee_code LIKE 'MD-EMP-%' AND s.status='DRAFT' AND s.proposed_role='ONBOARD_STAFF' AND NOT EXISTS(SELECT 1 FROM public."Employee" e WHERE e.employee_code=s.employee_code);
INSERT INTO public."User" (user_id,username,email,password_hash,status,created_at,updated_at)
SELECT new_user_id,proposed_email,proposed_email,crypt(gen_random_uuid()::text || gen_random_uuid()::text,gen_salt('bf',10)),'ACTIVE',now(),now() FROM provision_rows;
INSERT INTO public."UserRole"(user_id,role) SELECT new_user_id,'ONBOARD_STAFF' FROM provision_rows;
INSERT INTO public."Employee" (user_id,employee_code,full_name,department,"position",status,created_by)
SELECT new_user_id,employee_code,full_name,department,"position",'ACTIVE',current_setting('casms.seed_admin')::uuid FROM provision_rows;
UPDATE public."OperationalSeedEmployee" s SET status='IMPORTED' FROM provision_rows r WHERE s.employee_code=r.employee_code;
DO $$ BEGIN IF (SELECT count(*) FROM public."Employee" WHERE employee_code LIKE 'MD-EMP-%' AND status='ACTIVE')<>120 THEN RAISE EXCEPTION 'Not all synthetic employees are active'; END IF; END $$;
COMMIT;
-- Explicitly bypasses normal HR activation/outbox only for internal demo; Codex must review
-- audit requirements and confirm assignment API eligibility. Never use for actual employees.
