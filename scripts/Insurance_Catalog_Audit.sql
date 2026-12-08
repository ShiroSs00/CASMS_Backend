-- Read-only post-migration audit; no writes, no customer/employee PII.
-- Run in PostgreSQL after V62/V212. Findings marked historical must be reviewed, not deleted.
WITH insurer AS (
 SELECT s.supplier_id,s.supplier_name,s.status,s.verification_status,
  NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability<>'INSURANCE') AS pure
 FROM public."Supplier" s WHERE EXISTS (SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
), slots AS (
 SELECT a.scope,b.risk,c.kind FROM (VALUES ('DOMESTIC'),('INTERNATIONAL')) a(scope)
 CROSS JOIN (VALUES ('LOW'),('MEDIUM'),('HIGH')) b(risk)
 CROSS JOIN (VALUES ('BASELINE'),('OPTIONAL_ADDON')) c(kind)
), counts AS (
 SELECT i.*,sl.scope,sl.risk,sl.kind,(SELECT count(*) FROM public."InsuranceReferencePlan" p
 WHERE p.supplier_id=i.supplier_id AND p.scope=sl.scope AND p.risk_level=sl.risk AND p.coverage_kind=sl.kind
 AND p.status='ESTIMATE' AND p.effective_from<=(now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
 AND (p.effective_to IS NULL OR p.effective_to>=(now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)
 AND NULLIF(btrim(p.coverage_note),'') IS NOT NULL AND NULLIF(btrim(p.exclusions),'') IS NOT NULL
 AND (sl.kind='BASELINE' OR p.premium_per_person_day_vnd>0)) AS plan_count
 FROM insurer i CROSS JOIN slots sl
)
SELECT supplier_name,status,verification_status,pure,count(*) FILTER(WHERE plan_count>0) AS covered_slots,
 count(*) FILTER(WHERE plan_count=0) AS missing_slots, sum(plan_count) AS usable_reference_rows,
 string_agg(scope||'/'||risk||'/'||kind,', ' ORDER BY scope,risk,kind) FILTER(WHERE plan_count=0) AS missing
FROM counts GROUP BY supplier_id,supplier_name,status,verification_status,pure ORDER BY supplier_name;

-- Wrong current associations for insurance suppliers; don't modify history automatically.
WITH i AS (SELECT s.supplier_id,s.supplier_name FROM public."Supplier" s JOIN public."SupplierCapability" c USING(supplier_id) WHERE c.capability='INSURANCE')
SELECT i.supplier_name,'MIXED_CAPABILITY' AS issue,c.capability AS item FROM i JOIN public."SupplierCapability" c USING(supplier_id) WHERE c.capability<>'INSURANCE'
UNION ALL SELECT i.supplier_name,'CURRENT_OFFERING',o.offering_code FROM i JOIN public."SupplierContract" k USING(supplier_id) JOIN public."SupplierContractOffering" o USING(contract_id) WHERE o.retired_at IS NULL AND k.status IN ('DRAFT','ACTIVE')
UNION ALL SELECT i.supplier_name,'CURRENT_MENU',m.menu_code FROM i JOIN public."SupplierMenu" m USING(supplier_id) WHERE m.status<>'RETIRED'
UNION ALL SELECT i.supplier_name,'CURRENT_TEAM',t.team_code FROM i JOIN public."SupplierWorkforceTeam" t USING(supplier_id) WHERE t.status<>'RETIRED'
UNION ALL SELECT i.supplier_name,'CURRENT_ROSTER',w.member_code FROM i JOIN public."SupplierWorkforceMember" w USING(supplier_id) WHERE w.status<>'INACTIVE'
UNION ALL SELECT i.supplier_name,'ACTIVE_STATION',st.station_id::text FROM i JOIN public."SupplierContract" k USING(supplier_id) JOIN public."SupplierContractOffering" o USING(contract_id) JOIN public."SupplierServiceStation" st USING(offering_id) WHERE st.active
ORDER BY 1,2,3;

-- Old global estimates without supplier are legitimate reference-only records, not selectable plans.
SELECT p.plan_code,p.supplier_id,p.status,p.coverage_kind,p.scope,p.risk_level,
 CASE WHEN p.supplier_id IS NULL THEN 'GLOBAL_REFERENCE_ONLY'
 WHEN NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=p.supplier_id AND c.capability='INSURANCE') THEN 'WRONG_SUPPLIER_CAPABILITY'
 WHEN NULLIF(btrim(p.exclusions),'') IS NULL THEN 'INCOMPLETE_LEGACY_REFERENCE'
 ELSE 'OK' END AS audit_result
FROM public."InsuranceReferencePlan" p ORDER BY p.plan_code;

-- Historical selection links to another supplier or global plan. Preserve selections and report.
SELECT c.selection_id,c.plan_code,c.coverage_kind,c.status,'HISTORICAL_PLAN_OWNER_MISMATCH' AS issue
FROM public."CruiseInsuranceSelection" c JOIN public."InsuranceReferencePlan" p USING(plan_code)
WHERE c.supplier_id IS DISTINCT FROM p.supplier_id;
