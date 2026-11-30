-- Keep reusable master data intact while narrowing default trip planning geography.
INSERT INTO public.trip_geography_catalog (kind, code, label, description, display_order, status)
VALUES ('COUNTRY', 'KR', 'Hàn Quốc', 'South Korea', 3, 'ACTIVE')
ON CONFLICT (kind, code) DO UPDATE
SET label = EXCLUDED.label,
    display_order = EXCLUDED.display_order,
    status = 'ACTIVE';

-- The full ISO list seeded by V154 is retained, but disabled until explicitly needed.
-- Countries created through the geography API have a NULL description and retain their chosen status.
UPDATE public.trip_geography_catalog
SET status = 'INACTIVE'
WHERE kind = 'COUNTRY'
  AND code NOT IN ('VN', 'JP', 'KR', 'SG', 'TH')
  AND (description IS NOT NULL OR code = 'MY');

UPDATE public.trip_geography_catalog
SET status = 'ACTIVE',
    display_order = CASE code
        WHEN 'VN' THEN 1
        WHEN 'JP' THEN 2
        WHEN 'KR' THEN 3
        WHEN 'SG' THEN 4
        WHEN 'TH' THEN 5
    END
WHERE kind = 'COUNTRY'
  AND code IN ('VN', 'JP', 'KR', 'SG', 'TH');
