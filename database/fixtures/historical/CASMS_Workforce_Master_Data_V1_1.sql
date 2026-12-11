-- CASMS_Workforce_Master_Data_V1.sql
-- Companion planning dataset for CASMS-HIST-2026-06-11, NOT a Flyway migration.
-- Only isolated synthetic QA/demo; no real supplier approvals, maritime manning certificates,
-- commercial contracts, real users, credentials, or capacity confirmations are asserted.
-- V55 estimates copied as estimates; XL, individual rates, pools and internal slots are scenario assumptions.
-- Load after V4.1 staging. psql -X -v ON_ERROR_STOP=1 -v workforce_fixture=on -f <file>
-- Creates a separate schema. No canonical domain mutations. No deletion or overwrite.
\set ON_ERROR_STOP on
\if :{?workforce_fixture}
  \if :workforce_fixture
  \else
    \quit 3
  \endif
\else
  \quit 3
\endif
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '120s';
SET LOCAL TIME ZONE 'Asia/Ho_Chi_Minh';
DO $$
DECLARE
  v_db text := current_database();
  v_has_meta boolean := (to_regclass('public.casms_target_identity') IS NOT NULL);
  v_meta_count int := 0;
  v_meta_env text := '';
  v_meta_id text := '';
  v_meta_marker text := '';
  v_req_id text := NULLIF(TRIM(COALESCE(current_setting('casms.expected_target_id', true), '')), '');
  v_req_marker text := NULLIF(TRIM(COALESCE(current_setting('casms.isolated_target_marker', true), '')), '');
BEGIN
  IF v_has_meta THEN
    SELECT COUNT(*) INTO v_meta_count FROM public.casms_target_identity;
    IF v_meta_count <> 1 THEN
      RAISE EXCEPTION 'Workforce fixture blocked: public.casms_target_identity must contain exactly 1 row (found %)', v_meta_count;
    END IF;
    SELECT UPPER(TRIM(environment_classification)), TRIM(target_database_id), TRIM(isolated_target_marker)
      INTO v_meta_env, v_meta_id, v_meta_marker
      FROM public.casms_target_identity LIMIT 1;
    IF v_meta_env NOT IN ('QA', 'DEMO') THEN
      RAISE EXCEPTION 'Workforce fixture blocked: database "%" has forbidden environment_classification="%"', v_db, v_meta_env;
    END IF;
    IF v_req_id IS NULL OR v_req_marker IS NULL OR v_meta_id <> v_req_id OR v_meta_marker <> v_req_marker THEN
      RAISE EXCEPTION 'Workforce fixture blocked: database "%" requires exact matching casms.expected_target_id and casms.isolated_target_marker session settings', v_db;
    END IF;
  ELSIF v_db !~* '^casms[_-](qa|test|sandbox|uat|hist|demo)([_-][a-z0-9_-]+)?$' THEN
    RAISE EXCEPTION 'Workforce planning fixture blocked: database "%" is neither an isolated QA/demo DB nor authorized via public.casms_target_identity (QA/DEMO)', v_db;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE success AND ((version='64' AND script='V64__supplier_workforce_service_packages.sql') OR (version='214' AND script='V214__supplier_workforce_service_packages.sql'))) THEN
    RAISE EXCEPTION 'Required workforce migration absent';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM casms_history_input.manifest WHERE dataset_id='CASMS-HIST-2026-06-11' AND source_kind='SYNTHETIC_QA') THEN
    RAISE EXCEPTION 'Expected historical synthetic dataset absent';
  END IF;
  IF (SELECT count(*) FROM casms_history_input.voyage)<>12 OR (SELECT count(*) FROM casms_history_input.v4_workforce_requirement)<>24 OR (SELECT count(*) FROM casms_history_input.v4_internal_staff_assignment)<>60 THEN
    RAISE EXCEPTION 'Historical input counts differ';
  END IF;
END $$;
CREATE SCHEMA casms_workforce_input;
CREATE TABLE casms_workforce_input.manifest (
 dataset_id text PRIMARY KEY, historical_dataset_id text NOT NULL,
 source_kind text NOT NULL CHECK(source_kind='SYNTHETIC_PLANNING_ESTIMATE'),
 operational_authority boolean NOT NULL CHECK(NOT operational_authority),
 notes text NOT NULL);
INSERT INTO casms_workforce_input.manifest VALUES ('CASMS-WF-MASTER-V1','CASMS-HIST-2026-06-11','SYNTHETIC_PLANNING_ESTIMATE',false,'Reference scenarios only; never treat as approved safety or supplier evidence. Dates are scenario coverage, not historical approvals.');
CREATE TABLE casms_workforce_input.requirement_candidate (
 tier text PRIMARY KEY, max_passengers int NOT NULL CHECK(max_passengers>0), max_cabins int NOT NULL CHECK(max_cabins>0),
 crew_headcount int NOT NULL CHECK(crew_headcount>0), housekeeping_headcount int NOT NULL CHECK(housekeeping_headcount>0),
 crew_roles jsonb NOT NULL, housekeeping_roles jsonb NOT NULL,
 source_kind text NOT NULL CHECK(source_kind IN ('V55_ESTIMATE','SCENARIO_ESTIMATE')),
 status text NOT NULL DEFAULT 'ESTIMATE' CHECK(status='ESTIMATE'));
INSERT INTO casms_workforce_input.requirement_candidate(tier,max_passengers,max_cabins,crew_headcount,housekeeping_headcount,crew_roles,housekeeping_roles,source_kind) VALUES
('S', 100, 50, 12, 6, '{"CAPTAIN":1,"DECK_OFFICER":2,"ENGINE_OFFICER":2,"DECK_RATING":4,"ENGINE_RATING":2,"SAFETY_STAFF":1}'::jsonb, '{"HOUSEKEEPING_SUPERVISOR":1,"HOUSEKEEPING":4,"LAUNDRY":1}'::jsonb, 'V55_ESTIMATE'),
('M', 250, 125, 24, 12, '{"CAPTAIN":1,"DECK_OFFICER":4,"ENGINE_OFFICER":4,"DECK_RATING":8,"ENGINE_RATING":5,"SAFETY_STAFF":2}'::jsonb, '{"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":8,"LAUNDRY":2}'::jsonb, 'V55_ESTIMATE'),
('L', 400, 200, 36, 20, '{"CAPTAIN":1,"DECK_OFFICER":6,"ENGINE_OFFICER":6,"DECK_RATING":12,"ENGINE_RATING":8,"SAFETY_STAFF":3}'::jsonb, '{"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":14,"LAUNDRY":4}'::jsonb, 'V55_ESTIMATE'),
('XL', 500, 260, 42, 26, '{"CAPTAIN":1,"DECK_OFFICER":7,"ENGINE_OFFICER":7,"DECK_RATING":14,"ENGINE_RATING":9,"SAFETY_STAFF":4}'::jsonb, '{"HOUSEKEEPING_SUPERVISOR":3,"HOUSEKEEPING":18,"LAUNDRY":5}'::jsonb, 'SCENARIO_ESTIMATE');
CREATE TABLE casms_workforce_input.pool_candidate (
 pool_code text PRIMARY KEY, supplier_reference text NOT NULL, workforce_group text NOT NULL CHECK(workforce_group IN ('SHIP_CREW','HOUSEKEEPING')),
 estimated_max_personnel int NOT NULL CHECK(estimated_max_personnel>0),
 status text NOT NULL DEFAULT 'ESTIMATE' CHECK(status='ESTIMATE'));
INSERT INTO casms_workforce_input.pool_candidate(pool_code,supplier_reference,workforce_group,estimated_max_personnel) VALUES
('WF-EST-ISEA-POOL', 'ISEA', 'SHIP_CREW', 84),
('WF-EST-NMS-POOL', 'NMS', 'SHIP_CREW', 84),
('WF-EST-ASHICO-POOL', 'ASHICO', 'SHIP_CREW', 84),
('WF-EST-OCSS-POOL', 'OCSS', 'HOUSEKEEPING', 52),
('WF-EST-HTA-POOL', 'HTA', 'HOUSEKEEPING', 52),
('WF-EST-HKCARE-POOL', 'HKCARE', 'HOUSEKEEPING', 52);
CREATE TABLE casms_workforce_input.package_candidate (
 package_code text PRIMARY KEY, supplier_reference text NOT NULL, workforce_group text NOT NULL CHECK(workforce_group IN ('SHIP_CREW','HOUSEKEEPING')),
 package_kind text NOT NULL CHECK(package_kind IN ('TEAM','PERSON')),
 tier text REFERENCES casms_workforce_input.requirement_candidate,
 max_passengers int NOT NULL CHECK(max_passengers>0), max_cabins int NOT NULL CHECK(max_cabins>0),
 min_days int NOT NULL CHECK(min_days>0), max_days int NOT NULL CHECK(max_days>=min_days),
 headcount int NOT NULL CHECK(headcount>0), role_counts jsonb NOT NULL,
 pricing_unit text NOT NULL CHECK(pricing_unit IN ('TEAM_TRIP','TEAM_DAY','PERSON_TRIP','PERSON_DAY')),
 reference_unit_cost_vnd bigint NOT NULL CHECK(reference_unit_cost_vnd>0),
 pool_code text NOT NULL REFERENCES casms_workforce_input.pool_candidate,
 source_kind text NOT NULL CHECK(source_kind IN ('V55_ESTIMATE','SCENARIO_ESTIMATE')),
 status text NOT NULL DEFAULT 'ESTIMATE' CHECK(status='ESTIMATE'),
 CHECK((package_kind='TEAM' AND tier IS NOT NULL AND pricing_unit IN ('TEAM_TRIP','TEAM_DAY')) OR
       (package_kind='PERSON' AND tier IS NULL AND headcount=1 AND pricing_unit IN ('PERSON_TRIP','PERSON_DAY'))));
INSERT INTO casms_workforce_input.package_candidate(package_code,supplier_reference,workforce_group,package_kind,tier,max_passengers,max_cabins,min_days,max_days,headcount,role_counts,pricing_unit,reference_unit_cost_vnd,pool_code,source_kind) VALUES
('PRD26-ISEA-S', 'ISEA', 'SHIP_CREW', 'TEAM', 'S', 100, 50, 5, 5, 12, '{"CAPTAIN":1,"DECK_OFFICER":2,"ENGINE_OFFICER":2,"DECK_RATING":4,"ENGINE_RATING":2,"SAFETY_STAFF":1}'::jsonb, 'TEAM_TRIP', 60000000, 'WF-EST-ISEA-POOL', 'V55_ESTIMATE'),
('PRD26-ISEA-M', 'ISEA', 'SHIP_CREW', 'TEAM', 'M', 250, 125, 1, 15, 24, '{"CAPTAIN":1,"DECK_OFFICER":4,"ENGINE_OFFICER":4,"DECK_RATING":8,"ENGINE_RATING":5,"SAFETY_STAFF":2}'::jsonb, 'TEAM_DAY', 21000000, 'WF-EST-ISEA-POOL', 'V55_ESTIMATE'),
('PRD26-ISEA-L', 'ISEA', 'SHIP_CREW', 'TEAM', 'L', 400, 200, 1, 30, 36, '{"CAPTAIN":1,"DECK_OFFICER":6,"ENGINE_OFFICER":6,"DECK_RATING":12,"ENGINE_RATING":8,"SAFETY_STAFF":3}'::jsonb, 'TEAM_DAY', 30000000, 'WF-EST-ISEA-POOL', 'V55_ESTIMATE'),
('WF-EST-ISEA-XL', 'ISEA', 'SHIP_CREW', 'TEAM', 'XL', 500, 260, 1, 30, 42, '{"CAPTAIN":1,"DECK_OFFICER":7,"ENGINE_OFFICER":7,"DECK_RATING":14,"ENGINE_RATING":9,"SAFETY_STAFF":4}'::jsonb, 'TEAM_DAY', 35000000, 'WF-EST-ISEA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ISEA-PERSON-CAPTAIN', 'ISEA', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"CAPTAIN":1}'::jsonb, 'PERSON_DAY', 840000, 'WF-EST-ISEA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ISEA-PERSON-DECK_OFFICER', 'ISEA', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"DECK_OFFICER":1}'::jsonb, 'PERSON_DAY', 840000, 'WF-EST-ISEA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ISEA-PERSON-ENGINE_OFFICER', 'ISEA', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"ENGINE_OFFICER":1}'::jsonb, 'PERSON_DAY', 840000, 'WF-EST-ISEA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ISEA-PERSON-DECK_RATING', 'ISEA', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"DECK_RATING":1}'::jsonb, 'PERSON_DAY', 840000, 'WF-EST-ISEA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ISEA-PERSON-ENGINE_RATING', 'ISEA', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"ENGINE_RATING":1}'::jsonb, 'PERSON_DAY', 840000, 'WF-EST-ISEA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ISEA-PERSON-SAFETY_STAFF', 'ISEA', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"SAFETY_STAFF":1}'::jsonb, 'PERSON_DAY', 840000, 'WF-EST-ISEA-POOL', 'SCENARIO_ESTIMATE'),
('PRD26-NMS-S', 'NMS', 'SHIP_CREW', 'TEAM', 'S', 100, 50, 1, 7, 12, '{"CAPTAIN":1,"DECK_OFFICER":2,"ENGINE_OFFICER":2,"DECK_RATING":4,"ENGINE_RATING":2,"SAFETY_STAFF":1}'::jsonb, 'TEAM_DAY', 12600000, 'WF-EST-NMS-POOL', 'V55_ESTIMATE'),
('PRD26-NMS-M', 'NMS', 'SHIP_CREW', 'TEAM', 'M', 250, 125, 1, 15, 24, '{"CAPTAIN":1,"DECK_OFFICER":4,"ENGINE_OFFICER":4,"DECK_RATING":8,"ENGINE_RATING":5,"SAFETY_STAFF":2}'::jsonb, 'TEAM_DAY', 22000000, 'WF-EST-NMS-POOL', 'V55_ESTIMATE'),
('PRD26-NMS-L', 'NMS', 'SHIP_CREW', 'TEAM', 'L', 400, 200, 1, 30, 36, '{"CAPTAIN":1,"DECK_OFFICER":6,"ENGINE_OFFICER":6,"DECK_RATING":12,"ENGINE_RATING":8,"SAFETY_STAFF":3}'::jsonb, 'TEAM_DAY', 31500000, 'WF-EST-NMS-POOL', 'V55_ESTIMATE'),
('WF-EST-NMS-XL', 'NMS', 'SHIP_CREW', 'TEAM', 'XL', 500, 260, 1, 30, 42, '{"CAPTAIN":1,"DECK_OFFICER":7,"ENGINE_OFFICER":7,"DECK_RATING":14,"ENGINE_RATING":9,"SAFETY_STAFF":4}'::jsonb, 'TEAM_DAY', 36800000, 'WF-EST-NMS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-NMS-PERSON-CAPTAIN', 'NMS', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"CAPTAIN":1}'::jsonb, 'PERSON_DAY', 880000, 'WF-EST-NMS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-NMS-PERSON-DECK_OFFICER', 'NMS', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"DECK_OFFICER":1}'::jsonb, 'PERSON_DAY', 880000, 'WF-EST-NMS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-NMS-PERSON-ENGINE_OFFICER', 'NMS', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"ENGINE_OFFICER":1}'::jsonb, 'PERSON_DAY', 880000, 'WF-EST-NMS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-NMS-PERSON-DECK_RATING', 'NMS', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"DECK_RATING":1}'::jsonb, 'PERSON_DAY', 880000, 'WF-EST-NMS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-NMS-PERSON-ENGINE_RATING', 'NMS', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"ENGINE_RATING":1}'::jsonb, 'PERSON_DAY', 880000, 'WF-EST-NMS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-NMS-PERSON-SAFETY_STAFF', 'NMS', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"SAFETY_STAFF":1}'::jsonb, 'PERSON_DAY', 880000, 'WF-EST-NMS-POOL', 'SCENARIO_ESTIMATE'),
('PRD26-ASHICO-S', 'ASHICO', 'SHIP_CREW', 'TEAM', 'S', 100, 50, 1, 7, 12, '{"CAPTAIN":1,"DECK_OFFICER":2,"ENGINE_OFFICER":2,"DECK_RATING":4,"ENGINE_RATING":2,"SAFETY_STAFF":1}'::jsonb, 'TEAM_DAY', 13200000, 'WF-EST-ASHICO-POOL', 'V55_ESTIMATE'),
('PRD26-ASHICO-M', 'ASHICO', 'SHIP_CREW', 'TEAM', 'M', 250, 125, 1, 15, 24, '{"CAPTAIN":1,"DECK_OFFICER":4,"ENGINE_OFFICER":4,"DECK_RATING":8,"ENGINE_RATING":5,"SAFETY_STAFF":2}'::jsonb, 'TEAM_DAY', 23100000, 'WF-EST-ASHICO-POOL', 'V55_ESTIMATE'),
('PRD26-ASHICO-L', 'ASHICO', 'SHIP_CREW', 'TEAM', 'L', 400, 200, 1, 30, 36, '{"CAPTAIN":1,"DECK_OFFICER":6,"ENGINE_OFFICER":6,"DECK_RATING":12,"ENGINE_RATING":8,"SAFETY_STAFF":3}'::jsonb, 'TEAM_DAY', 33000000, 'WF-EST-ASHICO-POOL', 'V55_ESTIMATE'),
('WF-EST-ASHICO-XL', 'ASHICO', 'SHIP_CREW', 'TEAM', 'XL', 500, 260, 1, 30, 42, '{"CAPTAIN":1,"DECK_OFFICER":7,"ENGINE_OFFICER":7,"DECK_RATING":14,"ENGINE_RATING":9,"SAFETY_STAFF":4}'::jsonb, 'TEAM_DAY', 38500000, 'WF-EST-ASHICO-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ASHICO-PERSON-CAPTAIN', 'ASHICO', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"CAPTAIN":1}'::jsonb, 'PERSON_DAY', 920000, 'WF-EST-ASHICO-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ASHICO-PERSON-DECK_OFFICER', 'ASHICO', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"DECK_OFFICER":1}'::jsonb, 'PERSON_DAY', 920000, 'WF-EST-ASHICO-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ASHICO-PERSON-ENGINE_OFFICER', 'ASHICO', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"ENGINE_OFFICER":1}'::jsonb, 'PERSON_DAY', 920000, 'WF-EST-ASHICO-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ASHICO-PERSON-DECK_RATING', 'ASHICO', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"DECK_RATING":1}'::jsonb, 'PERSON_DAY', 920000, 'WF-EST-ASHICO-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ASHICO-PERSON-ENGINE_RATING', 'ASHICO', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"ENGINE_RATING":1}'::jsonb, 'PERSON_DAY', 920000, 'WF-EST-ASHICO-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-ASHICO-PERSON-SAFETY_STAFF', 'ASHICO', 'SHIP_CREW', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"SAFETY_STAFF":1}'::jsonb, 'PERSON_DAY', 920000, 'WF-EST-ASHICO-POOL', 'SCENARIO_ESTIMATE'),
('PRD26-OCSS-S', 'OCSS', 'HOUSEKEEPING', 'TEAM', 'S', 100, 50, 5, 5, 6, '{"HOUSEKEEPING_SUPERVISOR":1,"HOUSEKEEPING":4,"LAUNDRY":1}'::jsonb, 'TEAM_TRIP', 20000000, 'WF-EST-OCSS-POOL', 'V55_ESTIMATE'),
('PRD26-OCSS-M', 'OCSS', 'HOUSEKEEPING', 'TEAM', 'M', 250, 125, 1, 15, 12, '{"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":8,"LAUNDRY":2}'::jsonb, 'TEAM_DAY', 7800000, 'WF-EST-OCSS-POOL', 'V55_ESTIMATE'),
('PRD26-OCSS-L', 'OCSS', 'HOUSEKEEPING', 'TEAM', 'L', 400, 200, 1, 30, 20, '{"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":14,"LAUNDRY":4}'::jsonb, 'TEAM_DAY', 12500000, 'WF-EST-OCSS-POOL', 'V55_ESTIMATE'),
('WF-EST-OCSS-XL', 'OCSS', 'HOUSEKEEPING', 'TEAM', 'XL', 500, 260, 1, 30, 26, '{"HOUSEKEEPING_SUPERVISOR":3,"HOUSEKEEPING":18,"LAUNDRY":5}'::jsonb, 'TEAM_DAY', 16300000, 'WF-EST-OCSS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-OCSS-PERSON-HOUSEKEEPING_SUPERVISOR', 'OCSS', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"HOUSEKEEPING_SUPERVISOR":1}'::jsonb, 'PERSON_DAY', 630000, 'WF-EST-OCSS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-OCSS-PERSON-HOUSEKEEPING', 'OCSS', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"HOUSEKEEPING":1}'::jsonb, 'PERSON_DAY', 630000, 'WF-EST-OCSS-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-OCSS-PERSON-LAUNDRY', 'OCSS', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"LAUNDRY":1}'::jsonb, 'PERSON_DAY', 630000, 'WF-EST-OCSS-POOL', 'SCENARIO_ESTIMATE'),
('PRD26-HTA-S', 'HTA', 'HOUSEKEEPING', 'TEAM', 'S', 100, 50, 1, 7, 6, '{"HOUSEKEEPING_SUPERVISOR":1,"HOUSEKEEPING":4,"LAUNDRY":1}'::jsonb, 'TEAM_DAY', 4200000, 'WF-EST-HTA-POOL', 'V55_ESTIMATE'),
('PRD26-HTA-M', 'HTA', 'HOUSEKEEPING', 'TEAM', 'M', 250, 125, 1, 15, 12, '{"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":8,"LAUNDRY":2}'::jsonb, 'TEAM_DAY', 8200000, 'WF-EST-HTA-POOL', 'V55_ESTIMATE'),
('PRD26-HTA-L', 'HTA', 'HOUSEKEEPING', 'TEAM', 'L', 400, 200, 1, 30, 20, '{"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":14,"LAUNDRY":4}'::jsonb, 'TEAM_DAY', 13100000, 'WF-EST-HTA-POOL', 'V55_ESTIMATE'),
('WF-EST-HTA-XL', 'HTA', 'HOUSEKEEPING', 'TEAM', 'XL', 500, 260, 1, 30, 26, '{"HOUSEKEEPING_SUPERVISOR":3,"HOUSEKEEPING":18,"LAUNDRY":5}'::jsonb, 'TEAM_DAY', 17100000, 'WF-EST-HTA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-HTA-PERSON-HOUSEKEEPING_SUPERVISOR', 'HTA', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"HOUSEKEEPING_SUPERVISOR":1}'::jsonb, 'PERSON_DAY', 660000, 'WF-EST-HTA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-HTA-PERSON-HOUSEKEEPING', 'HTA', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"HOUSEKEEPING":1}'::jsonb, 'PERSON_DAY', 660000, 'WF-EST-HTA-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-HTA-PERSON-LAUNDRY', 'HTA', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"LAUNDRY":1}'::jsonb, 'PERSON_DAY', 660000, 'WF-EST-HTA-POOL', 'SCENARIO_ESTIMATE'),
('PRD26-HKCARE-S', 'HKCARE', 'HOUSEKEEPING', 'TEAM', 'S', 100, 50, 1, 7, 6, '{"HOUSEKEEPING_SUPERVISOR":1,"HOUSEKEEPING":4,"LAUNDRY":1}'::jsonb, 'TEAM_DAY', 4400000, 'WF-EST-HKCARE-POOL', 'V55_ESTIMATE'),
('PRD26-HKCARE-M', 'HKCARE', 'HOUSEKEEPING', 'TEAM', 'M', 250, 125, 1, 15, 12, '{"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":8,"LAUNDRY":2}'::jsonb, 'TEAM_DAY', 8600000, 'WF-EST-HKCARE-POOL', 'V55_ESTIMATE'),
('PRD26-HKCARE-L', 'HKCARE', 'HOUSEKEEPING', 'TEAM', 'L', 400, 200, 1, 30, 20, '{"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":14,"LAUNDRY":4}'::jsonb, 'TEAM_DAY', 13800000, 'WF-EST-HKCARE-POOL', 'V55_ESTIMATE'),
('WF-EST-HKCARE-XL', 'HKCARE', 'HOUSEKEEPING', 'TEAM', 'XL', 500, 260, 1, 30, 26, '{"HOUSEKEEPING_SUPERVISOR":3,"HOUSEKEEPING":18,"LAUNDRY":5}'::jsonb, 'TEAM_DAY', 18000000, 'WF-EST-HKCARE-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-HKCARE-PERSON-HOUSEKEEPING_SUPERVISOR', 'HKCARE', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"HOUSEKEEPING_SUPERVISOR":1}'::jsonb, 'PERSON_DAY', 690000, 'WF-EST-HKCARE-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-HKCARE-PERSON-HOUSEKEEPING', 'HKCARE', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"HOUSEKEEPING":1}'::jsonb, 'PERSON_DAY', 690000, 'WF-EST-HKCARE-POOL', 'SCENARIO_ESTIMATE'),
('WF-EST-HKCARE-PERSON-LAUNDRY', 'HKCARE', 'HOUSEKEEPING', 'PERSON', NULL, 500, 260, 1, 30, 1, '{"LAUNDRY":1}'::jsonb, 'PERSON_DAY', 690000, 'WF-EST-HKCARE-POOL', 'SCENARIO_ESTIMATE');
-- Demand derived from existing historical inputs: these are requests/events, not confirmed staffing.
CREATE VIEW casms_workforce_input.voyage_workload AS
WITH demand AS (
 SELECT b.voyage_key,
 count(*) FILTER (WHERE d.domain='SERVICE') AS service_requests,
 count(*) FILTER (WHERE d.domain='POS') AS pos_requests,
 count(*) FILTER (WHERE d.domain='ACTIVITY') AS activity_requests,
 count(*) FILTER (WHERE d.domain='SHORE') AS shore_requests
 FROM casms_history_input.v3_demand d
 JOIN casms_history_input.passenger p ON p.passenger_key=d.passenger_key
 JOIN casms_history_input.booking b ON b.booking_key=p.booking_key GROUP BY b.voyage_key
)
SELECT v.voyage_key,v.ship_id,v.departure_at,v.return_at,v.reserved_passengers,v.reserved_rooms,
 coalesce(d.service_requests,0) AS service_requests,coalesce(d.pos_requests,0) AS pos_requests,
 coalesce(d.activity_requests,0) AS activity_requests,coalesce(d.shore_requests,0) AS shore_requests
FROM casms_history_input.voyage v LEFT JOIN demand d USING(voyage_key);
CREATE VIEW casms_workforce_input.voyage_requirement_candidate AS
SELECT r.requirement_key,r.voyage_key,r.ship_id,r.workforce_group,r.required_as_of,
 r.requested_passengers,r.requested_cabins,t.tier,
 CASE WHEN r.workforce_group='SHIP_CREW' THEN t.crew_headcount ELSE t.housekeeping_headcount END AS estimated_headcount,
 CASE WHEN r.workforce_group='SHIP_CREW' THEN t.crew_roles ELSE t.housekeeping_roles END AS estimated_role_counts,
 'ESTIMATE_ONLY'::text AS status
FROM casms_history_input.v4_workforce_requirement r
LEFT JOIN LATERAL (SELECT * FROM casms_workforce_input.requirement_candidate t
 WHERE t.max_passengers>=r.requested_passengers AND t.max_cabins>=r.requested_cabins
 ORDER BY t.max_passengers,t.max_cabins LIMIT 1) t ON true;
-- Internal work planning: original 60 requests remain unchanged. The grouped ASM request is
-- supplemented by candidate duty windows, NOT user assignments or compliant individual shifts.
CREATE VIEW casms_workforce_input.internal_duty_candidate AS
WITH windows AS (
 SELECT v.voyage_key,v.reserved_passengers,w.starts_at,least(w.starts_at+interval '12 hours',v.return_at) AS ends_at
 FROM casms_workforce_input.voyage_workload v
 CROSS JOIN LATERAL generate_series(v.departure_at,v.return_at-interval '1 microsecond',interval '12 hours') w(starts_at)
), demand AS (
 SELECT b.voyage_key,d.domain,d.requested_at FROM casms_history_input.v3_demand d
 JOIN casms_history_input.passenger p ON p.passenger_key=d.passenger_key
 JOIN casms_history_input.booking b ON b.booking_key=p.booking_key
), counts AS (
 SELECT w.voyage_key,w.reserved_passengers,w.starts_at,w.ends_at,
 count(*) FILTER (WHERE d.domain='SERVICE') AS service_requests,
 count(*) FILTER (WHERE d.domain='POS') AS pos_requests,
 count(*) FILTER (WHERE d.domain='ACTIVITY') AS activity_requests,
 count(*) FILTER (WHERE d.domain='SHORE') AS shore_requests
 FROM windows w LEFT JOIN demand d ON d.voyage_key=w.voyage_key AND d.requested_at>=w.starts_at AND d.requested_at<w.ends_at
 GROUP BY w.voyage_key,w.reserved_passengers,w.starts_at,w.ends_at
)
SELECT c.voyage_key,c.starts_at,c.ends_at,d.duty,d.workload_count,
 CASE WHEN d.duty='ASM_COORDINATION' THEN 1 WHEN d.workload_count=0 THEN 0
 WHEN c.reserved_passengers>400 THEN 3 ELSE 2 END AS estimated_slots,
 'ESTIMATE_ONLY'::text AS status
FROM counts c CROSS JOIN LATERAL (VALUES ('ASM_COORDINATION',0::bigint),('SERVICE',c.service_requests),('POS',c.pos_requests),('ACTIVITY',c.activity_requests),('SHORE',c.shore_requests)) d(duty,workload_count);
-- Explicit unresolved requests; no certificate or user created by this file.
CREATE VIEW casms_workforce_input.approval_requests AS
SELECT 'REQUIREMENT'::text AS request_type,requirement_key AS request_key,'PENDING_APPROVAL'::text AS status FROM casms_history_input.v4_workforce_requirement
UNION ALL SELECT 'OFFERING',offering_request_key,'PENDING_APPROVAL' FROM casms_history_input.v4_workforce_offering
UNION ALL SELECT 'CAPACITY_POOL',pool_request_key,'PENDING_APPROVAL' FROM casms_history_input.v4_workforce_capacity_pool
UNION ALL SELECT 'SAFETY',evidence_request_key,'PENDING_APPROVAL' FROM casms_history_input.v4_workforce_safety_evidence
UNION ALL SELECT 'INTERNAL_STAFF',staff_request_key,'PENDING_MAPPING' FROM casms_history_input.v4_internal_staff_assignment;
DO $$ BEGIN
 IF (SELECT count(*) FROM casms_workforce_input.requirement_candidate)<>4 OR
 (SELECT count(*) FROM casms_workforce_input.package_candidate)<>51 OR
 (SELECT count(*) FROM casms_workforce_input.pool_candidate)<>6 OR
 (SELECT count(*) FROM casms_workforce_input.voyage_requirement_candidate WHERE tier IS NOT NULL)<>24 OR
 (SELECT count(*) FROM casms_workforce_input.approval_requests)<>156 THEN
  RAISE EXCEPTION 'Unexpected workforce planning coverage';
 END IF;
 IF EXISTS(SELECT 1 FROM casms_workforce_input.requirement_candidate t WHERE
 t.crew_headcount<>(SELECT sum(value::int) FROM jsonb_each_text(t.crew_roles)) OR
 t.housekeeping_headcount<>(SELECT sum(value::int) FROM jsonb_each_text(t.housekeeping_roles)) OR
 (t.crew_roles->>'CAPTAIN')::int<>1) THEN RAISE EXCEPTION 'Invalid estimate role counts'; END IF;
 IF EXISTS(SELECT 1 FROM casms_workforce_input.package_candidate p WHERE
 p.headcount<>(SELECT sum(value::int) FROM jsonb_each_text(p.role_counts)) OR
 (p.package_kind='TEAM' AND p.workforce_group='SHIP_CREW' AND coalesce((p.role_counts->>'CAPTAIN')::int,0)<>1)) THEN
 RAISE EXCEPTION 'Invalid package composition'; END IF;
 IF (SELECT sum(service_requests+pos_requests+activity_requests+shore_requests) FROM casms_workforce_input.voyage_workload)<>2888 OR
 (SELECT sum(workload_count) FROM casms_workforce_input.internal_duty_candidate)<>2888 OR
 (SELECT count(*) FROM casms_workforce_input.internal_duty_candidate)<>180 THEN
 RAISE EXCEPTION 'Demand coverage mismatch'; END IF;
END $$;
COMMIT;
SELECT tier,max_passengers,max_cabins,crew_headcount,housekeeping_headcount,status FROM casms_workforce_input.requirement_candidate ORDER BY max_passengers;
SELECT package_kind,count(*) FROM casms_workforce_input.package_candidate GROUP BY package_kind ORDER BY package_kind;
SELECT request_type,count(*) FROM casms_workforce_input.approval_requests GROUP BY request_type ORDER BY request_type;
