-- Domestic Vietnam cruise fare policy for the existing VAT-exclusive uniform fare model.
-- Prefer an existing explicit policy and leave future operator schedules intact.
INSERT INTO public."TaxRateCatalog"
(tax_code,country_code,name_vi,name_en,rate,effective_from,effective_to,active,source_ref,source_url,applicability_note)
SELECT 'VAT_CRUISE_FARE_EXCLUSIVE','VN','Thuế GTGT giá vé du lịch nội địa',
       'VAT on domestic cruise fare',0.10,DATE '2026-12-04',
       (SELECT min(effective_from) FROM public."TaxRateCatalog"
        WHERE tax_code='VAT_CRUISE_FARE_EXCLUSIVE' AND country_code='VN' AND active
          AND effective_from>DATE '2026-12-04'),true,
       'Luật 48/2024/QH15 Điều 9(3); áp dụng mức chuẩn trong mô hình giá vé CASMS',
       'https://vanban.chinhphu.vn/?docid=212476&pageid=27160',
       'Áp dụng cho giá vé chuyến du lịch nội địa Việt Nam chịu mức chuẩn và chưa gồm VAT. '
       'Không xác định mức ưu đãi, miễn thuế hoặc phân bổ các cấu phần chịu mức thuế khác nhau.'
WHERE NOT EXISTS (
    SELECT 1 FROM public."TaxRateCatalog"
    WHERE tax_code='VAT_CRUISE_FARE_EXCLUSIVE' AND country_code='VN' AND active
       AND effective_from<=DATE '2026-12-04'
       AND (effective_to IS NULL OR DATE '2026-12-04'<effective_to)
)
ON CONFLICT (country_code,tax_code,effective_from) DO NOTHING;
