-- Optional caps preserve historical fare offers; V3 validates both caps before sale.
ALTER TABLE public."DepartureFarePackage"
 ADD COLUMN max_sale_quantity integer CHECK(max_sale_quantity>0),
 ADD COLUMN max_cabins integer CHECK(max_cabins>0),
 ADD CONSTRAINT fare_offer_caps_paired CHECK((max_sale_quantity IS NULL)=(max_cabins IS NULL));
