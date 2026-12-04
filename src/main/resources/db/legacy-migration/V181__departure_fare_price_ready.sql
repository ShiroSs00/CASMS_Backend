-- READY is preparation evidence. Sale and purchase still require whole-plan approval.
ALTER TABLE public."DepartureFarePackagePrice"
    DROP CONSTRAINT "DepartureFarePackagePrice_status_check";

ALTER TABLE public."DepartureFarePackagePrice"
    ADD CONSTRAINT "DepartureFarePackagePrice_status_check"
    CHECK (status IN ('DRAFT','SUBMITTED','READY','APPROVED','RETURNED'));

UPDATE public."DepartureFarePackagePrice" p
SET status='READY', revision=p.revision+1
FROM public."DepartureFarePackage" f
JOIN public."Cruise" c ON c.cruise_id=f.cruise_id
LEFT JOIN public."CruisePlanReview" r ON r.cruise_id=c.cruise_id
WHERE p.offer_id=f.offer_id
  AND p.status IN ('DRAFT','SUBMITTED')
  AND f.status IN ('DRAFT','PUBLISHED')
  AND NOT f.sale_enabled
  AND c.status='DRAFT'
  AND c.opened_for_sale_at IS NULL
  AND c.ship_id=f.ship_id
  AND (
      COALESCE(r.status, 'DRAFT') IN ('DRAFT','WITHDRAWN','REVISION_REQUESTED')
      OR (r.status='SUBMITTED' AND p.status='SUBMITTED' AND EXISTS (
          SELECT 1 FROM public."CruisePlanPackageSelectionItem" x
          WHERE x.cruise_id=c.cruise_id AND x.offer_id=f.offer_id AND x.price_revision_id=p.price_revision_id
      ))
  )
  AND p.template_version_id=f.template_version_id
  AND p.offer_commercial_revision=f.commercial_revision
  AND p.currency_code=c.sale_currency
  AND p.price_unit='PERSON'
  AND p.amount>=0
  AND (p.currency_code='USD' OR (p.currency_code='VND' AND p.amount=trunc(p.amount)))
  AND NOT EXISTS (
      SELECT 1 FROM public."BookingFareSnapshot" b WHERE b.price_revision_id=p.price_revision_id
  )
  AND NOT EXISTS (
      SELECT 1 FROM public."BookingPassenger" b WHERE b.fare_price_revision_id=p.price_revision_id
  );
