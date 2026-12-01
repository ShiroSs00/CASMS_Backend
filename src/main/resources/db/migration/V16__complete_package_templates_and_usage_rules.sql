-- Complete the approved simulation package catalog without touching purchased snapshots.
-- Every quota below is scoped to the purchased package. Service overage is blocked in the
-- package workflow and must use the separate standard POS/catalog sale path. Activities with
-- a positive VND price may charge only the excess quantity through the existing folio workflow.

ALTER TABLE public."TourPackageService"
    ADD COLUMN usage_period varchar(20) NOT NULL DEFAULT 'PER_PACKAGE',
    ADD COLUMN overage_policy varchar(30) NOT NULL DEFAULT 'BLOCK';
ALTER TABLE public."TourPackageService"
    ADD CONSTRAINT tour_package_service_usage_period_check
        CHECK (usage_period IN ('PER_PACKAGE','PER_DAY','PER_CRUISE')),
    ADD CONSTRAINT tour_package_service_overage_check
        CHECK (overage_policy IN ('CHARGE_CATALOG_PRICE','BLOCK'));

ALTER TABLE public."TourPackageActivity"
    ADD COLUMN usage_period varchar(20) NOT NULL DEFAULT 'PER_PACKAGE',
    ADD COLUMN overage_policy varchar(30) NOT NULL DEFAULT 'BLOCK';
ALTER TABLE public."TourPackageActivity"
    ADD CONSTRAINT tour_package_activity_usage_period_check
        CHECK (usage_period IN ('PER_PACKAGE','PER_DAY','PER_CRUISE')),
    ADD CONSTRAINT tour_package_activity_overage_check
        CHECK (overage_policy IN ('CHARGE_CATALOG_PRICE','BLOCK'));

ALTER TABLE public."TourPackageExcursion"
    ADD COLUMN usage_period varchar(20) NOT NULL DEFAULT 'PER_PACKAGE',
    ADD COLUMN overage_policy varchar(30) NOT NULL DEFAULT 'BLOCK',
    ADD CONSTRAINT tour_package_excursion_usage_period_check CHECK (usage_period IN ('PER_PACKAGE','PER_DAY','PER_CRUISE')),
    ADD CONSTRAINT tour_package_excursion_overage_check CHECK (overage_policy IN ('CHARGE_CATALOG_PRICE','BLOCK'));

UPDATE public."TourPackageService" m
SET usage_period='PER_PACKAGE',
    overage_policy='BLOCK';

UPDATE public."TourPackageActivity" m
SET usage_period='PER_PACKAGE',
    overage_policy=CASE WHEN a.price > 0 AND a.currency_code='VND'
                        THEN 'CHARGE_CATALOG_PRICE' ELSE 'BLOCK' END
FROM public."OnboardActivity" a
WHERE a.onboard_activity_id=m.onboard_activity_id;

WITH package_copy(package_code, vi_description, en_description) AS (
    VALUES
      ('MD-PKG-001','Gói mô phỏng tiện ích cơ bản gồm buffet sáng và một lượt tham gia nhạc acoustic cho mỗi hành khách. Quyền lợi tính theo định mức đã lưu trong gói và có hiệu lực trong chuyến được gán; dịch vụ phát sinh theo giá danh mục nếu được mở bán.','Simulation package with breakfast buffet and one acoustic-music participation per passenger. Benefits use the saved package quotas and apply during the assigned cruise; extra services follow the active catalog price when separately sellable.'),
      ('OP-PKG-001','Gói ẩm thực cơ bản gồm buffet sáng, buffet trưa và bữa tối gọi món. Mỗi suất được tính theo từng hành khách và định mức từng dịch vụ; phần vượt chỉ mua thêm theo giá dịch vụ đang mở bán.','Dining bundle with breakfast buffet, lunch buffet and an à-la-carte dinner. Each meal is scoped to the passenger and the quota for that service; additional meals use the active service price when available.'),
      ('OP-PKG-002','Gói ẩm thực cao cấp kết hợp buffet và bữa tối hải sản theo hạn mức riêng của từng dịch vụ cho mỗi hành khách. Có hiệu lực trong chuyến được gán; suất thêm tuân theo giá và khả năng phục vụ của nhà hàng.','Premium dining combines buffet meals and a seafood dinner with a separate per-service quota for each passenger. Valid for the assigned cruise; extras depend on restaurant capacity and active catalog pricing.'),
      ('OP-PKG-003','Gói trà chiều gồm hai set cho mỗi hành khách trong định mức của gói. Thời gian phục vụ theo lịch nhà hàng; set dùng thêm áp dụng giá danh mục nếu dịch vụ cho phép bán riêng.','Afternoon-tea package includes two sets per passenger within the package quota. Service time follows the restaurant schedule; additional sets use the catalog price when separately sellable.'),
      ('OP-PKG-004','Gói cà phê và trà gồm ba cốc cà phê và hai cốc trà Việt cho mỗi hành khách theo định mức đã mua. Đồ uống thêm được tính theo giá hiện hành nếu được bán riêng.','Coffee and tea package includes three coffees and two Vietnamese teas per passenger under the purchased quota. Extra drinks are charged at the current catalog price when separately sellable.'),
      ('OP-PKG-005','Gói đồ uống không cồn gồm nước ép, mocktail và nước đóng chai với định mức riêng cho mỗi hành khách trong một gói. Mọi lượt thêm phụ thuộc khả năng bán của quầy và giá danh mục.','Non-alcoholic beverage package includes juice, mocktails and bottled water with a separate per-passenger quota for each item. Extras depend on outlet availability and active catalog pricing.'),
      ('OP-PKG-006','Gói đồ uống gia đình có hạn mức đồ uống theo từng hành khách, gồm nước ép, nước đóng chai và sinh tố. Gói áp dụng cho chuyến được gán; đồ uống ngoài hạn mức tính theo giá đang mở bán.','Family beverage package assigns each passenger a quota for juice, bottled water and smoothies. It applies to the assigned cruise; drinks beyond the allowance use the active catalog price when available.'),
      ('OP-PKG-007','Gói spa thư giãn gồm một lượt massage và một lượt xông hơi cho mỗi hành khách. Lượt cần đặt theo lịch và sức chứa; dịch vụ vượt định mức chỉ thực hiện theo giá và chỗ trống thực tế.','Relaxation spa package includes one massage and one sauna session per passenger. Sessions require an available schedule and capacity; additional sessions follow actual availability and catalog pricing.'),
      ('OP-PKG-008','Gói spa cao cấp gồm hai lượt massage và một lượt chăm sóc da mặt cho mỗi hành khách theo định mức gói. Cần đặt lịch; lượt bổ sung được bán riêng khi còn sức chứa.','Premium spa package includes two massages and one facial per passenger under the package quotas. Appointments are required; extra sessions may be purchased separately when capacity allows.'),
      ('OP-PKG-009','Gói chăm sóc móng gồm một lượt chăm sóc tay và một lượt chăm sóc chân cho mỗi hành khách. Lịch hẹn phụ thuộc chỗ trống; phần vượt hạn mức áp dụng giá dịch vụ đang mở bán.','Nail-care package includes one manicure and one pedicure per passenger. Appointments depend on availability; additional sessions use the active service price when separately sellable.'),
      ('OP-PKG-010','Gói thể hình gồm một buổi huấn luyện cá nhân và hai lượt lớp thể hình nhóm cho mỗi hành khách. Hoạt động cần lịch và sức chứa phù hợp; phần bổ sung đặt hoặc mua theo catalog.','Fitness package includes one personal training session and two group-class participations per passenger. Scheduling and capacity apply; extra participation follows the activity or service catalog.'),
      ('OP-PKG-011','Gói Wi-Fi tiêu chuẩn cung cấp ba ngày truy cập cho mỗi hành khách. Định mức là ba đơn vị DAY cho một gói; thời hạn sử dụng gắn với chuyến được gán và không tự gia hạn.','Standard Wi-Fi package provides three access days per passenger. The allowance is three DAY units per package, valid during the assigned cruise and not automatically renewed.'),
      ('OP-PKG-012','Gói Wi-Fi cao cấp cung cấp ba ngày truy cập cho mỗi hành khách theo đơn vị DAY. Dùng thêm cần mua gói hoặc dịch vụ đang mở bán; quyền truy cập gắn với chuyến được gán.','Premium Wi-Fi package provides three access days per passenger, measured in DAY units. Extra access requires an available catalog purchase; access is tied to the assigned cruise.'),
      ('OP-PKG-013','Gói giặt ủi nhẹ gồm tối đa bốn món giặt và hai món ủi cho mỗi hành khách. Nhận trả theo quy trình giặt ủi trên tàu; số món vượt định mức tính theo giá hiện hành nếu có bán riêng.','Light laundry package covers up to four laundry items and two ironing items per passenger. Shipboard laundry turnaround applies; extra items use the active catalog price when available.'),
      ('OP-PKG-014','Gói giặt ủi gia đình cấp định mức riêng cho mỗi hành khách gồm tám món giặt và năm món ủi. Khối lượng được tính bằng ITEM theo từng dịch vụ và chuyến; món thêm phụ thuộc năng lực phục vụ.','Family laundry package grants each passenger eight laundry items and five ironing items. Quotas are measured in ITEM units per service and cruise; extras depend on operational capacity.'),
      ('OP-PKG-015','Gói trẻ em sáng tạo gồm một lượt câu lạc bộ trẻ em, một lượt gấp giấy và một lượt vẽ tranh cho mỗi hành khách đủ điều kiện. Hoạt động cần đăng ký và tuân thủ độ tuổi, lịch, sức chứa.','Children’s creativity package includes one kids-club session, one origami session and one painting session per eligible passenger. Registration, age rules, schedule and capacity apply.'),
      ('OP-PKG-016','Gói gia đình vui chơi gồm hai lượt câu lạc bộ trẻ em, một workshop gia đình và hai lượt trò chơi gia đình cho mỗi hành khách theo mapping. Hoạt động cần đăng ký trước và còn sức chứa.','Family fun package includes two kids-club sessions, one family workshop and two family-game participations per passenger under the mappings. Advance registration and capacity apply.'),
      ('OP-PKG-017','Gói ảnh chân dung gồm một lượt chụp và hai bản in cho mỗi hành khách. Lịch chụp và thời gian giao ảnh theo quy trình studio; bản in thêm tính theo giá danh mục nếu được bán.','Portrait package includes one photo session and two printed keepsakes per passenger. Studio scheduling and delivery times apply; extra prints use the catalog price when available.'),
      ('OP-PKG-018','Gói ảnh gia đình gồm một lượt chụp gia đình và ba bản in cho mỗi hành khách trong gói. Cần đặt lịch studio; ảnh hoặc bản in vượt định mức chỉ bán khi còn khả năng phục vụ.','Family photography includes one family session and three prints per passenger under the package quota. Studio booking is required; additional photos or prints depend on capacity and catalog availability.'),
      ('OP-PKG-019','Gói khám phá văn hóa gồm một lượt biểu diễn nhạc dân tộc, đố vui văn hóa và workshop nấu món Việt cho mỗi hành khách. Cần đăng ký theo lịch hoạt động và giới hạn sức chứa.','Culture discovery package includes one traditional-music event, one Vietnamese-culture quiz and one Vietnamese-cooking workshop per passenger. Activity schedule, registration and capacity apply.'),
      ('OP-PKG-020','Gói sức khỏe và thư giãn gồm một lượt massage, một lượt xông hơi, hai lượt yoga và hai lượt thiền cho mỗi hành khách. Dịch vụ spa cần đặt lịch; hoạt động cần đăng ký và còn chỗ.','Wellness package includes one massage, one sauna session, two yoga sessions and two meditation sessions per passenger. Spa bookings and activity registration are subject to schedules and capacity.'),
      ('OP-PKG-021','Gói giải trí trên tàu gồm một workshop pha mocktail, hai lượt xem phim và một lượt lớp nhảy salsa cho mỗi hành khách. Các lượt hoạt động cần đăng ký theo lịch và sức chứa.','Onboard entertainment package includes one mocktail workshop, two movie participations and one salsa class per passenger. Activity schedule, registration and capacity apply.'),
      ('OP-PKG-022','Gói tiện ích cao cấp kết hợp buffet sáng, buffet trưa, một lượt massage và ba ngày Wi-Fi cho mỗi hành khách. Hạn mức theo từng dịch vụ; dịch vụ cần đặt lịch tuân theo sức chứa.','Premium essentials bundle combines breakfast, lunch, one massage and three Wi-Fi days per passenger. Quotas are maintained per service; scheduled services depend on available capacity.'),
      ('OP-PKG-023','Gói trọn trải nghiệm kết hợp bữa ăn, mocktail, massage, Wi-Fi, workshop nấu món Việt và gala chào mừng theo hạn mức mapping cho mỗi hành khách. Các hoạt động và dịch vụ có lịch cần đặt hoặc đăng ký.','Complete experience combines meals, mocktails, massage, Wi-Fi, a Vietnamese-cooking workshop and welcome gala under the mapped per-passenger quotas. Scheduled services and activities require booking or registration.'),
      ('OP-PKG-024','Gói hỗ trợ hành khách gồm một lượt hỗ trợ hành lý, lễ tân và thông tin điểm đến cho mỗi hành khách. Yêu cầu thực hiện theo thời gian phục vụ trên tàu; quyền lợi không chuyển nhượng và không quy đổi tiền mặt.','Guest assistance package includes one baggage-assistance, reception and destination-information visit per passenger. Requests follow shipboard service hours; benefits are non-transferable and not redeemable for cash.')
), localized AS (
    SELECT package_code, 'vi'::varchar AS locale, vi_description AS description FROM package_copy
    UNION ALL
    SELECT package_code, 'en'::varchar AS locale, en_description AS description FROM package_copy
)
INSERT INTO public."CatalogTranslation"(entity_kind,entity_code,locale,display_name,description,updated_at)
SELECT 'PACKAGE',p.package_code,l.locale,
       CASE WHEN l.locale='vi' THEN tp.package_name ELSE COALESCE(existing_en.display_name,tp.package_name) END,
       l.description,now()
FROM localized l
JOIN package_copy p USING(package_code)
JOIN public."TourPackage" tp USING(package_code)
LEFT JOIN public."CatalogTranslation" existing_en
  ON existing_en.entity_kind='PACKAGE' AND existing_en.entity_code=p.package_code AND existing_en.locale='en'
ON CONFLICT(entity_kind,entity_code,locale)
DO UPDATE SET description=EXCLUDED.description, updated_at=EXCLUDED.updated_at;

UPDATE public."TourPackage" p
SET description=t.description, updated_at=now()
FROM public."CatalogTranslation" t
WHERE t.entity_kind='PACKAGE' AND t.entity_code=p.package_code AND t.locale='vi'
  AND p.package_code IN ('MD-PKG-001','OP-PKG-001','OP-PKG-002','OP-PKG-003','OP-PKG-004',
    'OP-PKG-005','OP-PKG-006','OP-PKG-007','OP-PKG-008','OP-PKG-009','OP-PKG-010','OP-PKG-011',
    'OP-PKG-012','OP-PKG-013','OP-PKG-014','OP-PKG-015','OP-PKG-016','OP-PKG-017','OP-PKG-018',
    'OP-PKG-019','OP-PKG-020','OP-PKG-021','OP-PKG-022','OP-PKG-023','OP-PKG-024');

UPDATE public."CatalogTranslation" t
SET description=CASE WHEN t.locale='vi' THEN format(
        '%s là hoạt động trên tàu; thời lượng đề xuất %s phút, sức chứa tối đa %s khách và cần %s nhân sự mỗi phiên. Hành khách đăng ký theo phiên cụ thể của chuyến; thời gian và địa điểm theo lịch chuyến đã mở. Phí (nếu có) áp dụng theo giá danh mục bằng %s.',
        t.display_name,substring(a.description FROM 'Thời lượng đề xuất: ([0-9]+) phút'),a.capacity,a.required_staff_count,a.currency_code)
    ELSE format(
        '%s is an onboard activity with a suggested duration of %s minutes, a maximum capacity of %s guests and %s required staff per session. Passengers register for a scheduled cruise occurrence; its published time and venue apply. Any fee follows the current catalog price in %s.',
        t.display_name,substring(a.description FROM 'Thời lượng đề xuất: ([0-9]+) phút'),a.capacity,a.required_staff_count,a.currency_code)
    END,
    updated_at=now()
FROM public."OnboardActivity" a
WHERE t.entity_kind='ACTIVITY' AND t.locale IN ('vi','en')
  AND a.activity_code=t.entity_code AND a.catalog_entry=true;

-- The category projection is only a summary; item-level units and quotas remain authoritative
-- on TourPackageService to avoid combining unlike units into a misleading allowance.
INSERT INTO public."PackageEntitlement"(
    package_entitlement_id,tour_package_id,service_category_id,benefit_type,
    quantity_limit,unit_code,owner_scope,created_at)
SELECT gen_random_uuid(),m.tour_package_id,s.service_category_id,
       CASE WHEN bool_and(m.benefit_type='INCLUDED') THEN 'INCLUDED' ELSE 'LIMITED' END,
       CASE WHEN count(DISTINCT m.unit_code)=1 AND count(m.quantity_limit)=count(*)
            THEN sum(m.quantity_limit)::integer ELSE NULL END,
       CASE WHEN count(DISTINCT m.unit_code)=1 THEN max(m.unit_code) ELSE NULL END,
       CASE WHEN count(DISTINCT m.owner_scope)=1 THEN max(m.owner_scope) ELSE 'PASSENGER' END,
       now()
FROM public."TourPackageService" m
JOIN public."Service" s USING(service_id)
WHERE s.service_category_id IS NOT NULL
GROUP BY m.tour_package_id,s.service_category_id
ON CONFLICT (tour_package_id,service_category_id) DO NOTHING;

-- Match the application activation gate: generic packages with components and only available
-- services/activities/excursions may be offered; voyage-owned templates and assigned records stay untouched.
UPDATE public."TourPackage" p
SET status='ACTIVE', updated_at=now()
WHERE p.status='DRAFT'
  AND p.owner_cruise_id IS NULL
  AND p.currency_code='VND'
  AND p.price >= 0
  AND (EXISTS (SELECT 1 FROM public."TourPackageService" x WHERE x.tour_package_id=p.tour_package_id)
    OR EXISTS (SELECT 1 FROM public."TourPackageActivity" x WHERE x.tour_package_id=p.tour_package_id)
    OR EXISTS (SELECT 1 FROM public."TourPackageExcursion" x WHERE x.tour_package_id=p.tour_package_id))
  AND NOT EXISTS (SELECT 1 FROM public."TourPackageService" x JOIN public."Service" s USING(service_id)
                  WHERE x.tour_package_id=p.tour_package_id AND s.status<>'ACTIVE')
  AND NOT EXISTS (SELECT 1 FROM public."TourPackageActivity" x JOIN public."OnboardActivity" a USING(onboard_activity_id)
                  WHERE x.tour_package_id=p.tour_package_id AND a.status NOT IN ('PLANNED','OPEN'))
  AND NOT EXISTS (SELECT 1 FROM public."TourPackageExcursion" x JOIN public."ShoreExcursion" e USING(shore_excursion_id)
                  WHERE x.tour_package_id=p.tour_package_id AND e.status NOT IN ('PLANNED','OPEN'))
  AND NOT EXISTS (SELECT 1 FROM public."BookingPassengerPackage" a WHERE a.tour_package_id=p.tour_package_id)
  AND EXISTS (SELECT 1 FROM public."CatalogTranslation" t WHERE t.entity_kind='PACKAGE'
              AND t.entity_code=p.package_code AND t.locale='vi'
              AND t.description IS NOT NULL AND length(trim(t.description))>=100)
  AND EXISTS (SELECT 1 FROM public."CatalogTranslation" t WHERE t.entity_kind='PACKAGE'
              AND t.entity_code=p.package_code AND t.locale='en'
              AND t.description IS NOT NULL AND length(trim(t.description))>=100);

DO $$
BEGIN
    IF (SELECT count(*) FROM public."CatalogTranslation"
        WHERE entity_kind='PACKAGE' AND locale IN ('vi','en')
          AND description IS NOT NULL AND length(trim(description))>=100) < 50 THEN
        RAISE EXCEPTION 'Phase 2 package translations are incomplete';
    END IF;
    IF EXISTS (SELECT 1 FROM public."TourPackage" p
               WHERE p.package_code IN ('MD-PKG-001','OP-PKG-001','OP-PKG-002','OP-PKG-003','OP-PKG-004',
                 'OP-PKG-005','OP-PKG-006','OP-PKG-007','OP-PKG-008','OP-PKG-009','OP-PKG-010','OP-PKG-011',
                 'OP-PKG-012','OP-PKG-013','OP-PKG-014','OP-PKG-015','OP-PKG-016','OP-PKG-017','OP-PKG-018',
                 'OP-PKG-019','OP-PKG-020','OP-PKG-021','OP-PKG-022','OP-PKG-023','OP-PKG-024')
                 AND (p.description IS NULL OR NOT EXISTS (SELECT 1 FROM public."CatalogTranslation" t
                      WHERE t.entity_kind='PACKAGE' AND t.entity_code=p.package_code AND t.locale='vi'
                        AND t.description IS NOT NULL AND length(trim(t.description))>=100)
                   OR NOT EXISTS (SELECT 1 FROM public."CatalogTranslation" t
                      WHERE t.entity_kind='PACKAGE' AND t.entity_code=p.package_code AND t.locale='en'
                        AND t.description IS NOT NULL AND length(trim(t.description))>=100))) THEN
        RAISE EXCEPTION 'A required package is missing its bilingual description';
    END IF;
    IF EXISTS (SELECT 1 FROM public."CatalogTranslation"
               WHERE entity_kind='ACTIVITY'
                 AND (display_name ILIKE '%placeholder%' OR description ILIKE '%placeholder%'
                   OR description ILIKE 'Simulated activity catalog for CASMS%')) THEN
        RAISE EXCEPTION 'Activity catalog still contains placeholder content';
    END IF;
END $$;
