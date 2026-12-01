-- Run on the DBA-approved database with a read-only role.
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;

-- Count candidates from the demo catalogue and production synthetic inventory.
SELECT 'Ship' AS entity, count(*) AS candidates FROM public."Ship" WHERE ship_code = 'DEMO-CATALOG-SHIP'
UNION ALL SELECT 'Deck', count(*) FROM public."Deck" JOIN public."Ship" USING (ship_id) WHERE ship_code = 'DEMO-CATALOG-SHIP'
UNION ALL SELECT 'Cabin', count(*) FROM public."Cabin" JOIN public."Ship" USING (ship_id) WHERE ship_code = 'DEMO-CATALOG-SHIP'
UNION ALL SELECT 'Service', count(*) FROM public."Service" WHERE service_code LIKE 'DEMO-%'
UNION ALL SELECT 'Product', count(*) FROM public."Product" WHERE product_code LIKE 'DEMO-%'
UNION ALL SELECT 'TourPackage', count(*) FROM public."TourPackage" WHERE package_code LIKE 'DEMO-%'
UNION ALL SELECT 'ServiceSchedule', count(*) FROM public."ServiceSchedule" JOIN public."Service" USING (service_id) WHERE schedule_code LIKE 'DEMO-%' OR service_code LIKE 'DEMO-%'
UNION ALL SELECT 'PosDeviceInventory', count(*) FROM public."PosDeviceInventory" WHERE data_origin = 'SYNTHETIC_INVENTORY';

-- Map supplied reference codes to existing keys before any upsert.
WITH reference_ports(reference_code, port_code) AS (
    VALUES ('VN-HLG', 'VNHLG'), ('VN-CMY', 'VNHUE'), ('VN-TSA', 'VNDAD'),
           ('VN-NTR', 'VNNHA'), ('VN-CRA', 'VNCNA'), ('VN-PMY', 'VNVUT')
)
SELECT reference.reference_code, reference.port_code AS expected_existing_code,
       port.port_code IS NOT NULL AS existing_code_found,
       alias.port_code IS NOT NULL AS reference_code_also_exists,
       port.country_code, port.time_zone_id, port.status
FROM reference_ports reference
LEFT JOIN public."Port" port ON port.port_code = reference.port_code
LEFT JOIN public."Port" alias ON alias.port_code = reference.reference_code
ORDER BY reference.reference_code;

-- Operational catalogue counts and evidence gaps. No customer or staff details are returned.
SELECT 'Tour definition' AS entity, count(*) AS total,
       count(*) FILTER (WHERE destination_id IS NULL OR NULLIF(btrim(meeting_point), '') IS NULL
           OR btrim(meeting_point) = 'Chưa xác nhận điểm tập trung' OR estimated_duration_minutes IS NULL) AS missing_data
FROM public."ShoreExcursion" WHERE cruise_stop_id IS NULL
UNION ALL
SELECT 'Supplier', count(*), count(*) FILTER (WHERE status IS DISTINCT FROM 'ACTIVE'
    OR verification_status IS DISTINCT FROM 'VERIFIED')
FROM public."Supplier";

-- List direct foreign keys for dependency review. This does not count referencing rows.
SELECT con.confrelid::regclass AS referenced_table,
       con.conrelid::regclass AS referencing_table,
       pg_get_constraintdef(con.oid) AS constraint_definition
FROM pg_constraint con
WHERE con.contype = 'f'
  AND con.confrelid IN (
      'public."Ship"'::regclass, 'public."Deck"'::regclass, 'public."Cabin"'::regclass,
      'public."Service"'::regclass, 'public."Product"'::regclass, 'public."TourPackage"'::regclass,
      'public."ServiceSchedule"'::regclass, 'public."PosDeviceInventory"'::regclass
  )
ORDER BY 1, 2, 3;

-- The candidate tour remains subject to operational review.
SELECT excursion.excursion_code, supplier.status AS supplier_status,
       supplier.verification_status,
       CASE
           WHEN NULLIF(btrim(excursion.meeting_point), '') IS NULL THEN 'MISSING'
           WHEN btrim(excursion.meeting_point) = 'Chưa xác nhận điểm tập trung' THEN 'PLACEHOLDER'
           ELSE 'PRESENT_REQUIRES_REVIEW'
       END AS meeting_point_state,
       excursion.estimated_duration_minutes,
       schedule.duration_minutes AS indicative_duration_minutes,
       schedule.data_origin AS duration_origin
FROM public."ShoreExcursion" excursion
LEFT JOIN public."Supplier" supplier USING (supplier_id)
LEFT JOIN public."ShoreExcursionScheduleTemplate" schedule USING (shore_excursion_id)
WHERE excursion.excursion_code = 'MD-EX-022';

ROLLBACK;
