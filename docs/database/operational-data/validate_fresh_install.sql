-- Use only on disposable fresh database after V1-V17.
DO $$ BEGIN
 IF (SELECT count(*) FROM public."Service" WHERE service_code LIKE 'MD-SVC-%' OR service_code LIKE 'OP-SVC-%') <> 75 THEN RAISE EXCEPTION 'Service count'; END IF;
 IF EXISTS (SELECT 1 FROM public."Service" WHERE (service_code LIKE 'MD-SVC-%' OR service_code LIKE 'OP-SVC-%') AND (status = 'INACTIVE' OR description ILIKE '%chưa duyệt mở bán%' OR description ILIKE '%not approved for sale%') AND (can_sell_independently OR can_buy_pre_cruise OR can_buy_onboard)) THEN RAISE EXCEPTION 'Service activation/sale guard'; END IF;
 IF (SELECT count(*) FROM public."Product" WHERE product_code LIKE 'OP-PROD-%' OR product_code='MD-PROD-001') <> 120 THEN RAISE EXCEPTION 'Product count'; END IF;
 IF EXISTS (SELECT 1 FROM public."Product" WHERE (product_code LIKE 'OP-PROD-%' OR product_code='MD-PROD-001') AND unit_price > 0 AND status <> 'ACTIVE') THEN RAISE EXCEPTION 'Product activation'; END IF;
 IF (SELECT count(*) FROM public."OnboardActivity" WHERE catalog_entry AND (activity_code LIKE 'MD-ACT-%' OR activity_code LIKE 'OP-ACT-%')) <> 36 THEN RAISE EXCEPTION 'Activity count'; END IF;
 IF (SELECT count(*) FROM public."ShoreExcursion" WHERE excursion_code LIKE 'MD-EX-%' AND cruise_stop_id IS NULL) <> 35 THEN RAISE EXCEPTION 'Tour count'; END IF;
 IF EXISTS (SELECT 1 FROM public."ShoreExcursion" WHERE excursion_code LIKE 'MD-EX-%' AND cruise_stop_id IS NULL AND (definition_status <> 'ACTIVE' OR estimated_duration_minutes IS NULL OR estimated_duration_minutes <= 0)) THEN RAISE EXCEPTION 'Tour definition lifecycle/defaults'; END IF;
 IF EXISTS (SELECT 1 FROM public."ShoreExcursion" WHERE excursion_code LIKE 'MD-EX-%' AND cruise_stop_id IS NULL AND btrim(meeting_point)='Chưa xác nhận điểm tập trung') THEN RAISE EXCEPTION 'Placeholder meeting point remains'; END IF;
 IF (SELECT count(*) FROM public."TourPackage" WHERE package_code LIKE 'OP-PKG-%' OR package_code='MD-PKG-001') <> 25 THEN RAISE EXCEPTION 'Package count'; END IF;
 IF (SELECT count(*) FROM public."OperationalSeedEmployee" WHERE employee_code LIKE 'MD-EMP-%') <> 120 THEN RAISE EXCEPTION 'HR roster count'; END IF;
 IF EXISTS (SELECT 1 FROM public."PosDeviceInventory" WHERE data_origin='SYNTHETIC_INVENTORY' AND status='READY_UNASSIGNED') THEN RAISE EXCEPTION 'Unassigned synthetic POS inventory remains'; END IF;
 IF (SELECT count(*) FROM public."ShoreExcursionScheduleTemplate") <> 35 OR (SELECT count(*) FROM public."OnboardActivityScheduleTemplate") <> 36 THEN RAISE EXCEPTION 'Schedule template count'; END IF;
 IF EXISTS (SELECT 1 FROM public."ShoreExcursion" e WHERE e.excursion_code LIKE 'MD-EX-%' AND NOT EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id)) THEN RAISE EXCEPTION 'Tour relation missing'; END IF;
 IF (SELECT count(*) FROM public.flyway_schema_history WHERE version IN ('1','2','3','4','5','6','7') AND success) <> 7 THEN RAISE EXCEPTION 'Flyway history incomplete'; END IF;
END $$;
