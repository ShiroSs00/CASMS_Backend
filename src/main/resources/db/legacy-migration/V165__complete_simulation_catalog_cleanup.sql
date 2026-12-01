-- Remove only unreferenced sample records, preserve business history, and complete
-- the explicitly approved academic simulation catalog with visible provenance.

CREATE TEMP TABLE casms_demo_package_cleanup (
    tour_package_id uuid PRIMARY KEY,
    package_code varchar(100) NOT NULL
) ON COMMIT DROP;
DO $$
DECLARE package_row record;
DECLARE fk record;
DECLARE referenced boolean;
DECLARE safe_to_delete boolean;
BEGIN
    FOR package_row IN
        SELECT tour_package_id,package_code FROM public."TourPackage"
        WHERE package_code ILIKE 'DEMO-%'
    LOOP
        safe_to_delete := NOT EXISTS (
            SELECT 1 FROM public."TourPackage" child
            WHERE child.parent_package_id=package_row.tour_package_id
              AND child.package_code NOT ILIKE 'DEMO-%');
        IF safe_to_delete THEN
            FOR fk IN
                SELECT DISTINCT kcu.table_schema,kcu.table_name,kcu.column_name
                FROM information_schema.table_constraints tc
                JOIN information_schema.key_column_usage kcu
                  ON kcu.constraint_name=tc.constraint_name AND kcu.constraint_schema=tc.constraint_schema
                JOIN information_schema.constraint_column_usage ccu
                  ON ccu.constraint_name=tc.constraint_name AND ccu.constraint_schema=tc.constraint_schema
                WHERE tc.constraint_type='FOREIGN KEY'
                  AND ccu.table_schema='public' AND ccu.table_name='TourPackage'
                  AND ccu.column_name='tour_package_id'
                  AND NOT (kcu.table_schema='public' AND kcu.table_name IN
                      ('TourPackageService','TourPackageActivity','TourPackageExcursion','PackageEntitlement','TourPackage'))
            LOOP
                EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I.%I WHERE %I=$1)',
                               fk.table_schema,fk.table_name,fk.column_name)
                   INTO referenced USING package_row.tour_package_id;
                IF referenced THEN
                    safe_to_delete := false;
                    EXIT;
                END IF;
            END LOOP;
        END IF;
        IF safe_to_delete THEN
            INSERT INTO casms_demo_package_cleanup(tour_package_id,package_code)
            VALUES(package_row.tour_package_id,package_row.package_code);
        END IF;
    END LOOP;
END $$;

DELETE FROM public."CatalogTranslation" t
USING casms_demo_package_cleanup p
WHERE t.entity_kind='PACKAGE' AND t.entity_code=p.package_code;

DELETE FROM public."TourPackageService" m
USING casms_demo_package_cleanup p
WHERE m.tour_package_id=p.tour_package_id;
DELETE FROM public."TourPackageActivity" m
USING casms_demo_package_cleanup p
WHERE m.tour_package_id=p.tour_package_id;
DELETE FROM public."TourPackageExcursion" m
USING casms_demo_package_cleanup p
WHERE m.tour_package_id=p.tour_package_id;
DELETE FROM public."PackageEntitlement" e
USING casms_demo_package_cleanup p
WHERE e.tour_package_id=p.tour_package_id;

UPDATE public."TourPackage" child
SET parent_package_id=NULL, updated_at=now()
WHERE child.tour_package_id IN (SELECT tour_package_id FROM casms_demo_package_cleanup)
  AND child.parent_package_id IN (SELECT tour_package_id FROM casms_demo_package_cleanup);
DELETE FROM public."TourPackage" p
USING casms_demo_package_cleanup cleanup
WHERE p.tour_package_id=cleanup.tour_package_id;

-- Cancelled, unassigned sample schedules are removed only when no service request references them.
DELETE FROM public."ServiceSchedule" schedule
USING public."Service" service
WHERE schedule.service_id=service.service_id
  AND service.service_code ILIKE 'DEMO-%'
  AND schedule.status='CANCELLED'
  AND schedule.cruise_id IS NULL AND schedule.cruise_stop_id IS NULL
  AND NOT EXISTS (
      SELECT 1 FROM public."ServiceRequest" request
      WHERE request.service_schedule_id=schedule.service_schedule_id);

-- Sample service rows with any remaining FK reference are retained but excluded from operations.
CREATE TEMP TABLE casms_demo_service_cleanup (service_id uuid PRIMARY KEY, service_code varchar(50)) ON COMMIT DROP;
DO $$
DECLARE service_row record;
DECLARE fk record;
DECLARE referenced boolean;
DECLARE safe_to_delete boolean;
BEGIN
    FOR service_row IN
        SELECT service_id, service_code FROM public."Service" WHERE service_code ILIKE 'DEMO-%'
    LOOP
        safe_to_delete := true;
        FOR fk IN
            SELECT DISTINCT kcu.table_schema, kcu.table_name, kcu.column_name
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON kcu.constraint_name=tc.constraint_name AND kcu.constraint_schema=tc.constraint_schema
            JOIN information_schema.constraint_column_usage ccu
              ON ccu.constraint_name=tc.constraint_name AND ccu.constraint_schema=tc.constraint_schema
            WHERE tc.constraint_type='FOREIGN KEY'
              AND ccu.table_schema='public' AND ccu.table_name='Service'
              AND ccu.column_name='service_id'
              AND NOT (kcu.table_schema='public' AND kcu.table_name='ServiceOperationPolicy')
        LOOP
            EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I.%I WHERE %I=$1)',
                           fk.table_schema, fk.table_name, fk.column_name)
               INTO referenced USING service_row.service_id;
            IF referenced THEN
                safe_to_delete := false;
                EXIT;
            END IF;
        END LOOP;
        IF safe_to_delete THEN
            INSERT INTO casms_demo_service_cleanup(service_id,service_code)
            VALUES(service_row.service_id,service_row.service_code);
        END IF;
    END LOOP;
END $$;

DELETE FROM public."CatalogTranslation" t
USING casms_demo_service_cleanup cleanup
WHERE t.entity_kind='SERVICE' AND t.entity_code=cleanup.service_code;
DELETE FROM public."Service" s
USING casms_demo_service_cleanup cleanup
WHERE s.service_id=cleanup.service_id;
UPDATE public."Service"
SET status='INACTIVE', can_sell_independently=false, can_buy_onboard=false,
    can_buy_pre_cruise=false, updated_at=now()
WHERE service_code ILIKE 'DEMO-%';

-- The only demo product in the verified database has no FK or purchase-history references.
CREATE TEMP TABLE casms_demo_product_cleanup (product_id uuid PRIMARY KEY) ON COMMIT DROP;
DO $$
DECLARE product_row record;
DECLARE fk record;
DECLARE referenced boolean;
DECLARE safe_to_delete boolean;
BEGIN
    FOR product_row IN
        SELECT product_id FROM public."Product" WHERE product_code ILIKE 'DEMO-%'
    LOOP
        safe_to_delete := true;
        FOR fk IN
            SELECT DISTINCT kcu.table_schema, kcu.table_name, kcu.column_name
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON kcu.constraint_name=tc.constraint_name AND kcu.constraint_schema=tc.constraint_schema
            JOIN information_schema.constraint_column_usage ccu
              ON ccu.constraint_name=tc.constraint_name AND ccu.constraint_schema=tc.constraint_schema
            WHERE tc.constraint_type='FOREIGN KEY'
              AND ccu.table_schema='public' AND ccu.table_name='Product'
              AND ccu.column_name='product_id'
        LOOP
            EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I.%I WHERE %I=$1)',
                           fk.table_schema, fk.table_name, fk.column_name)
               INTO referenced USING product_row.product_id;
            IF referenced THEN
                safe_to_delete := false;
                EXIT;
            END IF;
        END LOOP;
        IF safe_to_delete THEN
            INSERT INTO casms_demo_product_cleanup(product_id) VALUES(product_row.product_id);
        END IF;
    END LOOP;
END $$;
DELETE FROM public."CatalogTranslation" t
USING casms_demo_product_cleanup cleanup, public."Product" p
WHERE p.product_id=cleanup.product_id
  AND t.entity_code=p.product_code AND t.entity_kind='PRODUCT';
DELETE FROM public."Product" p
USING casms_demo_product_cleanup cleanup
WHERE p.product_id=cleanup.product_id;

-- Remove expired, unassigned USD sample activity sessions only when completely unreferenced.
CREATE TEMP TABLE casms_demo_activity_cleanup (activity_id uuid PRIMARY KEY) ON COMMIT DROP;
DO $$
DECLARE activity_row record;
DECLARE fk record;
DECLARE referenced boolean;
DECLARE safe_to_delete boolean;
BEGIN
    FOR activity_row IN
        SELECT onboard_activity_id
        FROM public."OnboardActivity"
        WHERE activity_code LIKE 'AC-%' AND NOT catalog_entry
          AND cruise_id IS NULL AND currency_code='USD' AND end_time < now()
    LOOP
        safe_to_delete := true;
        FOR fk IN
            SELECT DISTINCT kcu.table_schema, kcu.table_name, kcu.column_name
            FROM information_schema.table_constraints tc
            JOIN information_schema.key_column_usage kcu
              ON kcu.constraint_name=tc.constraint_name AND kcu.constraint_schema=tc.constraint_schema
            JOIN information_schema.constraint_column_usage ccu
              ON ccu.constraint_name=tc.constraint_name AND ccu.constraint_schema=tc.constraint_schema
            WHERE tc.constraint_type='FOREIGN KEY'
              AND ccu.table_schema='public' AND ccu.table_name='OnboardActivity'
              AND ccu.column_name='onboard_activity_id'
        LOOP
            EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I.%I WHERE %I=$1)',
                           fk.table_schema, fk.table_name, fk.column_name)
               INTO referenced USING activity_row.onboard_activity_id;
            IF referenced THEN
                safe_to_delete := false;
                EXIT;
            END IF;
        END LOOP;
        IF safe_to_delete THEN
            INSERT INTO casms_demo_activity_cleanup(activity_id)
            VALUES(activity_row.onboard_activity_id);
        END IF;
    END LOOP;
END $$;
DELETE FROM public."OnboardActivity" a
USING casms_demo_activity_cleanup cleanup
WHERE a.onboard_activity_id=cleanup.activity_id;

-- The isolated catalogue ship is removed only if no operational, inventory, or history row uses it.
DELETE FROM public."Cabin" cabin
USING public."Ship" ship
WHERE cabin.ship_id=ship.ship_id AND ship.ship_code='DEMO-CATALOG-SHIP'
  AND NOT EXISTS (SELECT 1 FROM public."CabinAssignment" x WHERE x.cabin_id=cabin.cabin_id)
  AND NOT EXISTS (SELECT 1 FROM public."LocationRecord" x WHERE x.cabin_id=cabin.cabin_id)
  AND NOT EXISTS (SELECT 1 FROM public."OnboardActivity" x WHERE x.cabin_id=cabin.cabin_id)
  AND NOT EXISTS (SELECT 1 FROM public."OperationalIssue" x WHERE x.cabin_id=cabin.cabin_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShipCruisePackageCabinMappingItem" x WHERE x.cabin_id=cabin.cabin_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShipModelObject" x WHERE x.cabin_id=cabin.cabin_id)
  AND NOT EXISTS (SELECT 1 FROM public."TripPlanEntry" x WHERE x.cabin_id=cabin.cabin_id);
DELETE FROM public."Deck" deck
USING public."Ship" ship
WHERE deck.ship_id=ship.ship_id AND ship.ship_code='DEMO-CATALOG-SHIP'
  AND NOT EXISTS (SELECT 1 FROM public."Cabin" x WHERE x.deck_id=deck.deck_id)
  AND NOT EXISTS (SELECT 1 FROM public."CruiseServiceLocationRequest" x WHERE x.deck_id=deck.deck_id)
  AND NOT EXISTS (SELECT 1 FROM public."DeckServiceAssignment" x WHERE x.deck_id=deck.deck_id)
  AND NOT EXISTS (SELECT 1 FROM public."LocationDevice" x WHERE x.deck_id=deck.deck_id)
  AND NOT EXISTS (SELECT 1 FROM public."LocationRecord" x WHERE x.deck_id=deck.deck_id)
  AND NOT EXISTS (SELECT 1 FROM public."OnboardActivity" x WHERE x.deck_id=deck.deck_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShipModelObject" x WHERE x.deck_id=deck.deck_id)
  AND NOT EXISTS (SELECT 1 FROM public."TripPlanEntry" x WHERE x.deck_id=deck.deck_id);
DELETE FROM public."Ship" ship
WHERE ship.ship_code='DEMO-CATALOG-SHIP'
  AND NOT EXISTS (SELECT 1 FROM public."Cabin" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."Deck" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."BookingFareSnapshot" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."Cruise" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."CruisePackageAddonOffer" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."CruisePackageLogicalCategory" x WHERE x.source_ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."DepartureFarePackage" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."FarePackageTemplateVersion" x WHERE x.source_ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."LocationDevice" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."LocationRecord" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."OperationalIssue" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."PosTerminal" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShipCruisePackageCabinMapping" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShipCruiseUsage" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShipModel" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShipRegulation" x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public.ship_maintenance_record x WHERE x.ship_id=ship.ship_id)
  AND NOT EXISTS (SELECT 1 FROM public.ship_operational_profile_history x WHERE x.ship_id=ship.ship_id);

-- Simulation suppliers are explicitly internal test identities, never real vendors or contacts.
CREATE TEMP TABLE casms_simulation_supplier (
    country_code char(2) PRIMARY KEY,
    supplier_id uuid NOT NULL UNIQUE,
    supplier_name varchar(250) NOT NULL
) ON COMMIT DROP;
INSERT INTO casms_simulation_supplier VALUES
    ('VN','e1650000-0000-4000-8000-000000000001','CASMS simulation shore operator - Vietnam'),
    ('SG','e1650000-0000-4000-8000-000000000002','CASMS simulation shore operator - Singapore'),
    ('TH','e1650000-0000-4000-8000-000000000003','CASMS simulation shore operator - Thailand'),
    ('HK','e1650000-0000-4000-8000-000000000004','CASMS simulation shore operator - Hong Kong'),
    ('ID','e1650000-0000-4000-8000-000000000005','CASMS simulation shore operator - Indonesia'),
    ('JP','e1650000-0000-4000-8000-000000000006','CASMS simulation shore operator - Japan'),
    ('KH','e1650000-0000-4000-8000-000000000007','CASMS simulation shore operator - Cambodia'),
    ('MY','e1650000-0000-4000-8000-000000000008','CASMS simulation shore operator - Malaysia'),
    ('KR','e1650000-0000-4000-8000-000000000009','CASMS simulation shore operator - South Korea');

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM public."Supplier" s
        JOIN casms_simulation_supplier simulation ON simulation.supplier_id=s.supplier_id
        WHERE s.supplier_type IS DISTINCT FROM 'CASMS_SIMULATION_ONLY'
    ) THEN
        RAISE EXCEPTION 'A reserved simulation supplier ID already belongs to a non-simulation supplier';
    END IF;
END $$;

INSERT INTO public."Supplier" (
    supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,
    status,verification_status,verified_at,verified_by,verification_notes,notes,created_at,updated_at)
SELECT supplier_id,supplier_name,'CASMS_SIMULATION_ONLY',
       'Simulation identity - no real person',NULL,NULL,
       'ACTIVE','VERIFIED',now(),NULL,
       'Academic simulation approval only; this is not commercial supplier verification.',
       'Synthetic in-system operator for CASMS operational exercises; no real legal entity, contract, contact, or booking is represented.',
       now(),now()
FROM casms_simulation_supplier
ON CONFLICT (supplier_id) DO UPDATE SET
    supplier_name=excluded.supplier_name,
    supplier_type=excluded.supplier_type,
    contact_name=excluded.contact_name,
    contact_phone=NULL,
    contact_email=NULL,
    status='ACTIVE',
    verification_status='VERIFIED',
    verified_at=COALESCE(public."Supplier".verified_at,now()),
    verified_by=NULL,
    verification_notes=excluded.verification_notes,
    notes=excluded.notes,
    updated_at=now()
WHERE public."Supplier".supplier_type='CASMS_SIMULATION_ONLY';

-- Activate only complete catalog definitions with an active port, destination access,
-- complete simulation logistics, VND price and an explicitly labelled simulation supplier.
UPDATE public."ShoreExcursion" e
SET supplier_id=simulation.supplier_id,
    definition_status='ACTIVE',
    meeting_point=CASE
        WHEN btrim(e.meeting_point) ILIKE '%sẽ được xác nhận%'
          OR btrim(e.meeting_point) ILIKE '%chưa xác nhận%'
        THEN 'Tập trung tại khu vực đón khách của ' || port.port_name
             || '; cầu/bến cụ thể được xác nhận trong thông báo hành trình.'
        ELSE e.meeting_point END,
    notes=concat_ws(E'\n',NULLIF(e.notes,''),
        '[SIMULATION_ONLY] Giá, nhà cung cấp và cấu hình vận hành là dữ liệu mô phỏng cho đồ án CASMS; không phải báo giá hoặc hợp đồng thương mại.'),
    updated_at=now()
FROM public."Destination" destination
JOIN casms_simulation_supplier simulation ON simulation.country_code=destination.country_code
JOIN public."Port" port ON port.status='ACTIVE'
JOIN public."PortDestinationAccess" access
  ON access.port_id=port.port_id AND access.destination_id=destination.destination_id
WHERE e.destination_id=destination.destination_id
  AND e.port_id=port.port_id
  AND e.excursion_code LIKE 'MD-EX-%'
  AND e.cruise_stop_id IS NULL
  AND e.status='PLANNED'
  AND destination.status='ACTIVE'
  AND e.description IS NOT NULL AND btrim(e.description)<>''
  AND e.estimated_duration_minutes>=30
  AND e.meeting_point IS NOT NULL AND btrim(e.meeting_point)<>''
  AND e.minimum_participants>0
  AND e.maximum_capacity>=e.minimum_participants
  AND e.price IS NOT NULL AND e.price>=0
  AND e.currency_code='VND';

UPDATE public."ShoreExcursionScheduleTemplate" template
SET data_origin='SIMULATION_APPROVED'
FROM public."ShoreExcursion" e
WHERE e.shore_excursion_id=template.shore_excursion_id
  AND e.excursion_code LIKE 'MD-EX-%'
  AND e.definition_status='ACTIVE';

UPDATE public."CatalogTranslation" t
SET description=concat_ws(E'\n\n',NULLIF(t.description,''),
    CASE WHEN t.locale='vi'
         THEN 'Dữ liệu tour mô phỏng được phê duyệt cho đồ án CASMS; không phải chào bán thương mại.'
         ELSE 'Approved simulation data for the CASMS academic environment; not a commercial offer.' END),
    updated_at=now()
FROM public."ShoreExcursion" e
WHERE t.entity_kind='SHORE_TOUR' AND t.entity_code=e.excursion_code
  AND e.excursion_code LIKE 'MD-EX-%'
  AND e.definition_status='ACTIVE'
  AND coalesce(t.description,'') NOT ILIKE '%not a commercial offer%'
  AND coalesce(t.description,'') NOT ILIKE '%không phải chào bán thương mại%';

-- Replace only the five legacy USD service catalog rows with VND simulation values and usable terms.
UPDATE public."Service" s
SET service_name=CASE s.service_code
        WHEN 'SRV-BAR-01' THEN 'Đồ uống theo món tại quầy bar'
        WHEN 'SRV-BF-01' THEN 'Suất buffet bữa sáng'
        WHEN 'SRV-DN-01' THEN 'Bữa tối nhà hàng chọn món'
        WHEN 'SRV-FIT-01' THEN 'Quyền sử dụng phòng tập'
        WHEN 'SRV-LU-01' THEN 'Suất buffet bữa trưa'
    END,
    description=CASE s.service_code
        WHEN 'SRV-BAR-01' THEN 'Dịch vụ đồ uống theo món tại khu vực bar. Giá và điều kiện là dữ liệu mô phỏng nội bộ.'
        WHEN 'SRV-BF-01' THEN 'Suất buffet sáng theo chương trình hải trình; đã gồm trong dịch vụ lưu trú mô phỏng, không bán riêng.'
        WHEN 'SRV-DN-01' THEN 'Bữa tối chọn món mô phỏng; cần xác nhận chỗ và giờ phục vụ theo chuyến.'
        WHEN 'SRV-FIT-01' THEN 'Quyền sử dụng phòng tập trên tàu trong giờ mở cửa; dịch vụ mô phỏng miễn phí, không bán riêng.'
        WHEN 'SRV-LU-01' THEN 'Suất buffet trưa theo chương trình hải trình; đã gồm trong dịch vụ lưu trú mô phỏng, không bán riêng.'
    END,
    service_category_id=category.service_category_id,
    unit_code=CASE s.service_code
        WHEN 'SRV-BAR-01' THEN 'GLASS'
        WHEN 'SRV-BF-01' THEN 'MEAL'
        WHEN 'SRV-DN-01' THEN 'MEAL'
        WHEN 'SRV-FIT-01' THEN 'DAY'
        WHEN 'SRV-LU-01' THEN 'MEAL'
    END,
    price=CASE s.service_code
        WHEN 'SRV-BAR-01' THEN 180000
        WHEN 'SRV-BF-01' THEN 0
        WHEN 'SRV-DN-01' THEN 950000
        WHEN 'SRV-FIT-01' THEN 0
        WHEN 'SRV-LU-01' THEN 0
    END,
    currency_code='VND',
    can_sell_independently=s.service_code IN ('SRV-BAR-01','SRV-DN-01'),
    can_buy_onboard=s.service_code IN ('SRV-BAR-01','SRV-DN-01'),
    can_buy_pre_cruise=s.service_code='SRV-DN-01',
    requires_schedule=false,
    requires_staff=s.service_code IN ('SRV-BAR-01','SRV-DN-01','SRV-BF-01','SRV-LU-01'),
    default_required_staff=1,
    usage_terms=CASE s.service_code
        WHEN 'SRV-BAR-01' THEN 'Đơn giá mô phỏng cho một phần đồ uống; xác nhận món, thời gian phục vụ và tổng tiền trước khi ghi nhận.'
        WHEN 'SRV-BF-01' THEN 'Một suất cho mỗi hành khách đủ điều kiện theo gói lưu trú; không tạo yêu cầu bán riêng.'
        WHEN 'SRV-DN-01' THEN 'Một suất cho mỗi hành khách; cần xác nhận giờ và khả năng phục vụ trước khi xác nhận yêu cầu.'
        WHEN 'SRV-FIT-01' THEN 'Sử dụng theo giờ mở cửa và nội quy khu vực; nhân viên có thể từ chối khi khu vực quá tải.'
        WHEN 'SRV-LU-01' THEN 'Một suất cho mỗi hành khách đủ điều kiện theo gói lưu trú; không tạo yêu cầu bán riêng.'
    END,
    cancellation_terms=CASE s.service_code
        WHEN 'SRV-BAR-01' THEN 'Hủy trước khi quầy bắt đầu pha chế; món đã pha chế không được hoàn tiền trong mô phỏng.'
        WHEN 'SRV-BF-01' THEN 'Suất ăn đã nằm trong quyền lợi mô phỏng của hải trình; điều chỉnh theo chính sách gói, không quy đổi tiền mặt.'
        WHEN 'SRV-DN-01' THEN 'Có thể hủy trước giờ phục vụ đã xác nhận; yêu cầu sau thời điểm đó cần nhân viên xử lý theo tình trạng thực tế.'
        WHEN 'SRV-FIT-01' THEN 'Quyền sử dụng miễn phí không hoàn tiền; tuân thủ giờ mở cửa và hướng dẫn an toàn.'
        WHEN 'SRV-LU-01' THEN 'Suất ăn đã nằm trong quyền lợi mô phỏng của hải trình; điều chỉnh theo chính sách gói, không quy đổi tiền mặt.'
    END,
    updated_at=now()
FROM public."ServiceCategory" category
WHERE (s.service_code,s.service_type,category.category_code) IN (
    ('SRV-BAR-01','BEVERAGE','BEVERAGE'),
    ('SRV-BF-01','DINING','DINING'),
    ('SRV-DN-01','DINING','DINING'),
    ('SRV-FIT-01','WELLNESS','SPA_WELLNESS'),
    ('SRV-LU-01','DINING','DINING'));

INSERT INTO public."CatalogTranslation" (entity_kind,entity_code,locale,display_name,description,updated_at)
VALUES
 ('SERVICE','SRV-BAR-01','vi','Đồ uống theo món tại quầy bar','Giá mô phỏng: 180.000 VND/phần. Môi trường đồ án; không phải giá thương mại.',now()),
 ('SERVICE','SRV-BAR-01','en','Bar drinks by item','Simulation price: VND 180,000 per drink. Academic environment; not a commercial price.',now()),
 ('SERVICE','SRV-BF-01','vi','Suất buffet bữa sáng','Một suất theo quyền lợi hải trình mô phỏng; không bán riêng.',now()),
 ('SERVICE','SRV-BF-01','en','Breakfast buffet meal','One meal under the simulated cruise entitlement; not sold separately.',now()),
 ('SERVICE','SRV-DN-01','vi','Bữa tối nhà hàng chọn món','Giá mô phỏng: 950.000 VND/suất; cần xác nhận giờ phục vụ.',now()),
 ('SERVICE','SRV-DN-01','en','Restaurant dinner meal','Simulation price: VND 950,000 per meal; service time must be confirmed.',now()),
 ('SERVICE','SRV-FIT-01','vi','Quyền sử dụng phòng tập','Quyền sử dụng mô phỏng miễn phí theo giờ mở cửa.',now()),
 ('SERVICE','SRV-FIT-01','en','Fitness room access','Free simulated access during operating hours.',now()),
 ('SERVICE','SRV-LU-01','vi','Suất buffet bữa trưa','Một suất theo quyền lợi hải trình mô phỏng; không bán riêng.',now()),
 ('SERVICE','SRV-LU-01','en','Lunch buffet meal','One meal under the simulated cruise entitlement; not sold separately.',now())
ON CONFLICT (entity_kind,entity_code,locale) DO UPDATE SET
    display_name=excluded.display_name,description=excluded.description,updated_at=now();

-- Complete simulated service policy and service-channel data. Free/included rows remain non-saleable.
UPDATE public."Service" s
SET description=concat_ws(E'\n\n',
        NULLIF(regexp_replace(coalesce(s.description,''),
            '(chưa duyệt mở bán|chưa duyệt|not approved for sale|pending approval)',
            CASE WHEN s.service_type LIKE 'MD-%'
                 THEN 'Mô phỏng được phê duyệt cho môi trường đồ án'
                 ELSE 'Approved simulation data for the academic environment' END,'gi'),''),
        CASE WHEN s.service_type LIKE 'MD-%'
             THEN '[SIMULATION_ONLY] Giá và điều kiện mô phỏng cho đồ án CASMS; không phải báo giá thương mại.'
             ELSE '[SIMULATION_ONLY] Catalog values for the CASMS academic environment; not a verified commercial offer.' END),
    usage_terms=COALESCE(NULLIF(btrim(s.usage_terms),''),
        CASE s.service_type
          WHEN 'MD-DINING' THEN 'Đơn giá theo một suất/người. Xác nhận lựa chọn và thời điểm sử dụng trước khi tiếp nhận yêu cầu.'
          WHEN 'MD-BEVERAGE' THEN 'Đơn giá theo đơn vị ghi trên danh mục; xác nhận món và số lượng trước khi phục vụ.'
          WHEN 'MD-CONNECTIVITY' THEN 'Kích hoạt theo thời hạn hoặc thiết bị ghi trong quyền lợi; cấu hình được xác nhận trước khi sử dụng.'
          WHEN 'MD-ENTERTAINMENT' THEN 'Tham gia theo sức chứa và thời gian chương trình; tuân thủ hướng dẫn của nhân viên.'
          WHEN 'MD-FAMILY' THEN 'Tham gia theo điều kiện và sức chứa của hoạt động; trẻ em cần người giám hộ theo quy định khu vực.'
          WHEN 'MD-GUEST' THEN 'Dịch vụ hỗ trợ theo yêu cầu và tình trạng phục vụ; không quy đổi thành tiền mặt.'
          WHEN 'MD-HOUSEKEEPING' THEN 'Đơn vị tính theo danh mục; thời điểm thực hiện cần được xác nhận với bộ phận phụ trách.'
          WHEN 'MD-PHOTO' THEN 'Gói ảnh hoặc buổi chụp theo đơn vị ghi trong danh mục; thời gian bàn giao được xác nhận khi đặt.'
          WHEN 'MD-RETAIL' THEN 'Giá theo một sản phẩm/đơn vị; xác nhận tồn kho và thông tin hàng hóa trước khi thanh toán.'
          WHEN 'MD-WELLNESS' THEN 'Dịch vụ theo buổi; xác nhận lịch, tình trạng sức khỏe liên quan và khả năng phục vụ trước khi dùng.'
          ELSE 'Sử dụng theo đơn vị ghi trên danh mục; điều kiện thực hiện cần được xác nhận trước khi tiếp nhận yêu cầu.'
        END || ' Dữ liệu mô phỏng, không đại diện cho cam kết thương mại.'),
    cancellation_terms=COALESCE(NULLIF(btrim(s.cancellation_terms),''),
        CASE s.service_type
          WHEN 'MD-DINING' THEN 'Có thể hủy trước thời điểm phục vụ đã xác nhận; yêu cầu muộn được xử lý theo tình trạng thực tế.'
          WHEN 'MD-BEVERAGE' THEN 'Có thể hủy trước khi chế biến; món đã chế biến không được hoàn trong mô phỏng.'
          WHEN 'MD-CONNECTIVITY' THEN 'Hủy trước khi kích hoạt; sau kích hoạt xử lý theo thời hạn sử dụng đã cấp.'
          WHEN 'MD-ENTERTAINMENT' THEN 'Hủy trước giờ chương trình; việc hoàn/đổi phụ thuộc quyền lợi mô phỏng của gói.'
          WHEN 'MD-FAMILY' THEN 'Hủy trước giờ tham gia; hoạt động có thể dừng khi điều kiện an toàn không bảo đảm.'
          WHEN 'MD-GUEST' THEN 'Yêu cầu miễn phí không hoàn tiền; bộ phận phụ trách xác nhận khả năng tiếp nhận.'
          WHEN 'MD-HOUSEKEEPING' THEN 'Hủy hoặc đổi thời gian trước khi nhân viên bắt đầu thực hiện.'
          WHEN 'MD-PHOTO' THEN 'Có thể đổi lịch trước giờ chụp; sản phẩm đã bàn giao không được hoàn trong mô phỏng.'
          WHEN 'MD-RETAIL' THEN 'Đổi/trả theo tình trạng hàng và chính sách mô phỏng; hàng đã sử dụng không đủ điều kiện đổi.'
          WHEN 'MD-WELLNESS' THEN 'Có thể đổi/hủy trước giờ hẹn; yêu cầu muộn được xử lý theo tình trạng nhân sự và khu vực.'
          ELSE 'Yêu cầu hủy được tiếp nhận trước khi thực hiện; sau khi bắt đầu cần nhân viên xử lý.'
        END || ' Điều kiện này là mô phỏng nội bộ.'),
    can_sell_independently=COALESCE(s.price,0)>0,
    can_buy_onboard=COALESCE(s.price,0)>0,
    can_buy_pre_cruise=COALESCE(s.price,0)>0
        AND s.service_type NOT IN ('MD-BEVERAGE','MD-RETAIL','MD-HOUSEKEEPING'),
    updated_at=now()
WHERE s.status='ACTIVE'
  AND (s.service_code LIKE 'MD-SVC-%' OR s.service_code LIKE 'OP-SVC-%');

UPDATE public."CatalogTranslation" t
SET description=concat_ws(E'\n\n',
        NULLIF(regexp_replace(coalesce(t.description,''),
            '(chưa duyệt mở bán|chưa duyệt|not approved for sale|pending approval)',
            CASE WHEN t.locale='vi'
                 THEN 'Mô phỏng được phê duyệt cho môi trường đồ án'
                 ELSE 'Approved simulation data for the academic environment' END,'gi'),''),
        CASE WHEN t.locale='vi'
             THEN 'Dữ liệu mô phỏng cho đồ án CASMS; không phải chào bán thương mại.'
             ELSE 'Simulation data for the CASMS academic environment; not a commercial offer.' END),
    updated_at=now()
FROM public."Service" s
WHERE t.entity_kind='SERVICE' AND t.entity_code=s.service_code
  AND (s.service_code LIKE 'MD-SVC-%' OR s.service_code LIKE 'OP-SVC-%')
  AND coalesce(t.description,'') NOT ILIKE '%not a commercial offer%'
  AND coalesce(t.description,'') NOT ILIKE '%không phải chào bán thương mại%';

-- Resource policies allow reading all active catalog services. Sale and staff operations are
-- granted only when the service's own price, sale channels and staffing requirements allow them.
INSERT INTO public."ServiceOperationPolicy" (service_id,permissions)
SELECT s.service_id,
       ARRAY['SERVICE_READ']::text[]
       || CASE WHEN s.requires_staff
          THEN ARRAY['SERVICE_REQUEST_READ','SERVICE_REQUEST_ASSIGN','SERVICE_REQUEST_EXECUTE']::text[]
          ELSE ARRAY[]::text[] END
       || CASE WHEN s.price>0 AND (s.can_sell_independently OR s.can_buy_onboard OR s.can_buy_pre_cruise)
          THEN ARRAY['SERVICE_SALE']::text[] ELSE ARRAY[]::text[] END
FROM public."Service" s
WHERE s.status='ACTIVE'
ON CONFLICT (service_id) DO NOTHING;

-- Catalog activity definitions remain untimed PLANNED records; only stale USD sample sessions above
-- are deleted. Resource read is allowed, while operational sessions and assignments remain separate.
UPDATE public."OnboardActivity" a
SET description=concat_ws(E'\n\n',
        NULLIF(regexp_replace(coalesce(a.description,''),
            '(chưa duyệt mở bán|chưa duyệt|not approved for sale|pending approval)',
            'Mô phỏng được phê duyệt cho môi trường đồ án','gi'),''),
        'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; lịch cụ thể được tạo theo chuyến.'),
    updated_at=now()
WHERE a.catalog_entry AND a.status='PLANNED';

UPDATE public."OnboardActivityScheduleTemplate" template
SET data_origin='SIMULATION_APPROVED'
FROM public."OnboardActivity" activity
WHERE activity.onboard_activity_id=template.onboard_activity_id
  AND activity.catalog_entry AND activity.status='PLANNED';

UPDATE public."CatalogTranslation" t
SET description=concat_ws(E'\n\n',NULLIF(t.description,''),
    CASE WHEN t.locale='vi'
         THEN 'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; thời gian được lập theo từng chuyến.'
         ELSE 'Simulated activity catalog for CASMS; schedules are created per cruise.' END),
    updated_at=now()
FROM public."OnboardActivity" activity
WHERE t.entity_kind='ACTIVITY' AND t.entity_code=activity.activity_code
  AND activity.catalog_entry AND activity.status='PLANNED'
  AND coalesce(t.description,'') NOT ILIKE '%schedules are created per cruise%'
  AND coalesce(t.description,'') NOT ILIKE '%thời gian được lập theo từng chuyến%';

INSERT INTO public."ActivityOperationPolicy" (activity_id,permissions)
SELECT a.onboard_activity_id,ARRAY['ACTIVITY_READ']::text[]
FROM public."OnboardActivity" a
WHERE a.catalog_entry AND a.status='PLANNED'
ON CONFLICT (activity_id) DO NOTHING;
