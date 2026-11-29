-- Run on a freshly provisioned V1–V3 database before creating accounts.
\set ON_ERROR_STOP on
BEGIN READ ONLY;

DO $validation$
DECLARE
    expectation record;
    table_name text;
    actual bigint;
BEGIN
    FOR expectation IN SELECT * FROM (VALUES
        ('Port', 52), ('Destination', 207), ('PortDestinationAccess', 234),
        ('Supplier', 18), ('ServiceCategory', 8), ('Service', 35),
        ('OnboardActivity', 20), ('ShoreExcursion', 35), ('OperationalSeedEmployee', 120),
        ('CommercialPolicyCatalog', 5), ('CatalogTranslation', 22), ('Product', 1),
        ('OperationalRegulation', 1), ('TourPackage', 1), ('TourPackageService', 1),
        ('TourPackageActivity', 1), ('trip_geography_catalog', 252), ('business_code_rule', 5)
    ) AS expected(name, rows) LOOP
        EXECUTE format('SELECT count(*) FROM public.%I', expectation.name) INTO actual;
        IF actual <> expectation.rows THEN
            RAISE EXCEPTION '% has % records; expected %', expectation.name, actual, expectation.rows;
        END IF;
        RAISE NOTICE '%: %', expectation.name, actual;
    END LOOP;

    FOR table_name IN
        SELECT tablename FROM pg_tables WHERE schemaname = 'public'
          AND tablename NOT IN ('Port', 'Destination', 'PortDestinationAccess', 'Supplier',
              'ServiceCategory', 'Service', 'OnboardActivity', 'ShoreExcursion', 'OperationalSeedEmployee',
              'CommercialPolicyCatalog', 'CatalogTranslation', 'Product', 'OperationalRegulation',
              'TourPackage', 'TourPackageService', 'TourPackageActivity', 'trip_geography_catalog',
              'business_code_rule', 'RolePermission', 'RolePermissionMapping', 'flyway_schema_history')
    LOOP
        EXECUTE format('SELECT count(*) FROM public.%I', table_name) INTO actual;
        IF actual <> 0 THEN RAISE EXCEPTION 'Unexpected records in %', table_name; END IF;
    END LOOP;

    IF (SELECT count(*) FROM trip_geography_catalog WHERE kind = 'COUNTRY') <> 249
       OR (SELECT count(*) FROM trip_geography_catalog WHERE kind = 'REGION') <> 3
       OR EXISTS (SELECT 1 FROM pg_constraint WHERE contype = 'f' AND connamespace = 'public'::regnamespace AND NOT convalidated)
       OR EXISTS (SELECT 1 FROM "Destination" GROUP BY country_code, lower(destination_name) HAVING count(*) > 1)
       OR EXISTS (SELECT 1 FROM "Port" WHERE status <> 'INACTIVE' OR latitude IS NOT NULL OR longitude IS NOT NULL)
       OR EXISTS (SELECT 1 FROM "Supplier" WHERE status <> 'INACTIVE' OR verification_status <> 'PENDING'
                   OR contact_email IS NOT NULL OR contact_phone IS NOT NULL)
       OR EXISTS (SELECT 1 FROM "OnboardActivity" WHERE NOT catalog_entry OR status <> 'PLANNED' OR cruise_id IS NOT NULL)
       OR EXISTS (SELECT 1 FROM "ShoreExcursion" e WHERE status <> 'PLANNED' OR NOT EXISTS (
                   SELECT 1 FROM "PortDestinationAccess" a
                   WHERE a.port_id = e.port_id AND a.destination_id = e.destination_id))
       OR EXISTS (SELECT 1 FROM "OperationalSeedEmployee" WHERE status <> 'DRAFT' OR proposed_email NOT LIKE '%@example.invalid')
       OR EXISTS (SELECT 1 FROM "Service" WHERE status <> 'INACTIVE' OR can_sell_independently OR can_buy_pre_cruise OR can_buy_onboard)
       OR EXISTS (SELECT 1 FROM "Product" WHERE status <> 'INACTIVE')
       OR EXISTS (SELECT 1 FROM "TourPackage" WHERE status <> 'DRAFT' OR owner_cruise_id IS NOT NULL)
       OR EXISTS (SELECT 1 FROM "CommercialPolicyCatalog" WHERE status <> 'DRAFT')
       OR EXISTS (SELECT 1 FROM "OperationalRegulation" WHERE status <> 'DRAFT' OR owning_cruise_id IS NOT NULL) THEN
        RAISE EXCEPTION 'Geography, foreign keys or master data eligibility failed validation';
    END IF;

    IF (SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1', '2', '3')) <> 3
       OR (SELECT count(*) FROM flyway_schema_history WHERE version IS NOT NULL) <> 3
       OR NOT EXISTS (SELECT 1 FROM "RolePermission" WHERE role = 'ADMIN')
       OR NOT EXISTS (SELECT 1 FROM "RolePermissionMapping" WHERE role = 'ADMIN') THEN
        RAISE EXCEPTION 'Unexpected Flyway history or missing ADMIN role configuration';
    END IF;
END;
$validation$;

COMMIT;
