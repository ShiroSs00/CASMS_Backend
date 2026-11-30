-- Internal demo catalog only. Indicative prices are not commercial approval.
-- Services remain unavailable for onboard/pre-cruise purchase and independent sale.
UPDATE public."Service"
SET status = 'ACTIVE',
    can_sell_independently = false,
    can_buy_pre_cruise = false,
    can_buy_onboard = false,
    updated_at = now()
WHERE (service_code LIKE 'OP-SVC-%' OR service_code LIKE 'MD-SVC-%')
  AND status = 'INACTIVE'
  AND price IS NOT NULL;

UPDATE public."Product"
SET status = 'ACTIVE',
    updated_at = now()
WHERE (product_code LIKE 'OP-PROD-%' OR product_code = 'MD-PROD-001')
  AND status = 'INACTIVE'
  AND unit_price > 0;
