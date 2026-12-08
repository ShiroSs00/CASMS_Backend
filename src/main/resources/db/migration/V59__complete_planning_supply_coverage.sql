-- CASMS V59 / V209: fill planning coverage from EXISTING candidate identities and budget rates.
-- Baseline reviewed: bb903a7a4d370c3c2ac6e744261c5109dc107602 (V58/V208).
-- Copy byte-identically to consolidated/legacy if version free. Flyway owns transaction.
-- No actual supplier, signature, roster, credential, approval, trip, stock or payment is fabricated.
SET LOCAL lock_timeout = '10s';
SET LOCAL statement_timeout = '10min';
DO $$ BEGIN
  IF to_regclass('public."MasterDataSourceEvidence"') IS NULL OR
     to_regclass('public."CatalogSupply"') IS NULL OR
     to_regclass('public."SupplierContractOffering"') IS NULL OR
     NOT EXISTS (SELECT 1 FROM public."MasterDataSourceEvidence" WHERE entity_kind='PLAN_CATALOG' AND source_kind='ESTIMATE') THEN
    RAISE EXCEPTION 'V58/V208 planning master data required';
  END IF;
END $$;

-- Only canonical V58 catalogue definitions (not cruise occurrences), with usable native prices.
CREATE TEMP TABLE v59_resource ON COMMIT DROP AS
SELECT 'SERVICE'::text AS kind, s.service_code AS code, s.service_id AS service_id,
       NULL::uuid AS activity_id, s.service_name AS name_vi,
       COALESCE(NULLIF(btrim(t.display_name),''),s.service_name) AS name_en,
       s.price::numeric AS price, s.unit_code::text AS sale_unit, 1 AS capacity,
       false AS internal_guidance
FROM public."Service" s
JOIN public."MasterDataSourceEvidence" e ON e.entity_kind='PLAN_CATALOG'
 AND e.source_kind='ESTIMATE' AND e.entity_code='SERVICE:'||s.service_code
LEFT JOIN public."CatalogTranslation" t ON t.entity_kind='SERVICE' AND t.entity_code=s.service_code AND t.locale='en'
WHERE s.status='ACTIVE' AND s.currency_code='VND' AND s.price>=0 AND NULLIF(btrim(s.unit_code),'') IS NOT NULL
UNION ALL
SELECT 'ACTIVITY', a.activity_code,NULL::uuid,a.onboard_activity_id,a.activity_name,
       COALESCE(NULLIF(btrim(t.display_name),''),a.activity_name),a.price::numeric,'SESSION',a.capacity,
       a.internal_guidance_allowed AND a.price=0
FROM public."OnboardActivity" a
JOIN public."MasterDataSourceEvidence" e ON e.entity_kind='PLAN_CATALOG'
 AND e.source_kind='ESTIMATE' AND e.entity_code='ACTIVITY:'||a.activity_code
LEFT JOIN public."CatalogTranslation" t ON t.entity_kind='ACTIVITY' AND t.entity_code=a.activity_code AND t.locale='en'
WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL
  AND a.status='PLANNED' AND a.currency_code='VND' AND a.price>=0 AND a.capacity>0;
CREATE UNIQUE INDEX v59_resource_key ON v59_resource(kind,code);

-- Existing public candidate identities only. Copy the existing unit/cost/component, not a new supplier quote.
-- A simple offering cannot encode participant-extra/allocation pricing; keep those in reference data.
-- Never override an existing supplier-resource contract or introduce SERVICE_ONLY for retail menu sales.
CREATE TEMP TABLE v59_candidate ON COMMIT DROP AS
WITH ranked AS (
 SELECT r.kind,r.code,r.service_id,r.activity_id,c.supply_id,c.supplier_id,
        c.cost_unit,c.unit_cost_vnd,c.cost_component,c.evidence,
        LEAST(COALESCE(c.effective_to,DATE '2027-12-07'),DATE '2027-12-07') AS until_date,
        row_number() OVER(PARTITION BY c.supplier_id,r.kind,r.code ORDER BY c.effective_from DESC,c.supply_id) AS rn
 FROM v59_resource r
 JOIN public."CatalogSupply" c ON (r.service_id IS NOT NULL AND c.service_id=r.service_id)
                              OR (r.activity_id IS NOT NULL AND c.activity_id=r.activity_id)
 JOIN public."Supplier" s ON s.supplier_id=c.supplier_id
 WHERE NOT r.internal_guidance AND c.source_type='OUTSOURCED' AND c.status='ESTIMATE'
   AND c.effective_from<=DATE '2026-12-08' AND (c.effective_to IS NULL OR c.effective_to>=DATE '2026-12-08')
   AND c.participant_extra_vnd=0 AND c.allocation_participants IS NULL
   AND NULLIF(btrim(c.cost_unit),'') IS NOT NULL AND c.unit_cost_vnd>=0
   AND s.supplier_type NOT IN ('INTERNAL_FLEET','INTERNAL_SHIP','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY')
   AND NOT EXISTS (SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
   AND EXISTS (SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.entity_kind='SUPPLIER'
       AND e.entity_code=s.supplier_id::text AND e.source_kind='PUBLIC_IDENTITY')
   AND EXISTS (SELECT 1 FROM public."SupplierCapability" p WHERE p.supplier_id=s.supplier_id
       AND p.capability=CASE r.kind WHEN 'SERVICE' THEN 'ONBOARD_SERVICE' ELSE 'ONBOARD_ACTIVITY' END)
   AND NOT EXISTS (SELECT 1 FROM public."Service" sv JOIN public."ServiceCategory" sc USING(service_category_id)
       WHERE sv.service_id=r.service_id AND sc.category_code='MD-RETAIL')
   AND NOT EXISTS (SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
       WHERE k.supplier_id=c.supplier_id AND k.status IN ('ACTIVE','DRAFT')
       AND ((r.service_id IS NOT NULL AND o.service_id=r.service_id) OR (r.activity_id IS NOT NULL AND o.activity_id=r.activity_id)))
)
SELECT *, 'CS:'||supply_id::text AS ref_code,
       md5('CASMS-V59-CONTRACT:'||supplier_id::text||':'||until_date::text)::uuid AS contract_id,
       md5('CASMS-V59-PLAN-OFFER:CS:'||supply_id::text)::uuid AS offering_id
FROM ranked WHERE rn=1;

INSERT INTO public."SupplierContract"(contract_id,supplier_id,contract_code,version,status,valid_from,valid_to,terms,engagement_type)
SELECT DISTINCT contract_id,supplier_id,'PLAN59-ST-'||to_char(until_date,'YYYYMMDD'),1,'DRAFT',DATE '2026-12-08',until_date,
 'Phương án dự toán nội địa lấy từ nguồn cung tham chiếu có sẵn; không phải báo giá, hợp đồng đã ký hoặc cam kết năng lực.', 'SHORT_TERM'
FROM v59_candidate ON CONFLICT DO NOTHING;
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM v59_candidate v WHERE NOT EXISTS(
    SELECT 1 FROM public."SupplierContract" k WHERE k.contract_id=v.contract_id AND k.supplier_id=v.supplier_id
      AND k.status='DRAFT' AND k.engagement_type='SHORT_TERM' AND k.signed_on IS NULL AND k.document_ref IS NULL
      AND k.valid_from=DATE '2026-12-08' AND k.valid_to=v.until_date)) THEN
    RAISE EXCEPTION 'V59 draft contract collision';
 END IF;
END $$;
INSERT INTO public."SupplierContractOffering"(offering_id,contract_id,offering_code,service_id,activity_id,unit,unit_cost,currency,max_quantity,terms,cost_component,fulfillment_mode,menu_goods_included_in_contract)
SELECT offering_id,contract_id,'PLAN59-'||supply_id::text,service_id,activity_id,cost_unit,unit_cost_vnd,'VND',NULL,
 'Dự toán nội địa; quota thực chưa xác nhận. Không dùng để duyệt hợp đồng hoặc vận hành.',cost_component,'SERVICE_ONLY',false
FROM v59_candidate ON CONFLICT DO NOTHING;
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM v59_candidate v WHERE NOT EXISTS(
    SELECT 1 FROM public."SupplierContractOffering" o WHERE o.offering_id=v.offering_id AND o.contract_id=v.contract_id
      AND o.service_id IS NOT DISTINCT FROM v.service_id AND o.activity_id IS NOT DISTINCT FROM v.activity_id
      AND o.unit=v.cost_unit AND o.unit_cost=v.unit_cost_vnd AND o.currency='VND' AND o.cost_component=v.cost_component
      AND o.fulfillment_mode='SERVICE_ONLY')) THEN RAISE EXCEPTION 'V59 offering collision'; END IF;
END $$;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'PLAN59_OFFER',ref_code,'ESTIMATE','CASMS CatalogSupply '||supply_id::text,
 jsonb_build_object('planningReady',true,'operationalReady',false,'offeringId',offering_id,'supplierId',supplier_id,
  'catalogSupplyId',supply_id,'resourceKind',kind,'resourceCode',code,'scope','DOMESTIC','unit',cost_unit,
  'unitCostVnd',unit_cost_vnd,'costComponent',cost_component,'commerciallyConfirmed',false,'sourceEvidence',evidence)::text,DATE '2026-12-08'
FROM v59_candidate ON CONFLICT DO NOTHING;

-- Fill ONLY missing usable native budget bases. For resources with no actual supplier candidate,
-- this is a budget line, never a fake supply assignment. Keep all existing approved rates intact.
-- Cost model reused from V55: service 40% direct non-labor (free service materials 5,000);
-- external activity per session 45% of full-capacity sale, minimum 350,000; free internal guidance 0 incremental.
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,service_id,activity_id,unit,unit_cost,basis,component,scope,effective_from,effective_to,evidence,assumption,status)
SELECT 'V59-PLAN-'||r.kind||'-'||r.code,left(r.name_vi,200),left(r.name_en,200),r.kind,r.service_id,r.activity_id,
 CASE WHEN r.kind='ACTIVITY' THEN 'SESSION' WHEN r.sale_unit='DAY' THEN 'PERSON_DAY'
      WHEN r.sale_unit='SESSION' THEN 'SESSION' WHEN r.sale_unit='ITEM' THEN 'ITEM' ELSE 'USE' END,
 CASE WHEN r.kind='SERVICE' THEN CASE WHEN r.price=0 THEN 5000 ELSE greatest(1000,round(r.price*0.4/1000)*1000) END
      WHEN r.internal_guidance THEN 0
      WHEN r.code IN ('MD-ACT-001','MD-ACT-002','MD-ACT-019','MD-ACT-020') THEN 15000000
      ELSE greatest(350000,round(r.price*r.capacity*0.45/1000)*1000) END,
 CASE WHEN r.kind='SERVICE' THEN 'VARIABLE' ELSE 'FIXED' END,
 CASE WHEN r.kind='SERVICE' OR r.internal_guidance THEN 'DIRECT_NON_LABOR' ELSE 'ALL_IN' END,
 'DOMESTIC',DATE '2026-12-08',DATE '2027-12-07','CASMS V55 estimate methodology; V59 gap-only fallback',
 'Dự toán nội địa, không phải báo giá nhà cung cấp. Không tính thêm nếu đã có nguồn cung hoặc chi phí ALL_IN bao gồm khoản này. Không phát sinh committed/actual/paid.', 'ESTIMATE'
FROM v59_resource r
WHERE NOT EXISTS(SELECT 1 FROM public."EconomicsReferenceRate" x WHERE x.status IN ('ESTIMATE','APPROVED')
 AND x.scope IN ('DOMESTIC','ALL') AND x.effective_from<=DATE '2026-12-08'
 AND (x.effective_to IS NULL OR x.effective_to>=DATE '2026-12-08')
 AND ((r.service_id IS NOT NULL AND x.service_id=r.service_id) OR (r.activity_id IS NOT NULL AND x.activity_id=r.activity_id)))
ON CONFLICT(rate_code) DO NOTHING;

-- Audit input coverage. No claim that every record is commercially usable; exact counts are DB-dependent.
SELECT r.kind,count(*) AS catalogue_count,
 count(*) FILTER (WHERE EXISTS(SELECT 1 FROM public."EconomicsReferenceRate" x WHERE x.status IN ('ESTIMATE','APPROVED')
    AND x.scope IN ('DOMESTIC','ALL') AND x.effective_from<=DATE '2026-12-08' AND (x.effective_to IS NULL OR x.effective_to>=DATE '2026-12-08')
    AND ((r.service_id IS NOT NULL AND x.service_id=r.service_id) OR (r.activity_id IS NOT NULL AND x.activity_id=r.activity_id)))) AS with_budget_rate,
 count(*) FILTER (WHERE EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id)
    WHERE k.status IN ('ACTIVE','DRAFT') AND ((r.service_id IS NOT NULL AND o.service_id=r.service_id) OR (r.activity_id IS NOT NULL AND o.activity_id=r.activity_id)))) AS with_contract_or_proposal,
 count(*) FILTER (WHERE r.internal_guidance) AS free_internal_guidance
FROM v59_resource r GROUP BY r.kind ORDER BY r.kind;
SELECT count(*) AS new_candidate_offers FROM v59_candidate;
