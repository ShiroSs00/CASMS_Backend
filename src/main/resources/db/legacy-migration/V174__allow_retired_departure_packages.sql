-- Remove offers from cruise preparation while preserving price, benefit and booking references.
ALTER TABLE public."DepartureFarePackage"
    DROP CONSTRAINT "DepartureFarePackage_status_check",
    ADD CONSTRAINT "DepartureFarePackage_status_check"
        CHECK (status IN ('DRAFT','PUBLISHED','RETIRED'));

-- Retain withdrawn proposal revisions so a new proposal cannot reuse an old edit token.
ALTER TABLE public."CruiseServiceLocationRequest"
    DROP CONSTRAINT "CruiseServiceLocationRequest_status_check",
    ADD CONSTRAINT "CruiseServiceLocationRequest_status_check"
        CHECK (status IN ('PENDING','CONFIRMED','RETURNED','WITHDRAWN'));

CREATE OR REPLACE VIEW public."CruiseAvailablePackageService" AS
SELECT DISTINCT c.cruise_id, s.service_id
FROM public."Cruise" c
JOIN public."Deck" d USING (ship_id)
JOIN public."DeckServiceAssignment" a USING (deck_id)
JOIN public."Service" s USING (service_id)
LEFT JOIN public."CruiseServiceLocationRequest" r
    ON r.cruise_id=c.cruise_id AND r.service_id=s.service_id AND r.status<>'WITHDRAWN'
WHERE s.status='ACTIVE'
  AND (r.service_id IS NULL OR (r.status='CONFIRMED' AND d.deck_id=r.deck_id));
