-- Recover only the approved simulation tour references left on inactive gateways by V15/V165.
-- Hạ Long serves the Cát Bà cluster through Gia Luận. Cam Ranh serves Nha Trang.
-- The central Sài Gòn gateway serves the city and Củ Chi references.
CREATE TEMP TABLE casms_shore_gateway_repair ON COMMIT DROP AS
SELECT e.shore_excursion_id, e.destination_id, gateway.port_id, gateway.port_name, supplier.supplier_id
FROM (VALUES
    ('MD-EX-004', 'VNHPH', 'VNHLG', 'Vịnh Lan Hạ'),
    ('MD-EX-005', 'VNHPH', 'VNHLG', 'Làng Việt Hải'),
    ('MD-EX-006', 'VNHPH', 'VNHLG', 'Vườn quốc gia Cát Bà'),
    ('MD-EX-016', 'VNNHA', 'VNCNA', 'Hòn Mun'),
    ('MD-EX-017', 'VNNHA', 'VNCNA', 'Tháp Bà Ponagar'),
    ('MD-EX-018', 'VNSGN', 'MD-PORT-VN-SAIGON', 'Dinh Độc Lập'),
    ('MD-EX-019', 'VNSGN', 'MD-PORT-VN-SAIGON', 'Địa đạo Củ Chi'),
    ('MD-EX-020', 'VNVUT', 'MD-PORT-VN-SAIGON', 'Dinh Độc Lập')
) AS seed(excursion_code, old_port_code, gateway_code, destination_name)
JOIN public."ShoreExcursion" e ON e.excursion_code=seed.excursion_code
JOIN public."Port" old_port ON old_port.port_id=e.port_id
    AND old_port.port_code=seed.old_port_code AND old_port.status='INACTIVE'
JOIN public."Port" gateway ON gateway.port_code=seed.gateway_code
    AND gateway.status='ACTIVE' AND gateway.country_code='VN'
JOIN public."Destination" d ON d.destination_id=e.destination_id
    AND d.destination_name=seed.destination_name AND d.country_code='VN' AND d.status='ACTIVE'
JOIN public."Supplier" previous ON previous.supplier_id=e.supplier_id
    AND previous.status='INACTIVE' AND previous.verification_status='PENDING'
JOIN public."Supplier" supplier ON supplier.supplier_id='e1650000-0000-4000-8000-000000000001'
    AND supplier.supplier_type='CASMS_SIMULATION_ONLY'
    AND supplier.status='ACTIVE' AND supplier.verification_status='VERIFIED'
WHERE e.cruise_stop_id IS NULL
  AND e.status='PLANNED' AND e.definition_status='DRAFT'
  AND strpos(coalesce(e.notes, ''), 'CATALOG_PROPOSAL:') > 0
  AND nullif(btrim(e.description), '') IS NOT NULL
  AND nullif(btrim(e.meeting_point), '') IS NOT NULL
  AND e.estimated_duration_minutes >= 30
  AND e.minimum_participants > 0 AND e.maximum_capacity >= e.minimum_participants
  AND e.price >= 0 AND e.currency_code='VND';

INSERT INTO public."PortDestinationAccess" (port_id, destination_id)
SELECT DISTINCT port_id, destination_id FROM casms_shore_gateway_repair
ON CONFLICT DO NOTHING;

UPDATE public."ShoreExcursion" e
SET port_id=repair.port_id,
    supplier_id=repair.supplier_id,
    definition_status='ACTIVE',
    meeting_point='Tập trung tại khu vực đón khách của ' || repair.port_name
        || '; cầu/bến cụ thể được xác nhận trong thông báo hành trình.',
    notes=concat_ws(E'\n', nullif(e.notes, ''),
        '[SIMULATION_ONLY] Cảng đón, nhà cung cấp và giá phục vụ đồ án CASMS; không phải điều kiện thương mại.'),
    updated_at=now()
FROM casms_shore_gateway_repair repair
WHERE e.shore_excursion_id=repair.shore_excursion_id;

UPDATE public."ShoreExcursionScheduleTemplate" template
SET data_origin='SIMULATION_APPROVED'
FROM casms_shore_gateway_repair repair
WHERE template.shore_excursion_id=repair.shore_excursion_id
  AND template.data_origin='INDICATIVE_NOT_APPROVED';
