-- Public operator information for the existing Phu Quoc planning candidate.
-- References: https://phuquoctrip.com/vi/hon-may-rut-trong
-- https://phuquoctrip.com/en/blog/may-rut-trong-island-the-ultimate-tropical-paradise-in-phu-quoc.html

UPDATE public."ShoreExcursion" excursion
SET description = 'Tham quan Hòn Mây Rút Trong thuộc quần đảo An Thới, phía nam Phú Quốc. John’s Tours công bố tuyến WaterBus từ cảng An Thới qua Sunset Town đến đảo. Cần xác nhận phương án đưa đón từ cảng tàu khách, điểm tập trung và giờ về cho từng chuyến.',
    updated_at = now()
FROM public."Port" port, public."Destination" destination
WHERE excursion.excursion_code = 'MD-EX-022'
  AND excursion.cruise_stop_id IS NULL
  AND port.port_id = excursion.port_id AND port.port_code = 'VNPQC'
  AND destination.destination_id = excursion.destination_id
  AND destination.destination_name = 'Hòn Mây Rút Trong'
  AND NULLIF(btrim(excursion.description), '') IS NULL;

UPDATE public."Supplier" supplier
SET contact_phone = '+84974990999',
    contact_email = CASE WHEN NULLIF(btrim(supplier.contact_email), '') IS NULL
        THEN 'salemanager.johnstours@phuquoctrip.com' ELSE supplier.contact_email END,
    updated_at = now()
WHERE supplier.supplier_id = '5f4e9f64-547e-5213-9974-6c7a7b2c5448'
  AND NULLIF(btrim(supplier.contact_phone), '') IS NULL;
