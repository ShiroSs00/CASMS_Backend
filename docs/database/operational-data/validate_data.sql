-- Read-only checks after candidate V4.
SELECT 'services' AS dataset,count(*) FROM public."Service" WHERE service_code LIKE 'MD-SVC-%' OR service_code LIKE 'OP-SVC-%'
UNION ALL SELECT 'products',count(*) FROM public."Product" WHERE product_code LIKE 'OP-PROD-%' OR product_code='MD-PROD-001'
UNION ALL SELECT 'activities',count(*) FROM public."OnboardActivity" WHERE catalog_entry AND (activity_code LIKE 'MD-ACT-%' OR activity_code LIKE 'OP-ACT-%')
UNION ALL SELECT 'shore_tours',count(*) FROM public."ShoreExcursion" WHERE excursion_code LIKE 'MD-EX-%' AND cruise_stop_id IS NULL
UNION ALL SELECT 'packages',count(*) FROM public."TourPackage" WHERE package_code LIKE 'OP-PKG-%'
UNION ALL SELECT 'employees staging',count(*) FROM public."OperationalSeedEmployee" WHERE employee_code LIKE 'MD-EMP-%'
UNION ALL SELECT 'employees HR',count(*) FROM public."Employee" WHERE employee_code LIKE 'MD-EMP-%';
SELECT status,count(*) FROM public."Service" GROUP BY status;
SELECT status,count(*) FROM public."Product" GROUP BY status;
SELECT status,verification_status,count(*) FROM public."Supplier" GROUP BY status,verification_status;
SELECT e.excursion_code FROM public."ShoreExcursion" e WHERE e.excursion_code LIKE 'MD-EX-%' AND NOT EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id);
SELECT p.package_code FROM public."TourPackage" p WHERE p.package_code LIKE 'OP-PKG-%' AND NOT EXISTS(SELECT 1 FROM public."TourPackageService" s WHERE s.tour_package_id=p.tour_package_id) AND NOT EXISTS(SELECT 1 FROM public."TourPackageActivity" a WHERE a.tour_package_id=p.tour_package_id);
