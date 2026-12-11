-- Apply after the immutable V1_1 staging fixture has been loaded/validated; not a Flyway migration.
-- Raw fixture, SHA, 51-row loader guard and approvals remain intact.
BEGIN;
DO $$ BEGIN
 IF NOT EXISTS (SELECT 1 FROM casms_workforce_input.manifest WHERE dataset_id='CASMS-WF-MASTER-V1' AND operational_authority=false) THEN RAISE EXCEPTION 'Unexpected workforce staging identity'; END IF;
 IF (SELECT count(*) FROM casms_workforce_input.package_candidate)<>51 THEN RAISE EXCEPTION 'Unexpected raw workforce package count'; END IF;
 IF (SELECT count(*) FROM casms_workforce_input.package_candidate WHERE package_kind='PERSON' AND workforce_group='SHIP_CREW' AND role_counts='{"CAPTAIN":1}'::jsonb AND package_code IN ('WF-EST-ISEA-PERSON-CAPTAIN','WF-EST-NMS-PERSON-CAPTAIN','WF-EST-ASHICO-PERSON-CAPTAIN'))<>3 THEN RAISE EXCEPTION 'Unexpected standalone captain candidates'; END IF;
END $$;
CREATE OR REPLACE VIEW casms_workforce_input.canonical_package_candidate AS
 SELECT * FROM casms_workforce_input.package_candidate p
 WHERE NOT (p.package_kind='PERSON' AND p.role_counts ? 'CAPTAIN')
 AND NOT (p.workforce_group='HOUSEKEEPING' AND p.role_counts ? 'CAPTAIN');
DO $$ BEGIN
 IF (SELECT count(*) FROM casms_workforce_input.canonical_package_candidate)<>48 THEN RAISE EXCEPTION 'Unexpected canonical candidate count'; END IF;
 IF EXISTS (SELECT 1 FROM casms_workforce_input.canonical_package_candidate p WHERE p.headcount<>(SELECT sum(value::int) FROM jsonb_each_text(p.role_counts)) OR (p.package_kind='TEAM' AND p.workforce_group='SHIP_CREW' AND coalesce((p.role_counts->>'CAPTAIN')::int,0)<>1)) THEN RAISE EXCEPTION 'Invalid canonical workforce package composition'; END IF;
END $$;
COMMIT;
