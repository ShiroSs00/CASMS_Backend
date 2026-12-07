-- CASMS PRODUCTION MASTER DATA COMPLETION — 2026-12-07
-- Source schema: CASMS_Backend main 0b2117ce1490eff8002acc061e9b3c386382e452
-- Requires consolidated V54 or legacy V204 applied. This is an additive migration,
-- not a database dump. Flyway owns transaction. For manual QA only:
-- psql -X -v ON_ERROR_STOP=1 --single-transaction -f CASMS_Production_Master_Data_V55.sql
-- Never run on an empty DB. Never run previous migration scripts manually.
-- Seed labels: public identity != verified supplier; price/crew size != signed offer.
-- Only safe, unreferenced DEMO master rows are removed. No account/ship/trip/booking/payment created.
SET LOCAL lock_timeout='10s';
SET LOCAL statement_timeout='15min';
DO $$ DECLARE t text; BEGIN
 FOREACH t IN ARRAY ARRAY['Service','ServiceCategory','Product','OnboardActivity','ShoreExcursion','Port','Destination','PortDestinationAccess','Supplier','SupplierCapability','SupplierContractOffering','SupplierWorkforceMember','CruiseSupplyAssignment','CruiseSupplierWorkforceMember','EconomicsReferenceRate','CatalogSupply','ProgramRiskReference','InsuranceReferencePlan','TaxRateCatalog','CabinNightlyBaseRate','RegulationDocumentVersion','Ship','ShipType','CatalogTranslation','ShoreExcursionScheduleTemplate','OnboardActivityScheduleTemplate','PortPassengerFeeCatalog','PosSale'] LOOP
  IF to_regclass(format('public.%I',t)) IS NULL THEN RAISE EXCEPTION 'Missing prerequisite CASMS table: %', t; END IF;
 END LOOP;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='OnboardActivity' AND column_name='internal_guidance_allowed') OR NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='CruiseEconomicsAssumption' AND column_name='forecast_rooms_by_type') THEN RAISE EXCEPTION 'Apply V54/V204 schema first'; END IF;
END $$;

-- Persistent provenance for this import (not a parallel catalogue). No secrets or PII.
CREATE TABLE IF NOT EXISTS public."MasterDataSourceEvidence" (
 entity_kind varchar(40) NOT NULL, entity_code varchar(120) NOT NULL,
 source_kind varchar(30) NOT NULL CHECK(source_kind IN ('PUBLIC_IDENTITY','REPO_REFERENCE','ESTIMATE','REQUIRES_VERIFICATION')),
 source_ref text NOT NULL, assumption text NOT NULL, captured_on date NOT NULL DEFAULT DATE '2026-12-07',
 PRIMARY KEY(entity_kind,entity_code,source_kind)
);

-- 1. Canonical service records: restore missing codes as INACTIVE, not commercially approved.
CREATE TEMP TABLE seed_service(code text PRIMARY KEY,vi text,en text,category text,price numeric,unit text,duration int,description_vi text,description_en text) ON COMMIT DROP;
INSERT INTO seed_service VALUES
('MD-SVC-001', 'Buffet sáng', 'Breakfast buffet', 'MD-DINING', 180000, 'MEAL', NULL, 'Buffet sáng – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Breakfast buffet – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-002', 'Buffet trưa', 'Lunch buffet', 'MD-DINING', 250000, 'MEAL', NULL, 'Buffet trưa – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Lunch buffet – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-003', 'Bữa tối gọi món', 'À la carte dinner', 'MD-DINING', 350000, 'MEAL', NULL, 'Bữa tối gọi món – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'À la carte dinner – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-004', 'Thực đơn chay', 'Vegetarian meal', 'MD-DINING', 180000, 'MEAL', NULL, 'Thực đơn chay – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Vegetarian meal – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-005', 'Bữa sáng tại phòng', 'In-room breakfast', 'MD-DINING', 220000, 'MEAL', NULL, 'Bữa sáng tại phòng – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'In-room breakfast – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-006', 'Cà phê', 'Coffee', 'MD-BEVERAGE', 55000, 'CUP', NULL, 'Cà phê – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Coffee – served per beverage unit; ingredient information is available at the counter.'),
('MD-SVC-007', 'Trà Việt', 'Vietnamese tea', 'MD-BEVERAGE', 45000, 'CUP', NULL, 'Trà Việt – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Vietnamese tea – served per beverage unit; ingredient information is available at the counter.'),
('MD-SVC-008', 'Nước ép trái cây', 'Fruit juice', 'MD-BEVERAGE', 70000, 'GLASS', NULL, 'Nước ép trái cây – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Fruit juice – served per beverage unit; ingredient information is available at the counter.'),
('MD-SVC-009', 'Mocktail', 'Mocktail', 'MD-BEVERAGE', 90000, 'GLASS', NULL, 'Mocktail – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Mocktail – served per beverage unit; ingredient information is available at the counter.'),
('MD-SVC-010', 'Nước uống đóng chai', 'Bottled water', 'MD-BEVERAGE', 25000, 'BOTTLE', NULL, 'Nước uống đóng chai – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Bottled water – served per beverage unit; ingredient information is available at the counter.'),
('MD-SVC-011', 'Dọn phòng hằng ngày', 'Daily housekeeping', 'MD-HOUSEKEEPING', 0, 'VISIT', NULL, 'Dọn phòng hằng ngày – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.', 'Daily housekeeping – provided under the housekeeping schedule and published collection and delivery rules.'),
('MD-SVC-012', 'Thay khăn', 'Towel replacement', 'MD-HOUSEKEEPING', 0, 'VISIT', NULL, 'Thay khăn – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.', 'Towel replacement – provided under the housekeeping schedule and published collection and delivery rules.'),
('MD-SVC-013', 'Giặt ủi', 'Laundry', 'MD-HOUSEKEEPING', 70000, 'ITEM', NULL, 'Giặt ủi – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.', 'Laundry – provided under the housekeeping schedule and published collection and delivery rules.'),
('MD-SVC-014', 'Ủi quần áo', 'Ironing', 'MD-HOUSEKEEPING', 45000, 'ITEM', NULL, 'Ủi quần áo – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.', 'Ironing – provided under the housekeeping schedule and published collection and delivery rules.'),
('MD-SVC-015', 'Massage thư giãn', 'Relaxation massage', 'MD-WELLNESS', 650000, 'SESSION', 60, 'Massage thư giãn – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Relaxation massage – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('MD-SVC-016', 'Chăm sóc da mặt', 'Facial treatment', 'MD-WELLNESS', 550000, 'SESSION', 60, 'Chăm sóc da mặt – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Facial treatment – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('MD-SVC-017', 'Xông hơi', 'Sauna', 'MD-WELLNESS', 180000, 'SESSION', 60, 'Xông hơi – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Sauna – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('MD-SVC-018', 'Huấn luyện thể hình', 'Fitness coaching', 'MD-WELLNESS', 350000, 'SESSION', 60, 'Huấn luyện thể hình – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Fitness coaching – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('MD-SVC-019', 'Wi-Fi tiêu chuẩn', 'Standard Wi-Fi', 'MD-CONNECTIVITY', 150000, 'DAY', NULL, 'Wi-Fi tiêu chuẩn – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.', 'Standard Wi-Fi – provided by the selected access plan or usage unit, subject to onboard connectivity.'),
('MD-SVC-020', 'Hỗ trợ kết nối thiết bị', 'Device connection assistance', 'MD-CONNECTIVITY', 0, 'VISIT', NULL, 'Hỗ trợ kết nối thiết bị – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.', 'Device connection assistance – provided by the selected access plan or usage unit, subject to onboard connectivity.'),
('MD-SVC-021', 'Hỗ trợ hành lý', 'Luggage assistance', 'MD-GUEST', 0, 'VISIT', NULL, 'Hỗ trợ hành lý – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Luggage assistance – requests are coordinated within the published onboard assistance scope.'),
('MD-SVC-022', 'Hỗ trợ khách cần trợ giúp', 'Guest assistance', 'MD-GUEST', 0, 'VISIT', NULL, 'Hỗ trợ khách cần trợ giúp – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Guest assistance – requests are coordinated within the published onboard assistance scope.'),
('MD-SVC-023', 'Dịch vụ lễ tân', 'Reception service', 'MD-GUEST', 0, 'VISIT', NULL, 'Dịch vụ lễ tân – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Reception service – requests are coordinated within the published onboard assistance scope.'),
('MD-SVC-024', 'Hỗ trợ đặt tour', 'Tour booking assistance', 'MD-GUEST', 0, 'VISIT', NULL, 'Hỗ trợ đặt tour – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Tour booking assistance – requests are coordinated within the published onboard assistance scope.'),
('MD-SVC-025', 'Câu lạc bộ trẻ em', 'Kids club', 'MD-FAMILY', 150000, 'SESSION', 60, 'Câu lạc bộ trẻ em – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.', 'Kids club – subject to confirmed times, age conditions and capacity; children follow supervision instructions.'),
('MD-SVC-026', 'Workshop thủ công', 'Craft workshop', 'MD-FAMILY', 180000, 'SESSION', 60, 'Workshop thủ công – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.', 'Craft workshop – subject to confirmed times, age conditions and capacity; children follow supervision instructions.'),
('MD-SVC-027', 'Chụp ảnh chân dung', 'Portrait photography', 'MD-PHOTO', 350000, 'SESSION', 60, 'Chụp ảnh chân dung – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.', 'Portrait photography – provided by appointment or selected photo quantity, with delivery under the agreed scope.'),
('MD-SVC-028', 'In ảnh lưu niệm', 'Souvenir photo print', 'MD-PHOTO', 80000, 'ITEM', NULL, 'In ảnh lưu niệm – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.', 'Souvenir photo print – provided by appointment or selected photo quantity, with delivery under the agreed scope.'),
('MD-SVC-029', 'Bữa tối gọi món', 'À la carte dinner', 'MD-DINING', 350000, 'MEAL', NULL, 'Bữa tối gọi món – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'À la carte dinner – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-030', 'Bữa ăn chay theo yêu cầu', 'Vegetarian meal on request', 'MD-DINING', 200000, 'MEAL', NULL, 'Bữa ăn chay theo yêu cầu – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Vegetarian meal on request – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-031', 'Bữa ăn theo dị ứng thực phẩm', 'Allergy-aware meal', 'MD-DINING', 200000, 'MEAL', NULL, 'Bữa ăn theo dị ứng thực phẩm – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Allergy-aware meal – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-032', 'Bữa ăn trẻ em', 'Kids meal', 'MD-DINING', 120000, 'MEAL', NULL, 'Bữa ăn trẻ em – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Kids meal – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('MD-SVC-033', 'Hỗ trợ khách hạn chế vận động', 'Accessibility assistance', 'MD-GUEST', 0, 'VISIT', NULL, 'Hỗ trợ khách hạn chế vận động – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Accessibility assistance – requests are coordinated within the published onboard assistance scope.'),
('MD-SVC-034', 'Hỗ trợ thất lạc hành lý', 'Lost luggage assistance', 'MD-GUEST', 0, 'VISIT', NULL, 'Hỗ trợ thất lạc hành lý – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Lost luggage assistance – requests are coordinated within the published onboard assistance scope.'),
('MD-SVC-035', 'Thông tin điểm đến', 'Destination information', 'MD-GUEST', 0, 'VISIT', NULL, 'Thông tin điểm đến – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Destination information – requests are coordinated within the published onboard assistance scope.'),
('OP-SVC-001', 'Bữa tối hải sản', 'Seafood dinner', 'MD-DINING', 490000, 'MEAL', 90, 'Bữa tối hải sản – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Seafood dinner – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('OP-SVC-002', 'Bữa tối món Việt', 'Vietnamese set dinner', 'MD-DINING', 290000, 'MEAL', 75, 'Bữa tối món Việt – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Vietnamese set dinner – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('OP-SVC-003', 'Trà chiều', 'Afternoon tea', 'MD-DINING', 180000, 'SET', 60, 'Trà chiều – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Afternoon tea – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('OP-SVC-004', 'Bữa sáng mang đi', 'Packed breakfast', 'MD-DINING', 100000, 'MEAL', NULL, 'Bữa sáng mang đi – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Packed breakfast – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('OP-SVC-005', 'Suất ăn không gluten theo yêu cầu', 'Gluten-free meal on request', 'MD-DINING', 220000, 'MEAL', NULL, 'Suất ăn không gluten theo yêu cầu – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.', 'Gluten-free meal on request – served according to the published menu and hours; notify staff of dietary needs or allergies.'),
('OP-SVC-006', 'Sinh tố trái cây', 'Fruit smoothie', 'MD-BEVERAGE', 85000, 'GLASS', NULL, 'Sinh tố trái cây – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Fruit smoothie – served per beverage unit; ingredient information is available at the counter.'),
('OP-SVC-007', 'Cà phê pha máy', 'Espresso bar coffee', 'MD-BEVERAGE', 65000, 'CUP', NULL, 'Cà phê pha máy – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Espresso bar coffee – served per beverage unit; ingredient information is available at the counter.'),
('OP-SVC-008', 'Nước dừa tươi', 'Fresh coconut water', 'MD-BEVERAGE', 65000, 'GLASS', NULL, 'Nước dừa tươi – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Fresh coconut water – served per beverage unit; ingredient information is available at the counter.'),
('OP-SVC-009', 'Trà thảo mộc', 'Herbal tea', 'MD-BEVERAGE', 55000, 'CUP', NULL, 'Trà thảo mộc – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Herbal tea – served per beverage unit; ingredient information is available at the counter.'),
('OP-SVC-010', 'Nước khoáng có ga', 'Sparkling water', 'MD-BEVERAGE', 55000, 'BOTTLE', NULL, 'Nước khoáng có ga – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.', 'Sparkling water – served per beverage unit; ingredient information is available at the counter.'),
('OP-SVC-011', 'Giặt nhanh', 'Express laundry', 'MD-HOUSEKEEPING', 110000, 'ITEM', NULL, 'Giặt nhanh – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.', 'Express laundry – provided under the housekeeping schedule and published collection and delivery rules.'),
('OP-SVC-012', 'Giặt khô áo khoác', 'Jacket dry cleaning', 'MD-HOUSEKEEPING', 180000, 'ITEM', NULL, 'Giặt khô áo khoác – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.', 'Jacket dry cleaning – provided under the housekeeping schedule and published collection and delivery rules.'),
('OP-SVC-013', 'Dọn phòng buổi tối', 'Evening turndown', 'MD-HOUSEKEEPING', 0, 'VISIT', NULL, 'Dọn phòng buổi tối – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.', 'Evening turndown – provided under the housekeeping schedule and published collection and delivery rules.'),
('OP-SVC-014', 'Bổ sung vật dụng phòng', 'Cabin amenities refill', 'MD-HOUSEKEEPING', 0, 'VISIT', NULL, 'Bổ sung vật dụng phòng – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.', 'Cabin amenities refill – provided under the housekeeping schedule and published collection and delivery rules.'),
('OP-SVC-015', 'Massage chân', 'Foot massage', 'MD-WELLNESS', 350000, 'SESSION', 30, 'Massage chân – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Foot massage – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('OP-SVC-016', 'Massage đá nóng', 'Hot stone massage', 'MD-WELLNESS', 850000, 'SESSION', 90, 'Massage đá nóng – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Hot stone massage – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('OP-SVC-017', 'Chăm sóc móng tay', 'Manicure', 'MD-WELLNESS', 250000, 'SESSION', 45, 'Chăm sóc móng tay – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Manicure – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('OP-SVC-018', 'Chăm sóc móng chân', 'Pedicure', 'MD-WELLNESS', 300000, 'SESSION', 45, 'Chăm sóc móng chân – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Pedicure – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('OP-SVC-019', 'Lớp thể hình nhóm', 'Group fitness class', 'MD-WELLNESS', 120000, 'SESSION', 45, 'Lớp thể hình nhóm – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.', 'Group fitness class – provided in a designated area; guests should discuss relevant health concerns before using the service.'),
('OP-SVC-020', 'Wi-Fi cao cấp', 'Premium Wi-Fi', 'MD-CONNECTIVITY', 280000, 'DAY', NULL, 'Wi-Fi cao cấp – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.', 'Premium Wi-Fi – provided by the selected access plan or usage unit, subject to onboard connectivity.'),
('OP-SVC-021', 'Wi-Fi theo giờ', 'Hourly Wi-Fi', 'MD-CONNECTIVITY', 65000, 'HOUR', NULL, 'Wi-Fi theo giờ – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.', 'Hourly Wi-Fi – provided by the selected access plan or usage unit, subject to onboard connectivity.'),
('OP-SVC-022', 'Hỗ trợ in tài liệu', 'Document printing', 'MD-CONNECTIVITY', 10000, 'PAGE', NULL, 'Hỗ trợ in tài liệu – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.', 'Document printing – provided by the selected access plan or usage unit, subject to onboard connectivity.'),
('OP-SVC-023', 'Hỗ trợ đặt nhà hàng', 'Restaurant reservation assistance', 'MD-GUEST', 0, 'VISIT', NULL, 'Hỗ trợ đặt nhà hàng – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Restaurant reservation assistance – requests are coordinated within the published onboard assistance scope.'),
('OP-SVC-024', 'Hỗ trợ dịp kỷ niệm', 'Celebration arrangement', 'MD-GUEST', 0, 'VISIT', NULL, 'Hỗ trợ dịp kỷ niệm – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Celebration arrangement – requests are coordinated within the published onboard assistance scope.'),
('OP-SVC-025', 'Giữ hành lý tạm thời', 'Temporary luggage storage', 'MD-GUEST', 0, 'VISIT', NULL, 'Giữ hành lý tạm thời – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Temporary luggage storage – requests are coordinated within the published onboard assistance scope.'),
('OP-SVC-026', 'Hỗ trợ liên hệ bờ', 'Shore contact assistance', 'MD-GUEST', 0, 'VISIT', NULL, 'Hỗ trợ liên hệ bờ – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.', 'Shore contact assistance – requests are coordinated within the published onboard assistance scope.'),
('OP-SVC-027', 'Góc trò chơi trẻ em có giám sát', 'Supervised kids play', 'MD-FAMILY', 160000, 'SESSION', 60, 'Góc trò chơi trẻ em có giám sát – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.', 'Supervised kids play – subject to confirmed times, age conditions and capacity; children follow supervision instructions.'),
('OP-SVC-028', 'Workshop gia đình', 'Family workshop', 'MD-FAMILY', 220000, 'SESSION', 60, 'Workshop gia đình – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.', 'Family workshop – subject to confirmed times, age conditions and capacity; children follow supervision instructions.'),
('OP-SVC-029', 'Bộ trò chơi gia đình', 'Family game kit', 'MD-FAMILY', 100000, 'SET', NULL, 'Bộ trò chơi gia đình – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.', 'Family game kit – subject to confirmed times, age conditions and capacity; children follow supervision instructions.'),
('OP-SVC-030', 'Chụp ảnh gia đình', 'Family photography', 'MD-PHOTO', 550000, 'SESSION', 45, 'Chụp ảnh gia đình – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.', 'Family photography – provided by appointment or selected photo quantity, with delivery under the agreed scope.'),
('OP-SVC-031', 'Ảnh kỹ thuật số', 'Digital photo', 'MD-PHOTO', 120000, 'ITEM', NULL, 'Ảnh kỹ thuật số – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.', 'Digital photo – provided by appointment or selected photo quantity, with delivery under the agreed scope.'),
('OP-SVC-032', 'Album ảnh hành trình', 'Voyage photo album', 'MD-PHOTO', 450000, 'ITEM', NULL, 'Album ảnh hành trình – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.', 'Voyage photo album – provided by appointment or selected photo quantity, with delivery under the agreed scope.'),
('OP-SVC-033', 'Quà lưu niệm', 'Souvenir retail', 'MD-RETAIL', 120000, 'ITEM', NULL, 'Quà lưu niệm – cung cấp theo đơn vị hàng hóa đã công bố; số lượng phụ thuộc tồn kho thực tế.', 'Souvenir retail – provided per published retail unit, subject to actual stock.'),
('OP-SVC-034', 'Bộ đồ dùng du lịch', 'Travel essentials kit', 'MD-RETAIL', 180000, 'SET', NULL, 'Bộ đồ dùng du lịch – cung cấp theo đơn vị hàng hóa đã công bố; số lượng phụ thuộc tồn kho thực tế.', 'Travel essentials kit – provided per published retail unit, subject to actual stock.'),
('OP-SVC-035', 'Phụ kiện đi biển', 'Beach accessories', 'MD-RETAIL', 150000, 'ITEM', NULL, 'Phụ kiện đi biển – cung cấp theo đơn vị hàng hóa đã công bố; số lượng phụ thuộc tồn kho thực tế.', 'Beach accessories – provided per published retail unit, subject to actual stock.'),
('OP-SVC-036', 'Đồ dùng cá nhân', 'Personal care retail', 'MD-RETAIL', 80000, 'ITEM', NULL, 'Đồ dùng cá nhân – cung cấp theo đơn vị hàng hóa đã công bố; số lượng phụ thuộc tồn kho thực tế.', 'Personal care retail – provided per published retail unit, subject to actual stock.'),
('OP-SVC-037', 'Thuê trò chơi bàn', 'Board game rental', 'MD-ENTERTAINMENT', 50000, 'SESSION', 60, 'Thuê trò chơi bàn – sử dụng theo lịch, thời lượng và sức chứa của khu vực phục vụ.', 'Board game rental – available within the scheduled time, duration and venue capacity.'),
('OP-SVC-038', 'Thuê phòng karaoke', 'Karaoke room rental', 'MD-ENTERTAINMENT', 400000, 'HOUR', 60, 'Thuê phòng karaoke – sử dụng theo lịch, thời lượng và sức chứa của khu vực phục vụ.', 'Karaoke room rental – available within the scheduled time, duration and venue capacity.'),
('OP-SVC-039', 'Workshop pha mocktail', 'Mocktail workshop', 'MD-ENTERTAINMENT', 250000, 'SESSION', 60, 'Workshop pha mocktail – sử dụng theo lịch, thời lượng và sức chứa của khu vực phục vụ.', 'Mocktail workshop – available within the scheduled time, duration and venue capacity.'),
('OP-SVC-040', 'Workshop cà phê Việt', 'Vietnamese coffee workshop', 'MD-ENTERTAINMENT', 220000, 'SESSION', 60, 'Workshop cà phê Việt – sử dụng theo lịch, thời lượng và sức chứa của khu vực phục vụ.', 'Vietnamese coffee workshop – available within the scheduled time, duration and venue capacity.');
INSERT INTO public."ServiceCategory"(category_code,category_name) VALUES
('MD-DINING','Nhà hàng'),('MD-BEVERAGE','Đồ uống'),('MD-HOUSEKEEPING','Buồng phòng'),('MD-WELLNESS','Chăm sóc sức khỏe'),('MD-CONNECTIVITY','Kết nối'),('MD-GUEST','Chăm sóc khách hàng'),('MD-FAMILY','Gia đình'),('MD-PHOTO','Nhiếp ảnh'),('MD-RETAIL','Bán lẻ'),('MD-ENTERTAINMENT','Giải trí') ON CONFLICT(category_code) DO NOTHING;
INSERT INTO public."Service"(service_id,service_code,service_name,description,service_type,service_category_id,price,currency_code,unit_code,duration_minutes,default_required_staff,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT md5('CASMS-PRD26-SERVICE:'||v.code)::uuid,v.code,v.vi,v.description_vi,v.category,c.service_category_id,v.price,'VND',v.unit,v.duration,1,'INACTIVE',true,false,false,false,now(),now()
FROM seed_service v JOIN public."ServiceCategory" c ON c.category_code=v.category ON CONFLICT(service_code) DO NOTHING;
-- Do not overwrite valid configured prices or active sales permissions.
UPDATE public."Service" s SET description=CASE WHEN nullif(btrim(s.description),'') IS NULL OR s.description ~* '^(demo|sample|dữ liệu tham khảo|danh mục nghiệp vụ; chưa)' THEN v.description_vi ELSE s.description END,
 price=CASE WHEN s.status='INACTIVE' AND s.price IS NULL AND (s.currency_code IS NULL OR s.currency_code='VND') THEN v.price ELSE s.price END,
 currency_code=CASE WHEN s.status='INACTIVE' AND s.price IS NULL AND s.currency_code IS NULL THEN 'VND' ELSE s.currency_code END,
 unit_code=COALESCE(NULLIF(btrim(s.unit_code),''),v.unit),duration_minutes=COALESCE(s.duration_minutes,v.duration),updated_at=now()
FROM seed_service v WHERE s.service_code=v.code AND (nullif(btrim(s.description),'') IS NULL OR s.description ~* '^(demo|sample|dữ liệu tham khảo|danh mục nghiệp vụ; chưa)' OR nullif(btrim(s.unit_code),'') IS NULL OR (s.duration_minutes IS NULL AND v.duration IS NOT NULL) OR (s.status='INACTIVE' AND s.price IS NULL AND (s.currency_code IS NULL OR s.currency_code='VND')));
INSERT INTO public."CatalogTranslation"(entity_kind,entity_code,locale,display_name,description)
SELECT 'SERVICE',code,'vi',vi,description_vi FROM seed_service UNION ALL SELECT 'SERVICE',code,'en',en,description_en FROM seed_service
ON CONFLICT(entity_kind,entity_code,locale) DO UPDATE SET description=EXCLUDED.description WHERE NULLIF(btrim("CatalogTranslation".description),'') IS NULL OR "CatalogTranslation".description ~* '^(demo|sample|dữ liệu tham khảo)';
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption)
SELECT 'SERVICE',code,'REPO_REFERENCE','CASMS V4 operational_master_data; V23 clean_catalog_display_copy','Giá tham chiếu VND theo đơn vị; chỉ bổ sung giá còn thiếu trên mục INACTIVE, không phải giá đã duyệt.' FROM seed_service ON CONFLICT DO NOTHING;

-- 2. Onboard activities: only catalogue definitions, never occurrences.
CREATE TEMP TABLE seed_activity(code text PRIMARY KEY,vi text,en text,category text,capacity int,price numeric,duration int,guidance boolean,description_vi text) ON COMMIT DROP;
INSERT INTO seed_activity VALUES
('MD-ACT-001', 'Nhạc acoustic', 'Acoustic music', 'ENTERTAINMENT', 80, 0, 60, false, 'Biểu diễn nhạc mộc trực tiếp tại khu vực giải trí, theo lịch chương trình.'),
('MD-ACT-002', 'Biểu diễn nhạc dân tộc', 'Traditional music performance', 'ENTERTAINMENT', 100, 0, 60, false, 'Giới thiệu âm nhạc truyền thống qua tiết mục và nhạc cụ dân tộc.'),
('MD-ACT-003', 'Đố vui văn hóa Việt Nam', 'Vietnamese culture quiz', 'ENTERTAINMENT', 40, 0, 45, true, 'Trả lời câu hỏi tương tác về văn hóa, ẩm thực và phong tục Việt Nam.'),
('MD-ACT-004', 'Chiếu phim', 'Movie screening', 'ENTERTAINMENT', 80, 0, 120, false, 'Thưởng thức phim theo lịch công bố, tuân thủ quy định khu vực chiếu.'),
('MD-ACT-005', 'Workshop nấu món Việt', 'Vietnamese cooking workshop', 'ENTERTAINMENT', 20, 250000, 90, false, 'Thực hành chế biến món Việt với người hướng dẫn; lưu ý nhiệt và dị ứng thực phẩm.'),
('MD-ACT-006', 'Lớp khiêu vũ', 'Dance class', 'ENTERTAINMENT', 30, 120000, 60, false, 'Tập các bước nhảy cơ bản phù hợp khả năng vận động.'),
('MD-ACT-007', 'Yoga bình minh', 'Sunrise yoga', 'SPORTS_WELLNESS', 25, 0, 45, false, 'Tập thở và vận động nhẹ đầu ngày với người hướng dẫn phù hợp.'),
('MD-ACT-008', 'Thiền thư giãn', 'Relaxation meditation', 'SPORTS_WELLNESS', 25, 0, 30, false, 'Thực hành thư giãn trong không gian yên tĩnh.'),
('MD-ACT-009', 'Thể dục buổi sáng', 'Morning exercise', 'SPORTS_WELLNESS', 35, 0, 45, false, 'Khởi động và vận động nhẹ theo điều kiện sức khỏe.'),
('MD-ACT-010', 'Giãn cơ', 'Stretching', 'SPORTS_WELLNESS', 25, 0, 30, false, 'Thực hành động tác giãn cơ trong phạm vi thoải mái.'),
('MD-ACT-011', 'Hướng dẫn sơ cứu cơ bản', 'Basic first-aid orientation', 'SPORTS_WELLNESS', 30, 0, 45, false, 'Giới thiệu cách gọi hỗ trợ và ứng phó ban đầu; không thay thế đào tạo y tế.'),
('MD-ACT-012', 'Gấp giấy', 'Origami', 'FAMILY_KIDS', 20, 80000, 45, false, 'Tạo hình giấy theo mẫu, sử dụng vật liệu được chuẩn bị.'),
('MD-ACT-013', 'Vẽ tranh', 'Painting', 'FAMILY_KIDS', 20, 120000, 60, false, 'Thực hành phối màu và tạo bố cục tranh cá nhân.'),
('MD-ACT-014', 'Trò chơi gia đình', 'Family games', 'FAMILY_KIDS', 40, 0, 60, false, 'Phối hợp nhóm qua trò chơi nhẹ, có quy tắc an toàn.'),
('MD-ACT-015', 'Kể chuyện biển đảo', 'Island storytelling', 'FAMILY_KIDS', 30, 0, 45, true, 'Giới thiệu cảnh quan và văn hóa vùng biển qua các câu chuyện.'),
('MD-ACT-016', 'Workshop thủ công', 'Craft workshop', 'FAMILY_KIDS', 20, 150000, 60, false, 'Làm sản phẩm thủ công từ vật liệu phù hợp độ tuổi.'),
('MD-ACT-017', 'Chào đón hành khách', 'Welcome event', 'SPECIAL_EVENTS', 100, 0, 45, true, 'Giới thiệu lịch trình, thông tin tiện ích và đầu mối hỗ trợ.'),
('MD-ACT-018', 'Hướng dẫn an toàn', 'Safety briefing', 'SPECIAL_EVENTS', 100, 0, 30, false, 'Phổ biến quy định an toàn, biển báo và điểm tập trung do thuyền viên có thẩm quyền hướng dẫn; không thay thế diễn tập bắt buộc.'),
('MD-ACT-019', 'Gala chào mừng', 'Welcome gala', 'SPECIAL_EVENTS', 100, 0, 90, false, 'Chương trình giao lưu chào mừng theo kế hoạch của chuyến.'),
('MD-ACT-020', 'Tiệc chia tay', 'Farewell party', 'SPECIAL_EVENTS', 100, 0, 90, false, 'Chương trình giao lưu cuối hành trình và thông tin trả phòng.'),
('OP-ACT-001', 'Trình diễn pha cà phê', 'Coffee brewing demonstration', 'ENTERTAINMENT', 25, 150000, 45, false, 'Quan sát kỹ thuật pha cà phê và tìm hiểu hương vị.'),
('OP-ACT-002', 'Đêm karaoke', 'Karaoke night', 'ENTERTAINMENT', 50, 0, 90, false, 'Giao lưu ca hát theo danh sách và giờ công bố.'),
('OP-ACT-003', 'Bingo trên tàu', 'Cruise bingo (no wagering)', 'ENTERTAINMENT', 50, 0, 45, false, 'Trò chơi giải trí theo lượt, không cá cược.'),
('OP-ACT-004', 'Câu lạc bộ đọc sách', 'Book club', 'ENTERTAINMENT', 20, 0, 45, true, 'Trao đổi về sách và chia sẻ trải nghiệm đọc.'),
('OP-ACT-005', 'Thi ảnh phong cảnh', 'Scenery photo contest', 'ENTERTAINMENT', 30, 0, 60, false, 'Chia sẻ ảnh cảnh quan chụp tại khu vực được phép.'),
('OP-ACT-006', 'Lớp nhảy salsa', 'Salsa class', 'ENTERTAINMENT', 30, 120000, 60, false, 'Học nhịp điệu và các bước salsa cơ bản.'),
('OP-ACT-007', 'Pilates cơ bản', 'Beginner Pilates', 'SPORTS_WELLNESS', 20, 120000, 45, false, 'Tập các bài pilates nhẹ với người hướng dẫn chuyên môn.'),
('OP-ACT-008', 'Thái cực quyền', 'Tai chi', 'SPORTS_WELLNESS', 25, 0, 45, false, 'Vận động chậm theo hướng dẫn, phù hợp khả năng cá nhân.'),
('OP-ACT-009', 'Tập thở thư giãn', 'Breathing relaxation', 'SPORTS_WELLNESS', 20, 0, 30, false, 'Tập thở và thư giãn theo hướng dẫn, không thay thế chăm sóc y tế.'),
('OP-ACT-010', 'Đi bộ boong có hướng dẫn', 'Guided deck walk', 'SPORTS_WELLNESS', 20, 0, 30, true, 'Đi bộ theo tuyến boong được phép khi điều kiện thời tiết và an toàn phù hợp.'),
('OP-ACT-011', 'Làm thiệp biển', 'Ocean postcard craft', 'FAMILY_KIDS', 20, 90000, 60, false, 'Thiết kế thiệp lấy cảm hứng từ hành trình biển.'),
('OP-ACT-012', 'Kể chuyện gia đình', 'Family storytelling', 'FAMILY_KIDS', 25, 0, 45, true, 'Chia sẻ câu chuyện và hoạt động đọc cùng gia đình.'),
('OP-ACT-013', 'Vẽ tranh cát', 'Sand art', 'FAMILY_KIDS', 20, 100000, 60, false, 'Tạo tranh từ cát màu tại khu vực hoạt động được bố trí.'),
('OP-ACT-014', 'Thử thách xếp hình', 'Puzzle challenge', 'FAMILY_KIDS', 24, 0, 45, false, 'Giải thử thách xếp hình theo nhóm.'),
('OP-ACT-015', 'Giới thiệu điểm đến', 'Destination briefing', 'SPECIAL_EVENTS', 80, 0, 45, true, 'Giới thiệu địa điểm, giờ tập trung và những lưu ý trước khi lên bờ.'),
('OP-ACT-016', 'Ngắm hoàng hôn có hướng dẫn', 'Guided sunset viewing', 'SPECIAL_EVENTS', 40, 0, 45, true, 'Quan sát hoàng hôn từ vị trí được phép, theo điều kiện thời tiết.');
INSERT INTO public."OnboardActivity"(onboard_activity_id,activity_code,activity_name,description,category,capacity,price,currency_code,status,catalog_entry,required_staff_count,internal_guidance_allowed,created_at,updated_at)
SELECT md5('CASMS-PRD26-ACTIVITY:'||code)::uuid,code,vi,description_vi,category,capacity,price,'VND','PLANNED',true,2,guidance,now(),now() FROM seed_activity ON CONFLICT DO NOTHING;
UPDATE public."OnboardActivity" a SET description=CASE WHEN NULLIF(btrim(a.description),'') IS NULL OR a.description ~* '^(demo|sample|mẫu chương trình)' THEN v.description_vi ELSE a.description END,
 capacity=COALESCE(a.capacity,v.capacity),price=CASE WHEN a.price IS NULL AND (a.currency_code IS NULL OR a.currency_code='VND') THEN v.price ELSE a.price END,
 currency_code=CASE WHEN a.price IS NULL AND a.currency_code IS NULL THEN 'VND' ELSE a.currency_code END,updated_at=now()
FROM seed_activity v WHERE a.activity_code=v.code AND a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND (NULLIF(btrim(a.description),'') IS NULL OR a.description ~* '^(demo|sample|mẫu chương trình)' OR a.capacity IS NULL OR (a.price IS NULL AND (a.currency_code IS NULL OR a.currency_code='VND')));
-- Only explicitly identified free, non-specialist guidance definitions; actual activity still requires assigned personnel.
UPDATE public."OnboardActivity" a SET internal_guidance_allowed=true,updated_at=now() FROM seed_activity v
WHERE a.activity_code=v.code AND v.guidance AND a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.price=0 AND NOT a.internal_guidance_allowed;
INSERT INTO public."CatalogTranslation"(entity_kind,entity_code,locale,display_name,description)
SELECT 'ACTIVITY',code,'vi',vi,description_vi FROM seed_activity UNION ALL SELECT 'ACTIVITY',code,'en',en,en||' — follow the confirmed programme, venue capacity and staff instructions.' FROM seed_activity ON CONFLICT(entity_kind,entity_code,locale) DO UPDATE SET description=EXCLUDED.description WHERE NULLIF(btrim("CatalogTranslation".description),'') IS NULL;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption)
SELECT 'ACTIVITY',code,'ESTIMATE','CASMS V4/V23 catalogue; internal planning reference','Thời lượng '||duration||' phút, sức chứa và giá đề xuất; phải kiểm tra địa điểm, nguồn cung và điều kiện an toàn theo chuyến.' FROM seed_activity ON CONFLICT DO NOTHING;

INSERT INTO public."OnboardActivityScheduleTemplate"(onboard_activity_id,duration_minutes,data_origin)
SELECT a.onboard_activity_id,v.duration,'INDICATIVE_NOT_APPROVED' FROM seed_activity v JOIN public."OnboardActivity" a ON a.activity_code=v.code AND a.catalog_entry AND a.cruise_id IS NULL ON CONFLICT(onboard_activity_id) DO NOTHING;
INSERT INTO public."ProgramRiskReference"(risk_code,activity_id,risk_level,assessment_note)
SELECT 'RISK-'||v.code,a.onboard_activity_id,CASE WHEN v.code IN ('MD-ACT-005','MD-ACT-006','MD-ACT-009','OP-ACT-006','OP-ACT-007','OP-ACT-008','OP-ACT-010','OP-ACT-016') THEN 'MEDIUM' ELSE 'LOW' END,'Phân loại dự toán, Finance phải đánh giá chương trình thực tế và điều kiện bảo hiểm.' FROM seed_activity v JOIN public."OnboardActivity" a ON a.activity_code=v.code AND a.catalog_entry AND a.cruise_id IS NULL ON CONFLICT(risk_code) DO NOTHING;

-- 3. Retail products: 120 canonical entries from V4. No inventory or procurement fabrication.
CREATE TEMP TABLE seed_product(code text PRIMARY KEY,name text,kind text,price numeric,description text) ON COMMIT DROP;
INSERT INTO seed_product VALUES
('OP-PROD-001', 'Nước suối 500ml', 'BEVERAGE', 25000, 'Nước suối 500ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-002', 'Nước suối 1.5L', 'BEVERAGE', 45000, 'Nước suối 1.5L – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-003', 'Nước khoáng có ga 330ml', 'BEVERAGE', 55000, 'Nước khoáng có ga 330ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-004', 'Nước dừa 330ml', 'BEVERAGE', 55000, 'Nước dừa 330ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-005', 'Nước cam 250ml', 'BEVERAGE', 65000, 'Nước cam 250ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-006', 'Nước táo 250ml', 'BEVERAGE', 60000, 'Nước táo 250ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-007', 'Trà xanh chai 450ml', 'BEVERAGE', 45000, 'Trà xanh chai 450ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-008', 'Trà đào 330ml', 'BEVERAGE', 55000, 'Trà đào 330ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-009', 'Nước chanh 330ml', 'BEVERAGE', 50000, 'Nước chanh 330ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-010', 'Sữa tươi 180ml', 'BEVERAGE', 35000, 'Sữa tươi 180ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('OP-PROD-011', 'Espresso', 'COFFEE', 55000, 'Espresso – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-012', 'Americano', 'COFFEE', 60000, 'Americano – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-013', 'Cappuccino', 'COFFEE', 75000, 'Cappuccino – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-014', 'Latte', 'COFFEE', 75000, 'Latte – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-015', 'Bạc xỉu', 'COFFEE', 65000, 'Bạc xỉu – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-016', 'Cà phê sữa đá', 'COFFEE', 60000, 'Cà phê sữa đá – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-017', 'Cold brew', 'COFFEE', 85000, 'Cold brew – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-018', 'Trà sen', 'COFFEE', 55000, 'Trà sen – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-019', 'Trà gừng', 'COFFEE', 50000, 'Trà gừng – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-020', 'Chocolate nóng', 'COFFEE', 75000, 'Chocolate nóng – đồ uống pha chế theo đơn đặt tại quầy.'),
('OP-PROD-021', 'Hạt điều 50g', 'SNACK', 55000, 'Hạt điều 50g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-022', 'Hạnh nhân 50g', 'SNACK', 65000, 'Hạnh nhân 50g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-023', 'Xoài sấy 60g', 'SNACK', 60000, 'Xoài sấy 60g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-024', 'Chuối sấy 60g', 'SNACK', 45000, 'Chuối sấy 60g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-025', 'Bánh quy bơ 80g', 'SNACK', 45000, 'Bánh quy bơ 80g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-026', 'Bánh gạo 60g', 'SNACK', 35000, 'Bánh gạo 60g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-027', 'Khoai tây lát 60g', 'SNACK', 45000, 'Khoai tây lát 60g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-028', 'Socola đen 40g', 'SNACK', 55000, 'Socola đen 40g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-029', 'Thanh ngũ cốc 30g', 'SNACK', 35000, 'Thanh ngũ cốc 30g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-030', 'Trái cây cắt phần', 'SNACK', 65000, 'Trái cây cắt phần – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('OP-PROD-031', 'Croissant bơ', 'BAKERY', 55000, 'Croissant bơ – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-032', 'Bánh mì socola', 'BAKERY', 65000, 'Bánh mì socola – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-033', 'Muffin việt quất', 'BAKERY', 55000, 'Muffin việt quất – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-034', 'Muffin chuối', 'BAKERY', 50000, 'Muffin chuối – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-035', 'Bánh mì kẹp gà', 'BAKERY', 95000, 'Bánh mì kẹp gà – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-036', 'Bánh mì kẹp rau', 'BAKERY', 80000, 'Bánh mì kẹp rau – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-037', 'Bánh bông lan', 'BAKERY', 50000, 'Bánh bông lan – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-038', 'Bánh tart trứng', 'BAKERY', 45000, 'Bánh tart trứng – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-039', 'Bánh tart trái cây', 'BAKERY', 75000, 'Bánh tart trái cây – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('OP-PROD-040', 'Bánh cuộn quế', 'BAKERY', 60000, 'Bánh cuộn quế – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('MD-PROD-001', 'Sổ tay hành trình', 'SOUVENIR', 95000, 'Sổ tay hành trình – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-042', 'Nam châm Hạ Long', 'SOUVENIR', 65000, 'Nam châm Hạ Long – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-043', 'Nam châm Hội An', 'SOUVENIR', 65000, 'Nam châm Hội An – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-044', 'Bưu thiếp biển', 'SOUVENIR', 25000, 'Bưu thiếp biển – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-045', 'Móc khóa mỏ neo', 'SOUVENIR', 75000, 'Móc khóa mỏ neo – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-046', 'Mô hình tàu nhỏ', 'SOUVENIR', 250000, 'Mô hình tàu nhỏ – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-047', 'Túi vải du lịch', 'SOUVENIR', 150000, 'Túi vải du lịch – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-048', 'Bình nước lưu niệm', 'SOUVENIR', 220000, 'Bình nước lưu niệm – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-049', 'Huy hiệu du thuyền', 'SOUVENIR', 65000, 'Huy hiệu du thuyền – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-050', 'Khung ảnh lưu niệm', 'SOUVENIR', 180000, 'Khung ảnh lưu niệm – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('OP-PROD-051', 'Túi chống nước điện thoại', 'TRAVEL', 120000, 'Túi chống nước điện thoại – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-052', 'Thẻ hành lý', 'TRAVEL', 80000, 'Thẻ hành lý – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-053', 'Khóa vali', 'TRAVEL', 140000, 'Khóa vali – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-054', 'Gối cổ du lịch', 'TRAVEL', 220000, 'Gối cổ du lịch – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-055', 'Bịt mắt ngủ', 'TRAVEL', 90000, 'Bịt mắt ngủ – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-056', 'Nút tai', 'TRAVEL', 45000, 'Nút tai – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-057', 'Túi đựng hộ chiếu', 'TRAVEL', 160000, 'Túi đựng hộ chiếu – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-058', 'Túi đựng mỹ phẩm', 'TRAVEL', 160000, 'Túi đựng mỹ phẩm – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-059', 'Áo mưa gấp gọn', 'TRAVEL', 110000, 'Áo mưa gấp gọn – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-060', 'Ô gấp', 'TRAVEL', 180000, 'Ô gấp – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('OP-PROD-061', 'Nón rộng vành', 'BEACH', 220000, 'Nón rộng vành – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-062', 'Nón lưỡi trai', 'BEACH', 160000, 'Nón lưỡi trai – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-063', 'Kính râm', 'BEACH', 250000, 'Kính râm – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-064', 'Khăn biển', 'BEACH', 240000, 'Khăn biển – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-065', 'Dép đi biển', 'BEACH', 180000, 'Dép đi biển – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-066', 'Túi biển', 'BEACH', 200000, 'Túi biển – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-067', 'Túi khô 5L', 'BEACH', 220000, 'Túi khô 5L – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-068', 'Túi khô 10L', 'BEACH', 300000, 'Túi khô 10L – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-069', 'Kính bơi', 'BEACH', 180000, 'Kính bơi – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-070', 'Mũ bơi', 'BEACH', 90000, 'Mũ bơi – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('OP-PROD-071', 'Bàn chải du lịch', 'PERSONAL_CARE', 35000, 'Bàn chải du lịch – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-072', 'Kem đánh răng 30g', 'PERSONAL_CARE', 40000, 'Kem đánh răng 30g – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-073', 'Dầu gội 50ml', 'PERSONAL_CARE', 55000, 'Dầu gội 50ml – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-074', 'Sữa tắm 50ml', 'PERSONAL_CARE', 55000, 'Sữa tắm 50ml – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-075', 'Kem dưỡng tay 30ml', 'PERSONAL_CARE', 90000, 'Kem dưỡng tay 30ml – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-076', 'Son dưỡng môi', 'PERSONAL_CARE', 85000, 'Son dưỡng môi – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-077', 'Kem chống nắng 50ml', 'PERSONAL_CARE', 220000, 'Kem chống nắng 50ml – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-078', 'Khăn giấy bỏ túi', 'PERSONAL_CARE', 25000, 'Khăn giấy bỏ túi – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-079', 'Khăn ướt 10 miếng', 'PERSONAL_CARE', 35000, 'Khăn ướt 10 miếng – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-080', 'Lược gấp', 'PERSONAL_CARE', 45000, 'Lược gấp – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('OP-PROD-081', 'Bộ bút màu 12 cây', 'FAMILY', 75000, 'Bộ bút màu 12 cây – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-082', 'Sách tô màu biển', 'FAMILY', 65000, 'Sách tô màu biển – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-083', 'Bộ xếp hình 100 mảnh', 'FAMILY', 160000, 'Bộ xếp hình 100 mảnh – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-084', 'Bộ bài màu', 'FAMILY', 120000, 'Bộ bài màu – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-085', 'Bộ cờ cá ngựa', 'FAMILY', 150000, 'Bộ cờ cá ngựa – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-086', 'Bộ domino', 'FAMILY', 130000, 'Bộ domino – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-087', 'Giấy gấp origami', 'FAMILY', 55000, 'Giấy gấp origami – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-088', 'Sổ vẽ A5', 'FAMILY', 75000, 'Sổ vẽ A5 – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-089', 'Bộ sticker biển', 'FAMILY', 45000, 'Bộ sticker biển – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-090', 'Gấu bông cá heo', 'FAMILY', 220000, 'Gấu bông cá heo – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('OP-PROD-091', 'Ảnh in 10x15', 'PHOTO', 80000, 'Ảnh in 10x15 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-092', 'Ảnh in 13x18', 'PHOTO', 100000, 'Ảnh in 13x18 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-093', 'Ảnh in 20x30', 'PHOTO', 180000, 'Ảnh in 20x30 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-094', 'Khung ảnh 10x15', 'PHOTO', 120000, 'Khung ảnh 10x15 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-095', 'Khung ảnh 13x18', 'PHOTO', 150000, 'Khung ảnh 13x18 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-096', 'Album 20 ảnh', 'PHOTO', 300000, 'Album 20 ảnh – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-097', 'Album 40 ảnh', 'PHOTO', 450000, 'Album 40 ảnh – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-098', 'Ảnh kỹ thuật số đơn', 'PHOTO', 120000, 'Ảnh kỹ thuật số đơn – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-099', 'Bộ 5 ảnh kỹ thuật số', 'PHOTO', 450000, 'Bộ 5 ảnh kỹ thuật số – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-100', 'Bộ 10 ảnh kỹ thuật số', 'PHOTO', 800000, 'Bộ 10 ảnh kỹ thuật số – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('OP-PROD-101', 'Mặt nạ dưỡng ẩm', 'WELLNESS', 85000, 'Mặt nạ dưỡng ẩm – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-102', 'Dầu massage 30ml', 'WELLNESS', 150000, 'Dầu massage 30ml – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-103', 'Muối tắm 100g', 'WELLNESS', 120000, 'Muối tắm 100g – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-104', 'Bọt biển tắm', 'WELLNESS', 55000, 'Bọt biển tắm – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-105', 'Băng đô spa', 'WELLNESS', 75000, 'Băng đô spa – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-106', 'Khăn mặt cotton', 'WELLNESS', 85000, 'Khăn mặt cotton – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-107', 'Bóng massage', 'WELLNESS', 110000, 'Bóng massage – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-108', 'Dây kháng lực nhẹ', 'WELLNESS', 150000, 'Dây kháng lực nhẹ – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-109', 'Dây kháng lực vừa', 'WELLNESS', 170000, 'Dây kháng lực vừa – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-110', 'Bình lắc thể thao', 'WELLNESS', 180000, 'Bình lắc thể thao – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('OP-PROD-111', 'Cáp USB-C 1m', 'ACCESSORY', 160000, 'Cáp USB-C 1m – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-112', 'Cáp USB-A to C', 'ACCESSORY', 140000, 'Cáp USB-A to C – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-113', 'Bộ sạc USB-C 20W', 'ACCESSORY', 320000, 'Bộ sạc USB-C 20W – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-114', 'Đầu chuyển du lịch', 'ACCESSORY', 280000, 'Đầu chuyển du lịch – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-115', 'Túi đựng cáp', 'ACCESSORY', 100000, 'Túi đựng cáp – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-116', 'Giá đỡ điện thoại', 'ACCESSORY', 130000, 'Giá đỡ điện thoại – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-117', 'Dây đeo điện thoại', 'ACCESSORY', 80000, 'Dây đeo điện thoại – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-118', 'Túi đựng kính', 'ACCESSORY', 90000, 'Túi đựng kính – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-119', 'Túi đựng thẻ', 'ACCESSORY', 100000, 'Túi đựng thẻ – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('OP-PROD-120', 'Bút bi du lịch', 'ACCESSORY', 45000, 'Bút bi du lịch – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.');
INSERT INTO public."Product"(product_id,product_code,product_name,description,product_type,unit_price,currency_code,status,created_at,updated_at)
SELECT md5('CASMS-PRD26-PRODUCT:'||code)::uuid,code,name,description,kind,price,'VND','INACTIVE',now(),now() FROM seed_product ON CONFLICT(product_code) DO NOTHING;
UPDATE public."Product" p SET description=CASE WHEN NULLIF(btrim(p.description),'') IS NULL OR p.description ~* '^(demo|sample|dữ liệu tham khảo)' THEN v.description ELSE p.description END,
 unit_price=CASE WHEN p.status='INACTIVE' AND p.unit_price IS NULL AND (p.currency_code IS NULL OR p.currency_code='VND') THEN v.price ELSE p.unit_price END,
 currency_code=CASE WHEN p.status='INACTIVE' AND p.unit_price IS NULL AND p.currency_code IS NULL THEN 'VND' ELSE p.currency_code END,updated_at=now()
FROM seed_product v WHERE p.product_code=v.code AND (NULLIF(btrim(p.description),'') IS NULL OR p.description ~* '^(demo|sample|dữ liệu tham khảo)' OR (p.status='INACTIVE' AND p.unit_price IS NULL AND (p.currency_code IS NULL OR p.currency_code='VND')));
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption)
SELECT 'PRODUCT',code,'ESTIMATE','CASMS V4 operational_master_data','Giá tham chiếu VND/đơn vị; không tự tạo SKU nhà sản xuất, tồn kho hoặc ngày hết hạn.' FROM seed_product ON CONFLICT DO NOTHING;

-- 4. Publicly documented supplier candidates. Never upgrade verification or existing contract state.
CREATE TEMP TABLE seed_supplier(code text PRIMARY KEY,name text,alias text,kind text,capability text,url text,note text) ON COMMIT DROP;
INSERT INTO seed_supplier VALUES
('ISEA', 'V-Isea Vietnam', 'v-isea', 'CREW_SUPPLY', 'CREW_SUPPLY', 'https://isea-marine.com.vn/service/crew-manning-services-n4.html', 'Công bố cung ứng thuyền viên cho tàu hàng và các loại tàu khác; chưa chứng minh đủ điều kiện tàu khách.'),
('NMS', 'Navigator Marine Services', 'navigator marine', 'CREW_SUPPLY', 'CREW_SUPPLY', 'https://navigatormarineservice.vn/crew-supply/', 'Công bố cung ứng sĩ quan và thuyền viên; phạm vi tàu khách cần xác nhận.'),
('ASHICO', 'Ashico Manpower', 'ashico manpower', 'CREW_SUPPLY', 'CREW_SUPPLY', 'https://ashico.com.vn/en/ServiceDetail/crew-management', 'Công bố quản lý thuyền viên; cần xác minh nhân lực phù hợp hành trình.'),
('OCSS', 'OCS-S', 'ocs-s', 'HOUSEKEEPING_CREW', 'HOUSEKEEPING_CREW', 'https://ocs-s.vn/services/', 'Công bố dịch vụ buồng phòng khách sạn; năng lực làm việc trên tàu cần thẩm định.'),
('HTA', 'HTA Group', 'hta group', 'HOUSEKEEPING_CREW', 'HOUSEKEEPING_CREW', 'https://htagroup.vn/dich-vu/cung-cap-nhan-vien-buong-phong/', 'Công bố cung ứng nhân viên buồng phòng; chưa có cam kết làm việc trên tàu.'),
('HKCARE', 'HK Care', 'hk care', 'HOUSEKEEPING_CREW', 'HOUSEKEEPING_CREW', 'https://hkcare.com.vn/', 'Công bố dịch vụ housekeeping; phải xác minh nhân lực và điều kiện hàng hải.'),
('SGT', 'Saigontourist Travel', 'saigontourist', 'TOUR_OPERATOR', 'SHORE_TOUR', 'https://saigontouristvietnam.com/customer-care/about-us', 'Công bố dịch vụ shore excursions và phục vụ tàu du lịch.'),
('VTR', 'Vietravel', 'vietravel', 'TOUR_OPERATOR', 'SHORE_TOUR', 'https://www.vietraveldmc.com/about-us', 'Công bố tổ chức du lịch và chương trình cruise; cần báo giá từng tour.'),
('DONG', 'Dong DMC', 'dong dmc', 'TOUR_OPERATOR', 'SHORE_TOUR', 'https://dongdmc.com/en/page/vietnam-shore-excursions', 'Công bố tour bờ tại các cảng Việt Nam.'),
('STAR', 'Stargate Group', 'stargate', 'CATERING', 'ONBOARD_SERVICE', 'https://stargategroup.vn/', 'Công bố suất ăn công nghiệp; chưa xác minh bếp và vận hành trên tàu.'),
('HPT', 'Thành Công HPT', 'thành công hpt', 'CATERING', 'ONBOARD_SERVICE', 'https://www.thanhconghpt.com/en/', 'Công bố cung ứng suất ăn; chưa xác minh điều kiện phục vụ trên tàu.'),
('VISHIPEL', 'VISHIPEL', 'vishipel', 'CONNECTIVITY', 'ONBOARD_SERVICE', 'https://vishipel.com.vn/khach-hang/dich-vu-vsat-sealink.htm', 'Công bố kết nối vệ tinh hàng hải; cần khảo sát thiết bị, vùng phủ và báo giá.'),
('DMT', 'DMT JSC', 'dmt jsc', 'CONNECTIVITY', 'ONBOARD_SERVICE', 'https://starlinkvietnam.vn/about-us/', 'Ứng viên khảo sát kết nối; phải xác minh pháp nhân, giấy phép và quyền cung ứng thực tế.'),
('SEN', 'Sen Spa', 'sen spa', 'SPA', 'ONBOARD_SERVICE', 'https://senspa.com.vn/dich-vu/', 'Công bố dịch vụ spa trên bờ; chưa chứng minh năng lực cung ứng trên tàu.'),
('LAV', 'Lavender Studio', 'lavender studio', 'PHOTO', 'ONBOARD_SERVICE', 'https://lavenderstudio.com.vn/bao-gia-quay-phim-chup-hinh-su-kien/', 'Công bố nhiếp ảnh sự kiện; cần xác nhận nhân lực, thiết bị và hành trình.'),
('TV', 'Tvent Travel and Event', 'tvent travel', 'ENTERTAINMENT', 'ONBOARD_ACTIVITY', 'https://tventtravel.com/event-services/performance/', 'Công bố tổ chức biểu diễn sự kiện; cần xác nhận hoạt động trên tàu.'),
('TVP', 'Thanh Viet Production', 'thanh viet production', 'ENTERTAINMENT', 'ONBOARD_ACTIVITY', 'https://www.thanhviet.pro.vn/', 'Ứng viên tổ chức chương trình nghệ thuật; cần xác nhận phạm vi cung cấp.'),
('COOP', 'Saigon Co.op', 'saigon co.op', 'RETAIL', 'ONBOARD_SERVICE', 'https://saigonco-op.com.vn/hoat-dong/ban-le', 'Ứng viên thu mua hàng tiêu dùng; chưa xác minh vận hành quầy trên tàu.'),
('MMVN', 'MM Mega Market Việt Nam', 'mm mega market', 'RETAIL', 'ONBOARD_SERVICE', 'https://mmvietnam.com/en/about-company/', 'Công bố phân phối bán buôn và bán lẻ; chưa xác minh cung ứng và vận hành quầy trên tàu.'),
('BM', 'Bảo Minh', 'bảo minh', 'INSURANCE', 'INSURANCE', 'https://www.baominh.com.vn/bao-hiem-du-lich-trong-nuoc', 'Công bố sản phẩm bảo hiểm khách du lịch trong nước; phải xác nhận phạm vi và phí theo chuyến.');
INSERT INTO public."Supplier"(supplier_id,supplier_name,supplier_type,contact_name,status,verification_status,notes,created_at,updated_at)
SELECT md5('CASMS-PRD26-SUPPLIER:'||v.code)::uuid,v.name,v.kind,'Chưa xác minh đầu mối','INACTIVE','PENDING',v.note||' Nguồn: '||v.url||'. Chưa có hợp đồng hoặc báo giá CASMS.',now(),now()
FROM seed_supplier v WHERE NOT EXISTS(SELECT 1 FROM public."Supplier" s WHERE lower(s.supplier_name) LIKE '%'||v.alias||'%') ON CONFLICT DO NOTHING;
CREATE TEMP TABLE seed_supplier_map ON COMMIT DROP AS
SELECT v.*,s.supplier_id FROM seed_supplier v JOIN LATERAL (SELECT supplier_id FROM public."Supplier" s WHERE lower(s.supplier_name) LIKE '%'||v.alias||'%' AND (lower(s.supplier_name)=lower(v.name) OR NOT EXISTS(SELECT 1 FROM public."Supplier" e WHERE lower(e.supplier_name)=lower(v.name))) AND s.supplier_type IS DISTINCT FROM 'CASMS_SIMULATION_ONLY' AND s.supplier_type IS DISTINCT FROM 'UNRESOLVED_SOURCE' AND s.supplier_type IS DISTINCT FROM 'INTERNAL_FLEET'
 GROUP BY supplier_id HAVING (SELECT count(*) FROM public."Supplier" a WHERE lower(a.supplier_name)=lower(v.name) AND a.supplier_type IS DISTINCT FROM 'CASMS_SIMULATION_ONLY')=1 OR ((SELECT count(*) FROM public."Supplier" a WHERE lower(a.supplier_name) LIKE '%'||v.alias||'%' AND a.supplier_type IS DISTINCT FROM 'CASMS_SIMULATION_ONLY')=1)) s ON true;
-- Ambiguous identity is not merged by fuzzy name. Abort rather than associate a team with the wrong company.
DO $$ BEGIN IF EXISTS(SELECT 1 FROM seed_supplier v WHERE (SELECT count(*) FROM seed_supplier_map m WHERE m.code=v.code)<>1) THEN RAISE EXCEPTION 'Supplier identity missing or ambiguous; resolve canonical Supplier ID before import'; END IF; END $$;
-- Capability expresses publicly described service area, NOT approved readiness for CASMS.
-- Do not modify an already verified supplier's classification based solely on this import.
INSERT INTO public."SupplierCapability"(supplier_id,capability)
SELECT m.supplier_id,m.capability FROM seed_supplier_map m JOIN public."Supplier" s USING(supplier_id) WHERE s.verification_status='PENDING' ON CONFLICT DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption)
SELECT 'SUPPLIER',supplier_id::text,'PUBLIC_IDENTITY',url,note FROM seed_supplier_map ON CONFLICT DO NOTHING;

-- 5. Shore definitions: exact route references from V3/V13, no invented port or destination keys.
-- If an exact canonical port-destination relation is absent, do not invent one; report it below.
CREATE TEMP TABLE seed_shore(code text PRIMARY KEY,port_code text,destination_name text,vi text,en text,duration int,price numeric,capacity int,risk text,description text) ON COMMIT DROP;
INSERT INTO seed_shore VALUES
('MD-EX-001', 'VNHLG', 'Vịnh Hạ Long', 'Tham quan vịnh bằng tàu địa phương', 'Ha Long Bay local boat cruise', 240, 850000, 24, 'LOW', 'Ngắm cảnh đảo đá vôi bằng tàu địa phương; sử dụng áo phao khi được yêu cầu.'),
('MD-EX-002', 'VNHLG', 'Hang Sửng Sốt', 'Khám phá hang Sửng Sốt', 'Sung Sot Cave discovery', 180, 600000, 24, 'MEDIUM', 'Tham quan hang nhũ đá theo lối đi cho phép; chuẩn bị giày chống trượt.'),
('MD-EX-003', 'VNHLG', 'Vịnh Hạ Long', 'Tham quan di sản vịnh Hạ Long', 'Ha Long Bay heritage panorama', 300, 1100000, 24, 'LOW', 'Tìm hiểu cảnh quan karst và di sản thiên nhiên trên tuyến tham quan được cấp phép.'),
('MD-EX-004', 'VNHPH', 'Vịnh Lan Hạ', 'Chèo kayak vịnh Lan Hạ', 'Lan Ha Bay kayaking', 300, 950000, 16, 'HIGH', 'Chèo kayak có hướng dẫn nếu thời tiết và điều kiện cấp phép phù hợp.'),
('MD-EX-005', 'VNHPH', 'Làng Việt Hải', 'Trải nghiệm làng Việt Hải', 'Viet Hai village visit', 360, 1150000, 24, 'MEDIUM', 'Tham quan làng Việt Hải, đi bộ hoặc sử dụng phương tiện được điều phối.'),
('MD-EX-006', 'VNHPH', 'Vườn quốc gia Cát Bà', 'Trekking vườn quốc gia Cát Bà', 'Cat Ba forest hike', 300, 950000, 16, 'MEDIUM', 'Đi bộ theo tuyến rừng mở cửa, chuẩn bị nước và giày kín.'),
('MD-EX-007', 'VNDAD', 'Phố cổ Hội An', 'Khám phá phố cổ Hội An', 'Hoi An Ancient Town walk', 300, 850000, 24, 'LOW', 'Tham quan kiến trúc phố cổ và tìm hiểu nghề thủ công địa phương.'),
('MD-EX-008', 'VNDAD', 'Ngũ Hành Sơn', 'Tham quan Ngũ Hành Sơn', 'Marble Mountains sightseeing', 240, 550000, 24, 'MEDIUM', 'Tham quan chùa, hang đá; lưu ý bậc dốc và trang phục phù hợp.'),
('MD-EX-009', 'VNDAD', 'Bà Nà Hills', 'Bà Nà và Cầu Vàng', 'Ba Na Hills and Golden Bridge', 420, 1850000, 24, 'MEDIUM', 'Tham quan Cầu Vàng và các khu vực mở cửa, phụ thuộc thời tiết và lịch cáp treo.'),
('MD-EX-010', 'VNHUE', 'Đại Nội Huế', 'Khám phá Đại Nội Huế', 'Hue Imperial City heritage', 360, 950000, 24, 'LOW', 'Tìm hiểu kiến trúc cung đình và lịch sử triều Nguyễn tại Đại Nội.'),
('MD-EX-011', 'VNHUE', 'Chùa Thiên Mụ', 'Tham quan chùa Thiên Mụ', 'Thien Mu Pagoda', 240, 650000, 24, 'LOW', 'Thăm chùa bên sông Hương, giữ yên lặng và trang phục kín đáo.'),
('MD-EX-012', 'VNHUE', 'Lăng Khải Định', 'Tham quan lăng Khải Định', 'Khai Dinh Tomb', 300, 850000, 24, 'MEDIUM', 'Tìm hiểu kiến trúc và nghệ thuật khảm tại lăng, lưu ý cầu thang.'),
('MD-EX-013', 'VNUIH', 'Kỳ Co', 'Tham quan biển Kỳ Co', 'Ky Co beach', 300, 820000, 24, 'MEDIUM', 'Ngắm bờ biển Kỳ Co; xuống nước chỉ khi điều kiện và quy định cho phép.'),
('MD-EX-014', 'VNUIH', 'Eo Gió', 'Ngắm cảnh Eo Gió', 'Eo Gio coastal viewpoint', 180, 480000, 24, 'MEDIUM', 'Đi bộ trên tuyến ngắm cảnh ven biển; tuân thủ rào chắn.'),
('MD-EX-015', 'VNCNA', 'Tháp Bà Ponagar', 'Khám phá văn hóa Chăm từ Cam Ranh', 'Ponagar Cham heritage', 240, 650000, 24, 'MEDIUM', 'Trung chuyển đến Tháp Bà Ponagar và tìm hiểu văn hóa Chăm.'),
('MD-EX-016', 'VNNHA', 'Hòn Mun', 'Khám phá vùng biển Hòn Mun', 'Hon Mun marine visit', 360, 1250000, 24, 'HIGH', 'Tham quan cảnh quan biển; hoạt động dưới nước chỉ tại khu vực được phép.'),
('MD-EX-017', 'VNNHA', 'Tháp Bà Ponagar', 'Tham quan Tháp Bà Ponagar', 'Ponagar towers', 180, 450000, 24, 'MEDIUM', 'Tham quan quần thể tháp Chăm, lưu ý bậc thang và không gian tín ngưỡng.'),
('MD-EX-018', 'VNSGN', 'Dinh Độc Lập', 'Khám phá lịch sử thành phố', 'Independence Palace tour', 240, 650000, 24, 'LOW', 'Tham quan khu trưng bày Dinh Độc Lập và tìm hiểu lịch sử thành phố.'),
('MD-EX-019', 'VNSGN', 'Địa đạo Củ Chi', 'Tham quan địa đạo Củ Chi', 'Cu Chi tunnels', 360, 950000, 24, 'MEDIUM', 'Tham quan khu trưng bày và cửa hầm; có lựa chọn trên mặt đất nếu cần.'),
('MD-EX-020', 'VNVUT', 'Dinh Độc Lập', 'Tham quan TP.HCM từ Phú Mỹ', 'Ho Chi Minh City from Phu My', 360, 980000, 24, 'LOW', 'Trung chuyển đường bộ đến trung tâm TP.HCM; cần dự phòng giao thông.'),
('MD-EX-021', 'VNPQC', 'Hòn Gầm Ghì', 'Khám phá biển Hòn Gầm Ghì', 'Hon Gam Ghi marine tour', 360, 1250000, 24, 'HIGH', 'Tham quan cảnh quan biển và san hô tại khu vực được phép, có hướng dẫn.'),
('MD-EX-022', 'VNPQC', 'Hòn Mây Rút Trong', 'Trải nghiệm Hòn Mây Rút Trong', 'May Rut Trong island visit', 240, 1250000, 24, 'HIGH', 'Trung chuyển đến An Thới và tham quan đảo khi điều kiện biển phù hợp.'),
('MD-EX-023', 'VNPQC', 'Hòn Xưởng', 'Tham quan Hòn Xưởng', 'Hon Xuong coastal scenery', 300, 1120000, 24, 'HIGH', 'Ngắm cảnh bờ đá và nghỉ tại khu vực được hướng dẫn viên chỉ định.'),
('MD-EX-024', 'VNPQC', 'Bãi Sao', 'Tham quan Bãi Sao', 'Bai Sao beach outing', 240, 650000, 24, 'MEDIUM', 'Tham quan bãi biển, tuân thủ biển báo và giới hạn hoạt động dưới nước.'),
('MD-EX-025', 'MD-PORT-VN-BENDAM', 'Bảo tàng Côn Đảo', 'Khám phá Bảo tàng Côn Đảo', 'Con Dao Museum', 240, 760000, 24, 'LOW', 'Tìm hiểu lịch sử Côn Đảo tại các khu trưng bày mở cửa.'),
('MD-EX-026', 'MD-PORT-VN-BENDAM', 'Vườn quốc gia Côn Đảo', 'Khám phá thiên nhiên Côn Đảo', 'Con Dao National Park', 300, 1050000, 24, 'MEDIUM', 'Đi bộ trên tuyến được phép tại vườn quốc gia, tuân thủ hướng dẫn bảo tồn.'),
('MD-EX-027', 'MD-PORT-VN-SAIGON', 'Chợ Bến Thành', 'Khám phá chợ Bến Thành', 'Ben Thanh Market', 180, 580000, 24, 'LOW', 'Tìm hiểu hàng hóa và ẩm thực địa phương, giữ gìn đồ cá nhân.'),
('MD-EX-028', 'MD-PORT-SG-HARBOURFRONT', 'Sentosa', 'Khám phá Sentosa', 'Sentosa waterfront', 300, 1750000, 24, 'LOW', 'Tham quan cảnh quan và không gian giải trí theo lịch mở cửa.'),
('MD-EX-029', 'MD-PORT-MY-PENANG', 'George Town', 'Khám phá George Town', 'George Town heritage walk', 240, 980000, 24, 'LOW', 'Đi bộ qua phố di sản và tìm hiểu kiến trúc địa phương.'),
('MD-EX-030', 'MD-PORT-TH-NATHON', 'Wat Phra Yai', 'Tham quan Wat Phra Yai', 'Wat Phra Yai temple', 240, 1050000, 24, 'MEDIUM', 'Tham quan tượng Phật và không gian tín ngưỡng Koh Samui.'),
('MD-EX-031', 'MD-PORT-HK-KAITAK', 'Victoria Peak', 'Ngắm cảnh Victoria Peak', 'Victoria Peak skyline', 300, 1850000, 24, 'MEDIUM', 'Tham quan điểm ngắm đường chân trời Hong Kong khi thời tiết phù hợp.'),
('MD-EX-032', 'MD-PORT-ID-BENOA', 'Uluwatu Temple', 'Tham quan đền Uluwatu', 'Uluwatu cliff temple', 300, 1450000, 24, 'MEDIUM', 'Khám phá kiến trúc đền ven vách đá, tuân thủ rào chắn và trang phục.'),
('MD-EX-033', 'MD-PORT-KR-BUSAN', 'Gamcheon Culture Village', 'Khám phá làng văn hóa Gamcheon', 'Gamcheon Culture Village', 240, 1100000, 24, 'MEDIUM', 'Đi bộ qua ngõ dốc và các tác phẩm nghệ thuật, tôn trọng khu dân cư.'),
('MD-EX-034', 'MD-PORT-JP-NAHA', 'Kokusai Dori', 'Dạo phố Kokusai Dori', 'Kokusai Dori walk', 180, 980000, 24, 'LOW', 'Tìm hiểu văn hóa mua sắm và ẩm thực Okinawa.'),
('MD-EX-035', 'MD-PORT-KH-SIHANOUK', 'Wat Leu', 'Tham quan Wat Leu', 'Wat Leu viewpoints', 180, 850000, 24, 'MEDIUM', 'Tham quan chùa trên đồi và ngắm cảnh, lưu ý lối đi dốc.');
-- Unresolved supplier identity is a NOT-ELIGIBLE placeholder, never a real operator.
INSERT INTO public."Supplier"(supplier_id,supplier_name,supplier_type,contact_name,status,verification_status,notes,created_at,updated_at)
VALUES('e2026120-0000-4000-8000-000000000102','Chờ xác định nguồn cung','UNRESOLVED_SOURCE','Chưa có đầu mối','INACTIVE','PENDING','Chỉ dùng cho danh mục dự kiến, không được chọn để vận hành.',now(),now()) ON CONFLICT(supplier_id) DO NOTHING;
WITH matched AS (SELECT v.code,p.port_id,d.destination_id,count(*) OVER(PARTITION BY v.code) AS matches FROM seed_shore v JOIN public."Port" p ON p.port_code=v.port_code JOIN public."PortDestinationAccess" a ON a.port_id=p.port_id JOIN public."Destination" d ON d.destination_id=a.destination_id AND lower(d.destination_name)=lower(v.destination_name))
INSERT INTO public."ShoreExcursion"(shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,description,estimated_duration_minutes,meeting_point,location_text,minimum_participants,maximum_capacity,required_staff_count,price,currency_code,status,definition_status,notes,created_at,updated_at)
SELECT md5('CASMS-PRD26-SHORE:'||v.code)::uuid,v.code,v.vi,m.port_id,m.destination_id,'e2026120-0000-4000-8000-000000000102'::uuid,v.description,v.duration,'Điểm tập trung dự kiến: khu vực đón khách do cảng và đối tác xác nhận',v.destination_name,6,v.capacity,2,v.price,'VND','PLANNED','DRAFT','Đề xuất chương trình; chưa xác nhận hợp đồng, bến và giờ tập trung thực tế.',now(),now() FROM seed_shore v JOIN matched m ON m.code=v.code AND m.matches=1 WHERE NOT EXISTS(SELECT 1 FROM public."ShoreExcursion" e WHERE e.excursion_code=v.code) ON CONFLICT DO NOTHING;
UPDATE public."ShoreExcursion" e SET description=CASE WHEN NULLIF(btrim(e.description),'') IS NULL OR e.description ~* '^(demo|sample|mẫu chương trình)' THEN v.description ELSE e.description END,
 estimated_duration_minutes=COALESCE(e.estimated_duration_minutes,v.duration),minimum_participants=COALESCE(e.minimum_participants,6),maximum_capacity=COALESCE(e.maximum_capacity,v.capacity),
 price=CASE WHEN e.price IS NULL AND (e.currency_code IS NULL OR e.currency_code='VND') THEN v.price ELSE e.price END,currency_code=CASE WHEN e.price IS NULL AND e.currency_code IS NULL THEN 'VND' ELSE e.currency_code END,updated_at=now()
FROM seed_shore v WHERE e.excursion_code=v.code AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.definition_status='DRAFT' AND (NULLIF(btrim(e.description),'') IS NULL OR e.description ~* '^(demo|sample|mẫu chương trình)' OR e.estimated_duration_minutes IS NULL OR e.minimum_participants IS NULL OR e.maximum_capacity IS NULL OR (e.price IS NULL AND (e.currency_code IS NULL OR e.currency_code='VND')));
INSERT INTO public."ShoreExcursionScheduleTemplate"(shore_excursion_id,duration_minutes,return_buffer_minutes,data_origin)
SELECT e.shore_excursion_id,v.duration,60,'INDICATIVE_NOT_APPROVED' FROM seed_shore v JOIN public."ShoreExcursion" e ON e.excursion_code=v.code AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL ON CONFLICT(shore_excursion_id) DO NOTHING;
INSERT INTO public."CatalogTranslation"(entity_kind,entity_code,locale,display_name,description)
SELECT 'SHORE_TOUR',v.code,'vi',v.vi,v.description FROM seed_shore v JOIN public."ShoreExcursion" e ON e.excursion_code=v.code AND e.cruise_stop_id IS NULL UNION ALL SELECT 'SHORE_TOUR',v.code,'en',v.en,v.en||' — subject to confirmed port transfer, operating conditions and return deadline.' FROM seed_shore v JOIN public."ShoreExcursion" e ON e.excursion_code=v.code AND e.cruise_stop_id IS NULL ON CONFLICT(entity_kind,entity_code,locale) DO NOTHING;
INSERT INTO public."ProgramRiskReference"(risk_code,excursion_id,risk_level,assessment_note)
SELECT 'RISK-'||v.code,e.shore_excursion_id,v.risk,'Đánh giá tham chiếu; Finance xác nhận lại với hành trình, điều kiện an toàn và hợp đồng bảo hiểm.' FROM seed_shore v JOIN public."ShoreExcursion" e ON e.excursion_code=v.code AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL ON CONFLICT(risk_code) DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption)
SELECT 'SHORE_TOUR',code,'ESTIMATE','CASMS V3/V13; geographic identity from existing PortDestinationAccess','Giá VND/người, thời lượng và sức chứa là dự toán; không khẳng định lịch, điểm đón, vận chuyển hoặc quyền tiếp cận.' FROM seed_shore ON CONFLICT DO NOTHING;

-- 6. Existing economics catalogue: restore reference prices without replacing approved rates.
INSERT INTO public."CabinNightlyBaseRate"(cabin_type,amount_vnd,source_note) VALUES
('INTERIOR',1500000,'Tham chiếu nội bộ CASMS theo phòng/đêm'),('OCEAN_VIEW',2000000,'Tham chiếu nội bộ CASMS theo phòng/đêm'),('BALCONY',3000000,'Tham chiếu nội bộ CASMS theo phòng/đêm'),('SUITE',5000000,'Tham chiếu nội bộ CASMS theo phòng/đêm') ON CONFLICT(cabin_type) DO NOTHING;
-- Specific new budgets, not statutory tariffs. Do not sum alternative bands or duplicate existing EC rates.
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,unit,unit_cost,basis,component,scope,effective_from,evidence,assumption) VALUES
('PRD26-PORT-BERTH-S','Dự phòng cầu bến tàu nhỏ','Small vessel berth allowance','PORT','CALL',12000000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Dự toán một lần ghé cảng; không phải biểu phí cảng, chưa gồm đại lý, hoa tiêu, phí hành khách.'),
('PRD26-PORT-BERTH-M','Dự phòng cầu bến tàu vừa','Medium vessel berth allowance','PORT','CALL',25000000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Phương án thay thế mức tàu nhỏ; lấy báo giá theo kích thước, thời gian, cảng.'),
('PRD26-PORT-BERTH-L','Dự phòng cầu bến tàu lớn','Large vessel berth allowance','PORT','CALL',50000000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Phương án dự phòng; không thay thế biểu phí hợp lệ.'),
('PRD26-PORT-PILOT','Dự phòng hoa tiêu và hỗ trợ cập bến','Pilotage and berthing allowance','PORT','CALL',8000000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Chỉ sử dụng nếu chưa bao gồm trong hợp đồng cảng.'),
('PRD26-PORT-WASTE','Dự phòng xử lý chất thải tại cảng','Port waste reception allowance','PORT','CALL',3500000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Dự toán theo lần ghé; thay bằng hợp đồng dịch vụ thực tế.'),
('PRD26-PORT-WATER','Dự phòng cấp nước và vật tư cảng','Port water and supplies allowance','PORT','CALL',5000000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Không cộng nếu đã bao gồm trong phí thuê tàu.'),
('PRD26-CREW-DECK-OFFICER','Sĩ quan boong','Deck officer','CREW','PERSON_DAY',1800000,'FIXED','LABOR','ALL','2026-12-07','Analyst estimate','Đơn giá dự toán mỗi người/ngày; chứng chỉ và ca trực phải được kiểm tra.'),
('PRD26-CREW-ENGINE-OFFICER','Sĩ quan máy','Engine officer','CREW','PERSON_DAY',1700000,'FIXED','LABOR','ALL','2026-12-07','Analyst estimate','Đơn giá dự toán; không phải tiền lương hợp đồng.'),
('PRD26-CREW-DECK-RATING','Thủy thủ boong','Deck rating','CREW','PERSON_DAY',900000,'FIXED','LABOR','ALL','2026-12-07','Analyst estimate','Dự toán nhân lực, không tính trùng trong đội thuê trọn gói.'),
('PRD26-CREW-ENGINE-RATING','Thợ máy','Engine rating','CREW','PERSON_DAY',950000,'FIXED','LABOR','ALL','2026-12-07','Analyst estimate','Dự toán nhân lực, không tính trùng trong đội thuê trọn gói.'),
('PRD26-CREW-HK-SUPERVISOR','Giám sát buồng phòng','Housekeeping supervisor','CREW','PERSON_DAY',900000,'FIXED','LABOR','ALL','2026-12-07','Analyst estimate','Dự toán theo người/ngày, không bao gồm vật tư.'),
('PRD26-CREW-FINANCE','Nhân viên tài chính chuyến','Cruise finance staff','CREW','PERSON_DAY',950000,'FIXED','LABOR','ALL','2026-12-07','Analyst estimate','Phân bổ chi phí nhân viên nội bộ.'),
('PRD26-CREW-ONBOARD','Nhân viên phục vụ hành khách','Onboard guest service staff','CREW','PERSON_DAY',700000,'FIXED','LABOR','ALL','2026-12-07','Analyst estimate','Chi phí nội bộ; không thay đổi quyền tài khoản.'),
('PRD26-VESSEL-CLEANING','Vệ sinh, chuẩn bị tàu','Vessel turnaround cleaning','VESSEL','TRIP',8000000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Chỉ tính vật tư/dịch vụ ngoài hợp đồng đội buồng phòng.'),
('PRD26-VESSEL-MAINTENANCE','Dự phòng bảo trì phân bổ','Maintenance allowance','VESSEL','DAY',3500000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Phân bổ dự toán, không thay hồ sơ bảo dưỡng thực tế.'),
('PRD26-OTHER-CONTINGENCY','Dự phòng chi phí điều phối','Operational contingency','OTHER','TRIP',10000000,'FIXED','DIRECT_NON_LABOR','DOMESTIC','2026-12-07','Analyst estimate','Khoản dự phòng riêng, không tự cộng nếu ngân sách đã bao gồm.')
ON CONFLICT(rate_code) DO NOTHING;
-- Restore missing resource-specific estimates only when no non-retired native rate covers it.
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,service_id,unit,unit_cost,basis,component,scope,effective_from,evidence,assumption)
SELECT 'PRD26-SVC-'||v.code,v.vi,v.en,'SERVICE',s.service_id,CASE v.unit WHEN 'DAY' THEN 'PERSON_DAY' WHEN 'SESSION' THEN 'SESSION' WHEN 'ITEM' THEN 'ITEM' ELSE 'USE' END,
 CASE WHEN v.price=0 THEN 5000 ELSE greatest(1000,round(v.price*0.4/1000)*1000) END,'VARIABLE','DIRECT_NON_LABOR','ALL','2026-12-07','Analyst estimate; CASMS V4','Chi phí trực tiếp 40% giá tham chiếu hoặc 5.000đ vật tư/lượt cho dịch vụ miễn phí; chưa gồm nhân lực.' FROM seed_service v JOIN public."Service" s ON s.service_code=v.code WHERE NOT EXISTS(SELECT 1 FROM public."EconomicsReferenceRate" r WHERE r.service_id=s.service_id AND r.status<>'RETIRED') ON CONFLICT(rate_code) DO NOTHING;
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,activity_id,unit,unit_cost,basis,component,scope,effective_from,evidence,assumption)
SELECT 'PRD26-ACT-'||v.code,v.vi,v.en,'ACTIVITY',a.onboard_activity_id,'SESSION',CASE WHEN v.guidance THEN 0 WHEN v.code IN ('MD-ACT-001','MD-ACT-002','MD-ACT-019','MD-ACT-020') THEN 15000000 ELSE greatest(350000,round(v.price*v.capacity*0.45/1000)*1000) END,'FIXED','ALL_IN','ALL','2026-12-07','Analyst estimate; CASMS V4','Dự toán tổ chức/buổi; hướng dẫn nội bộ miễn phí chỉ có chi phí bổ sung 0, lương công ty tính riêng.' FROM seed_activity v JOIN public."OnboardActivity" a ON a.activity_code=v.code AND a.catalog_entry WHERE NOT EXISTS(SELECT 1 FROM public."EconomicsReferenceRate" r WHERE r.activity_id=a.onboard_activity_id AND r.status<>'RETIRED') ON CONFLICT(rate_code) DO NOTHING;
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,excursion_id,unit,unit_cost,basis,component,scope,effective_from,evidence,assumption)
SELECT 'PRD26-SHORE-'||v.code,v.vi,v.en,'SHORE',e.shore_excursion_id,'PERSON_TRIP',round(v.price*0.75/1000)*1000,'VARIABLE','ALL_IN','ALL','2026-12-07','Analyst estimate; CASMS V13','75% giá bán tham chiếu, gồm vận chuyển, hướng dẫn và vé nếu có; phải lấy báo giá chính thức.' FROM seed_shore v JOIN public."ShoreExcursion" e ON e.excursion_code=v.code AND e.cruise_stop_id IS NULL WHERE NOT EXISTS(SELECT 1 FROM public."EconomicsReferenceRate" r WHERE r.excursion_id=e.shore_excursion_id AND r.status<>'RETIRED') ON CONFLICT(rate_code) DO NOTHING;
-- Multiple candidate suppliers for domestic shore programmes, as estimates only. No actual contract/offer implied.
INSERT INTO public."CatalogSupply"(supply_id,supplier_id,excursion_id,source_type,is_default,cost_unit,unit_cost_vnd,cost_component,status,evidence,effective_from)
SELECT md5('CASMS-PRD26-CANDIDATE:'||m.code||':'||v.code)::uuid,m.supplier_id,e.shore_excursion_id,'OUTSOURCED',false,'PERSON_TRIP',round(v.price*0.75/1000)*1000,'ALL_IN','ESTIMATE','Ứng viên khảo sát, không phải báo giá của nhà cung cấp. '||m.url,DATE '2026-12-07' FROM seed_supplier_map m CROSS JOIN seed_shore v JOIN public."ShoreExcursion" e ON e.excursion_code=v.code AND e.cruise_stop_id IS NULL JOIN public."Port" p ON p.port_id=e.port_id WHERE m.code IN ('SGT','VTR','DONG') AND p.country_code='VN' ON CONFLICT DO NOTHING;
-- Food service candidates. Procurement qualification and station remain required.
INSERT INTO public."CatalogSupply"(supply_id,supplier_id,service_id,source_type,is_default,cost_unit,unit_cost_vnd,cost_component,status,evidence,effective_from)
SELECT md5('CASMS-PRD26-CANDIDATE:'||m.code||':'||v.code)::uuid,m.supplier_id,s.service_id,'OUTSOURCED',false,v.unit,round(v.price*0.6/1000)*1000,'ALL_IN','ESTIMATE','Dự toán khảo sát; chưa có báo giá phục vụ trên tàu. '||m.url,DATE '2026-12-07' FROM seed_supplier_map m CROSS JOIN seed_service v JOIN public."Service" s ON s.service_code=v.code WHERE v.price>0 AND ((m.code IN ('STAR','HPT') AND v.category='MD-DINING') OR (m.code='SEN' AND v.code IN ('MD-SVC-015','MD-SVC-016','MD-SVC-017','OP-SVC-015','OP-SVC-016','OP-SVC-017','OP-SVC-018')) OR (m.code='LAV' AND v.category='MD-PHOTO') OR (m.code IN ('VISHIPEL','DMT') AND v.code IN ('MD-SVC-019','OP-SVC-020','OP-SVC-021'))) ON CONFLICT DO NOTHING;
INSERT INTO public."CatalogSupply"(supply_id,supplier_id,activity_id,source_type,is_default,cost_unit,unit_cost_vnd,cost_component,status,evidence,effective_from)
SELECT md5('CASMS-PRD26-CANDIDATE:'||m.code||':'||v.code)::uuid,m.supplier_id,a.onboard_activity_id,'OUTSOURCED',false,'SESSION',15000000,'ALL_IN','ESTIMATE','Dự toán 15 triệu/buổi biểu diễn; không phải giá công bố hay báo giá đối tác. '||m.url,DATE '2026-12-07' FROM seed_supplier_map m CROSS JOIN seed_activity v JOIN public."OnboardActivity" a ON a.activity_code=v.code AND a.catalog_entry AND a.cruise_id IS NULL WHERE m.code IN ('TV','TVP') AND v.code IN ('MD-ACT-001','MD-ACT-002','MD-ACT-019','MD-ACT-020') ON CONFLICT DO NOTHING;
-- Flag outdated internal service estimates, without mutating assigned historical rows.
UPDATE public."CatalogSupply" x SET source_type='UNRESOLVED',supplier_id='e2026120-0000-4000-8000-000000000102'::uuid,evidence='Nguồn cung thuê ngoài chưa xác nhận; giữ giá dự toán trước đây. Không dùng để xác nhận hợp đồng.' WHERE x.service_id IS NOT NULL AND x.source_type='IN_HOUSE' AND x.status='ESTIMATE' AND x.supplier_id='e2026120-0000-4000-8000-000000000101'::uuid AND NOT EXISTS(SELECT 1 FROM public."CruiseSupplyAssignment" a WHERE a.catalog_supply_id=x.supply_id);

-- 7. New workforce team schema: reuse the existing supplier, offering, roster and assignment.
-- Reference profiles contain no fake roster or signed contract. ACTIVE must link a real offering.
CREATE TABLE IF NOT EXISTS public."SupplierWorkforceTeam" (
 team_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),supplier_id uuid NOT NULL REFERENCES public."Supplier"(supplier_id),
 team_code varchar(80) NOT NULL,team_name varchar(180) NOT NULL,team_type varchar(20) NOT NULL CHECK(team_type IN ('SHIP_CREW','HOUSEKEEPING')),
 offering_id uuid UNIQUE REFERENCES public."SupplierContractOffering"(offering_id),
 ship_type_id uuid REFERENCES public."ShipType"(ship_type_id),ship_id uuid REFERENCES public."Ship"(ship_id),
 traffic_scope varchar(20) NOT NULL CHECK(traffic_scope IN ('DOMESTIC','INTERNATIONAL','ALL')),
 min_passengers int NOT NULL CHECK(min_passengers>=0),max_passengers int NOT NULL CHECK(max_passengers>0 AND max_passengers>=min_passengers),
 max_cabins int CHECK(max_cabins>0),min_trip_days int NOT NULL CHECK(min_trip_days>0),max_trip_days int NOT NULL CHECK(max_trip_days>=min_trip_days),
 planned_headcount int NOT NULL CHECK(planned_headcount>0),role_counts jsonb NOT NULL CHECK(jsonb_typeof(role_counts)='object'),
 pricing_unit varchar(20) NOT NULL CHECK(pricing_unit IN ('TEAM_TRIP','TEAM_DAY','PERSON_TRIP','PERSON_DAY')),
 reference_unit_cost_vnd numeric(19,0) NOT NULL CHECK(reference_unit_cost_vnd>0),cost_component varchar(20) NOT NULL DEFAULT 'ALL_IN' CHECK(cost_component IN ('ALL_IN','DIRECT_NON_LABOR')),
 status varchar(20) NOT NULL DEFAULT 'ESTIMATE' CHECK(status IN ('ESTIMATE','DRAFT','ACTIVE','RETIRED')),
 evidence text NOT NULL CHECK(btrim(evidence)<>''),source_url text,revision bigint NOT NULL DEFAULT 1 CHECK(revision>0),
 created_at timestamptz NOT NULL DEFAULT now(),UNIQUE(supplier_id,team_code),CHECK(status<>'ACTIVE' OR offering_id IS NOT NULL)
);
CREATE TABLE IF NOT EXISTS public."SupplierWorkforceTeamMember" (
 team_id uuid NOT NULL REFERENCES public."SupplierWorkforceTeam"(team_id),member_id uuid NOT NULL REFERENCES public."SupplierWorkforceMember"(member_id),PRIMARY KEY(team_id,member_id)
);
CREATE TABLE IF NOT EXISTS public."ShipWorkforceRequirement" (
 requirement_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),requirement_code varchar(80) NOT NULL,revision bigint NOT NULL DEFAULT 1 CHECK(revision>0),
 ship_type_id uuid REFERENCES public."ShipType"(ship_type_id),ship_id uuid REFERENCES public."Ship"(ship_id),
 traffic_scope varchar(20) NOT NULL CHECK(traffic_scope IN ('DOMESTIC','INTERNATIONAL','ALL')),
 max_service_passengers int NOT NULL CHECK(max_service_passengers>0),min_crew int NOT NULL CHECK(min_crew>0),min_housekeeping int NOT NULL CHECK(min_housekeeping>0),
 minimum_role_counts jsonb NOT NULL CHECK(jsonb_typeof(minimum_role_counts)='object'),
 credential_requirements jsonb NOT NULL DEFAULT '{}'::jsonb CHECK(jsonb_typeof(credential_requirements)='object'),
 evidence text NOT NULL CHECK(btrim(evidence)<>''),effective_from date NOT NULL,effective_to date,
 status varchar(20) NOT NULL DEFAULT 'ESTIMATE' CHECK(status IN ('ESTIMATE','DRAFT','APPROVED','RETIRED')),
 approved_by uuid REFERENCES public."User"(user_id),approved_at timestamptz,UNIQUE(requirement_code,revision),
 CHECK(effective_to IS NULL OR effective_to>effective_from),CHECK(status<>'APPROVED' OR ((ship_id IS NOT NULL OR ship_type_id IS NOT NULL) AND approved_by IS NOT NULL AND approved_at IS NOT NULL))
);
ALTER TABLE public."CruiseSupplyAssignment" ADD COLUMN IF NOT EXISTS workforce_team_id uuid REFERENCES public."SupplierWorkforceTeam"(team_id),
 ADD COLUMN IF NOT EXISTS workforce_team_revision_snapshot bigint CHECK(workforce_team_revision_snapshot>0),
 ADD COLUMN IF NOT EXISTS workforce_headcount_snapshot int CHECK(workforce_headcount_snapshot>0),
 ADD COLUMN IF NOT EXISTS workforce_billable_days_snapshot int CHECK(workforce_billable_days_snapshot>0),
 ADD COLUMN IF NOT EXISTS workforce_requirement_evidence jsonb;
-- quantity remains BILLABLE QUANTITY; team headcount stored separately. total = quantity * unit_cost_snapshot.
-- Historical individual assignments are not rewritten by this migration.
CREATE TEMP TABLE seed_team(code text,supplier_code text,name text,team_type text,max_pax int,max_cabins int,min_days int,max_days int,headcount int,roles jsonb,pricing_unit text,price numeric,scope text) ON COMMIT DROP;
INSERT INTO seed_team VALUES
('PRD26-ISEA-S', 'ISEA', 'Đội tàu – phương án S', 'SHIP_CREW', 100, 50, 5, 5, 12, '{"CAPTAIN": 1, "DECK_OFFICER": 2, "ENGINE_OFFICER": 2, "DECK_RATING": 4, "ENGINE_RATING": 2, "SAFETY_STAFF": 1}', 'TEAM_TRIP', 60000000, 'DOMESTIC'),
('PRD26-ISEA-M', 'ISEA', 'Đội tàu – phương án M', 'SHIP_CREW', 250, 125, 1, 15, 24, '{"CAPTAIN": 1, "DECK_OFFICER": 4, "ENGINE_OFFICER": 4, "DECK_RATING": 8, "ENGINE_RATING": 5, "SAFETY_STAFF": 2}', 'TEAM_DAY', 21000000, 'DOMESTIC'),
('PRD26-ISEA-L', 'ISEA', 'Đội tàu – phương án L', 'SHIP_CREW', 400, 200, 1, 30, 36, '{"CAPTAIN": 1, "DECK_OFFICER": 6, "ENGINE_OFFICER": 6, "DECK_RATING": 12, "ENGINE_RATING": 8, "SAFETY_STAFF": 3}', 'TEAM_DAY', 30000000, 'DOMESTIC'),
('PRD26-NMS-S', 'NMS', 'Đội tàu – phương án S', 'SHIP_CREW', 100, 50, 1, 7, 12, '{"CAPTAIN": 1, "DECK_OFFICER": 2, "ENGINE_OFFICER": 2, "DECK_RATING": 4, "ENGINE_RATING": 2, "SAFETY_STAFF": 1}', 'TEAM_DAY', 12600000, 'DOMESTIC'),
('PRD26-NMS-M', 'NMS', 'Đội tàu – phương án M', 'SHIP_CREW', 250, 125, 1, 15, 24, '{"CAPTAIN": 1, "DECK_OFFICER": 4, "ENGINE_OFFICER": 4, "DECK_RATING": 8, "ENGINE_RATING": 5, "SAFETY_STAFF": 2}', 'TEAM_DAY', 22000000, 'DOMESTIC'),
('PRD26-NMS-L', 'NMS', 'Đội tàu – phương án L', 'SHIP_CREW', 400, 200, 1, 30, 36, '{"CAPTAIN": 1, "DECK_OFFICER": 6, "ENGINE_OFFICER": 6, "DECK_RATING": 12, "ENGINE_RATING": 8, "SAFETY_STAFF": 3}', 'TEAM_DAY', 31500000, 'DOMESTIC'),
('PRD26-ASHICO-S', 'ASHICO', 'Đội tàu – phương án S', 'SHIP_CREW', 100, 50, 1, 7, 12, '{"CAPTAIN": 1, "DECK_OFFICER": 2, "ENGINE_OFFICER": 2, "DECK_RATING": 4, "ENGINE_RATING": 2, "SAFETY_STAFF": 1}', 'TEAM_DAY', 13200000, 'DOMESTIC'),
('PRD26-ASHICO-M', 'ASHICO', 'Đội tàu – phương án M', 'SHIP_CREW', 250, 125, 1, 15, 24, '{"CAPTAIN": 1, "DECK_OFFICER": 4, "ENGINE_OFFICER": 4, "DECK_RATING": 8, "ENGINE_RATING": 5, "SAFETY_STAFF": 2}', 'TEAM_DAY', 23100000, 'DOMESTIC'),
('PRD26-ASHICO-L', 'ASHICO', 'Đội tàu – phương án L', 'SHIP_CREW', 400, 200, 1, 30, 36, '{"CAPTAIN": 1, "DECK_OFFICER": 6, "ENGINE_OFFICER": 6, "DECK_RATING": 12, "ENGINE_RATING": 8, "SAFETY_STAFF": 3}', 'TEAM_DAY', 33000000, 'DOMESTIC'),
('PRD26-OCSS-S', 'OCSS', 'Đội buồng phòng – phương án S', 'HOUSEKEEPING', 100, 50, 5, 5, 6, '{"HOUSEKEEPING_SUPERVISOR": 1, "HOUSEKEEPING": 4, "LAUNDRY": 1}', 'TEAM_TRIP', 20000000, 'DOMESTIC'),
('PRD26-OCSS-M', 'OCSS', 'Đội buồng phòng – phương án M', 'HOUSEKEEPING', 250, 125, 1, 15, 12, '{"HOUSEKEEPING_SUPERVISOR": 2, "HOUSEKEEPING": 8, "LAUNDRY": 2}', 'TEAM_DAY', 7800000, 'DOMESTIC'),
('PRD26-OCSS-L', 'OCSS', 'Đội buồng phòng – phương án L', 'HOUSEKEEPING', 400, 200, 1, 30, 20, '{"HOUSEKEEPING_SUPERVISOR": 2, "HOUSEKEEPING": 14, "LAUNDRY": 4}', 'TEAM_DAY', 12500000, 'DOMESTIC'),
('PRD26-HTA-S', 'HTA', 'Đội buồng phòng – phương án S', 'HOUSEKEEPING', 100, 50, 1, 7, 6, '{"HOUSEKEEPING_SUPERVISOR": 1, "HOUSEKEEPING": 4, "LAUNDRY": 1}', 'TEAM_DAY', 4200000, 'DOMESTIC'),
('PRD26-HTA-M', 'HTA', 'Đội buồng phòng – phương án M', 'HOUSEKEEPING', 250, 125, 1, 15, 12, '{"HOUSEKEEPING_SUPERVISOR": 2, "HOUSEKEEPING": 8, "LAUNDRY": 2}', 'TEAM_DAY', 8200000, 'DOMESTIC'),
('PRD26-HTA-L', 'HTA', 'Đội buồng phòng – phương án L', 'HOUSEKEEPING', 400, 200, 1, 30, 20, '{"HOUSEKEEPING_SUPERVISOR": 2, "HOUSEKEEPING": 14, "LAUNDRY": 4}', 'TEAM_DAY', 13100000, 'DOMESTIC'),
('PRD26-HKCARE-S', 'HKCARE', 'Đội buồng phòng – phương án S', 'HOUSEKEEPING', 100, 50, 1, 7, 6, '{"HOUSEKEEPING_SUPERVISOR": 1, "HOUSEKEEPING": 4, "LAUNDRY": 1}', 'TEAM_DAY', 4400000, 'DOMESTIC'),
('PRD26-HKCARE-M', 'HKCARE', 'Đội buồng phòng – phương án M', 'HOUSEKEEPING', 250, 125, 1, 15, 12, '{"HOUSEKEEPING_SUPERVISOR": 2, "HOUSEKEEPING": 8, "LAUNDRY": 2}', 'TEAM_DAY', 8600000, 'DOMESTIC'),
('PRD26-HKCARE-L', 'HKCARE', 'Đội buồng phòng – phương án L', 'HOUSEKEEPING', 400, 200, 1, 30, 20, '{"HOUSEKEEPING_SUPERVISOR": 2, "HOUSEKEEPING": 14, "LAUNDRY": 4}', 'TEAM_DAY', 13800000, 'DOMESTIC');
INSERT INTO public."SupplierWorkforceTeam"(team_id,supplier_id,team_code,team_name,team_type,traffic_scope,min_passengers,max_passengers,max_cabins,min_trip_days,max_trip_days,planned_headcount,role_counts,pricing_unit,reference_unit_cost_vnd,evidence,source_url)
SELECT md5('CASMS-TEAM:'||t.code)::uuid,m.supplier_id,t.code,t.name,t.team_type,t.scope,0,t.max_pax,t.max_cabins,t.min_days,t.max_days,t.headcount,t.roles,t.pricing_unit,t.price,'Kịch bản dự toán của CASMS, không phải đội ngũ, định mức hoặc báo giá được nhà cung cấp xác nhận. Không chọn để vận hành trước khi có roster, hợp đồng và định mức thật.',m.url FROM seed_team t JOIN seed_supplier_map m ON m.code=t.supplier_code ON CONFLICT(supplier_id,team_code) DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption)
SELECT 'WORKFORCE_TEAM',t.code,'ESTIMATE',m.url,'Giá và số lượng là phương án dự toán do CASMS xây dựng; website chỉ xác nhận lĩnh vực dịch vụ công khai, không xác nhận đội cụ thể.' FROM seed_team t JOIN seed_supplier_map m ON m.code=t.supplier_code ON CONFLICT DO NOTHING;
-- Three planning scenarios only. No legal minimum manning claim; not usable for approval.
INSERT INTO public."ShipWorkforceRequirement"(requirement_id,requirement_code,traffic_scope,max_service_passengers,min_crew,min_housekeeping,minimum_role_counts,evidence,effective_from)
VALUES
(md5('CASMS-PRD26-REQ-S')::uuid,'PRD26-REQ-S','DOMESTIC',100,12,6,'{"CAPTAIN":1,"DECK_OFFICER":2,"ENGINE_OFFICER":2,"DECK_RATING":4,"ENGINE_RATING":2,"SAFETY_STAFF":1,"HOUSEKEEPING_SUPERVISOR":1,"HOUSEKEEPING":4,"LAUNDRY":1}'::jsonb,'Giả định ngân sách; không phải định biên an toàn. OPS phải thay bằng hồ sơ định biên được duyệt của tàu.','2026-12-07'),
(md5('CASMS-PRD26-REQ-M')::uuid,'PRD26-REQ-M','DOMESTIC',250,24,12,'{"CAPTAIN":1,"DECK_OFFICER":4,"ENGINE_OFFICER":4,"DECK_RATING":8,"ENGINE_RATING":5,"SAFETY_STAFF":2,"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":8,"LAUNDRY":2}'::jsonb,'Giả định ngân sách; không phải định biên an toàn. OPS phải thay bằng hồ sơ định biên được duyệt của tàu.','2026-12-07'),
(md5('CASMS-PRD26-REQ-L')::uuid,'PRD26-REQ-L','DOMESTIC',400,36,20,'{"CAPTAIN":1,"DECK_OFFICER":6,"ENGINE_OFFICER":6,"DECK_RATING":12,"ENGINE_RATING":8,"SAFETY_STAFF":3,"HOUSEKEEPING_SUPERVISOR":2,"HOUSEKEEPING":14,"LAUNDRY":4}'::jsonb,'Giả định ngân sách; không phải định biên an toàn. OPS phải thay bằng hồ sơ định biên được duyệt của tàu.','2026-12-07') ON CONFLICT(requirement_code,revision) DO NOTHING;
-- Enforce the seed's consistency, not actual vessel safety compliance.
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM seed_team t WHERE t.headcount<>(SELECT sum(value::int) FROM jsonb_each_text(t.roles))) THEN RAISE EXCEPTION 'Team reference headcount mismatch'; END IF;
 IF EXISTS(SELECT 1 FROM seed_team t WHERE NOT EXISTS(SELECT 1 FROM public."SupplierWorkforceTeam" x JOIN seed_supplier_map m ON m.supplier_id=x.supplier_id WHERE m.code=t.supplier_code AND x.team_code=t.code)) THEN RAISE EXCEPTION 'Missing workforce team seed'; END IF;
END $$;

-- 8. Supplier-specific menus. Product identity is shared; price belongs to a menu item.
-- Supplier-specific service fulfillment: menu-only, booked service, or both.
ALTER TABLE public."SupplierContractOffering" ADD COLUMN IF NOT EXISTS fulfillment_mode varchar(20) NOT NULL DEFAULT 'SERVICE_ONLY' CHECK(fulfillment_mode IN ('SERVICE_ONLY','MENU_ONLY','HYBRID'));
-- New schema contract for BE: activate only after verified supplier, signed active contract,
-- matching service offering, approved menu prices, and actual station/placement checks.
CREATE TABLE IF NOT EXISTS public."SupplierMenu" (
 menu_id uuid PRIMARY KEY DEFAULT gen_random_uuid(), supplier_id uuid NOT NULL REFERENCES public."Supplier"(supplier_id),
 offering_id uuid REFERENCES public."SupplierContractOffering"(offering_id), service_id uuid NOT NULL REFERENCES public."Service"(service_id),
 menu_code varchar(80) NOT NULL, menu_name varchar(200) NOT NULL, version bigint NOT NULL DEFAULT 1 CHECK(version>0),
 status varchar(20) NOT NULL DEFAULT 'ESTIMATE' CHECK(status IN ('ESTIMATE','DRAFT','ACTIVE','RETIRED')),
 effective_from date NOT NULL, effective_to date, evidence text NOT NULL CHECK(btrim(evidence)<>''),
 created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(supplier_id,menu_code,version),
 CHECK(effective_to IS NULL OR effective_to>effective_from),CHECK(status<>'ACTIVE' OR offering_id IS NOT NULL)
);
CREATE TABLE IF NOT EXISTS public."SupplierMenuItem" (
 menu_item_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),menu_id uuid NOT NULL REFERENCES public."SupplierMenu"(menu_id),
 product_id uuid NOT NULL REFERENCES public."Product"(product_id), item_code varchar(80) NOT NULL,
 display_name varchar(200) NOT NULL, portion_description varchar(250) NOT NULL, unit_code varchar(30) NOT NULL,
 unit_cost_vnd numeric(19,0) NOT NULL CHECK(unit_cost_vnd>=0), reference_sale_price_vnd numeric(19,0) NOT NULL CHECK(reference_sale_price_vnd>0),
 currency char(3) NOT NULL DEFAULT 'VND' CHECK(currency='VND'),tax_code varchar(80),tax_included boolean NOT NULL DEFAULT false,
 enabled boolean NOT NULL DEFAULT true, evidence text NOT NULL CHECK(btrim(evidence)<>''),
 UNIQUE(menu_id,item_code),CHECK(btrim(portion_description)<>''),CHECK(btrim(unit_code)<>'')
);
CREATE INDEX IF NOT EXISTS supplier_menu_item_product_idx ON public."SupplierMenuItem"(product_id);
CREATE INDEX IF NOT EXISTS supplier_menu_offering_idx ON public."SupplierMenu"(offering_id);
-- Draft selection per service-supply occurrence. Approved price/identity is captured in CruisePlanReview.snapshot.menuPricesV3.
CREATE TABLE IF NOT EXISTS public."CruiseSupplierMenuItem" (
 selection_id uuid PRIMARY KEY DEFAULT gen_random_uuid(), supply_assignment_id uuid NOT NULL REFERENCES public."CruiseSupplyAssignment"(assignment_id),
 menu_item_id uuid NOT NULL REFERENCES public."SupplierMenuItem"(menu_item_id), proposed_sale_amount_vnd numeric(19,0) NOT NULL CHECK(proposed_sale_amount_vnd>0),
 unit_cost_snapshot_vnd numeric(19,0) NOT NULL CHECK(unit_cost_snapshot_vnd>=0), menu_version_snapshot bigint NOT NULL CHECK(menu_version_snapshot>0),
 proposed_sale_reason text, planned_quantity integer CHECK(planned_quantity>=0), stock_limit integer CHECK(stock_limit>=0),
 revision bigint NOT NULL DEFAULT 1 CHECK(revision>0), status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','CONFIRMED','CANCELLED')),
 UNIQUE(supply_assignment_id,menu_item_id),CHECK(proposed_sale_reason IS NULL OR btrim(proposed_sale_reason)<>'')
);
-- Keep one sale/ledger/invoice path; products do not create fictitious ServiceRequest records.
-- Existing service rows are untouched. PRODUCT sales require an approved menu selection and a snapshot.
ALTER TABLE public."PosSale" ADD COLUMN IF NOT EXISTS sale_kind varchar(15) NOT NULL DEFAULT 'SERVICE',
 ADD COLUMN IF NOT EXISTS product_id uuid REFERENCES public."Product"(product_id),
 ADD COLUMN IF NOT EXISTS menu_item_selection_id uuid REFERENCES public."CruiseSupplierMenuItem"(selection_id),
 ADD COLUMN IF NOT EXISTS menu_item_snapshot jsonb;
ALTER TABLE public."PosSale" ALTER COLUMN service_id DROP NOT NULL, ALTER COLUMN service_request_id DROP NOT NULL;
DO $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM pg_constraint WHERE conrelid='public."PosSale"'::regclass AND conname='pos_sale_kind_v3_check') THEN
 ALTER TABLE public."PosSale" ADD CONSTRAINT pos_sale_kind_v3_check CHECK (
 (sale_kind='SERVICE' AND service_id IS NOT NULL AND product_id IS NULL AND menu_item_selection_id IS NULL AND menu_item_snapshot IS NULL)
 OR (sale_kind='PRODUCT' AND service_id IS NULL AND service_request_id IS NULL AND product_id IS NOT NULL AND menu_item_selection_id IS NOT NULL AND menu_item_snapshot IS NOT NULL AND jsonb_typeof(menu_item_snapshot)='object'));
 END IF;
END $$;
CREATE INDEX IF NOT EXISTS pos_sale_menu_selection_idx ON public."PosSale"(menu_item_selection_id);
-- Candidate menus are procurement estimates, not actual menus or signed prices of named companies.
CREATE TEMP TABLE seed_menu(code text PRIMARY KEY,supplier_code text,service_code text,menu_name text,source_url text) ON COMMIT DROP;
INSERT INTO seed_menu VALUES
('PRD26-STAR-CAFE', 'STAR', 'OP-SVC-007', 'Quầy đồ uống và bánh – phương án A', 'https://stargategroup.vn/'),
('PRD26-HPT-CAFE', 'HPT', 'OP-SVC-007', 'Quầy đồ uống và bánh – phương án B', 'https://www.thanhconghpt.com/'),
('PRD26-COOP-RETAIL', 'COOP', 'OP-SVC-033', 'Quầy hàng tiện ích và lưu niệm – phương án A', 'https://saigonco-op.com.vn/hoat-dong/ban-le'),
('PRD26-MMVN-RETAIL', 'MMVN', 'OP-SVC-033', 'Quầy hàng tiện ích và lưu niệm – phương án B', 'https://mmvietnam.com/en/about-company/'),
('PRD26-LAV-PHOTO', 'LAV', 'MD-SVC-027', 'Ảnh và sản phẩm lưu niệm – phương án tham chiếu', 'https://lavenderstudio.com.vn/bao-gia-chup-hinh-san-pham/');
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,service_id,menu_code,menu_name,version,status,effective_from,evidence)
SELECT md5('CASMS-PRD26-MENU:'||v.code)::uuid,m.supplier_id,NULL,s.service_id,v.code,v.menu_name,1,'ESTIMATE',DATE '2026-12-07','Phương án thu mua CASMS, không phải menu/báo giá công bố của đối tác. Cần hợp đồng và xác minh phục vụ trên tàu. Nguồn danh tính: '||v.source_url
FROM seed_menu v JOIN seed_supplier_map m ON m.code=v.supplier_code JOIN public."Service" s ON s.service_code=v.service_code ON CONFLICT(supplier_id,menu_code,version) DO NOTHING;
DO $$ BEGIN IF EXISTS(SELECT 1 FROM seed_menu v WHERE NOT EXISTS(SELECT 1 FROM public."SupplierMenu" m JOIN seed_supplier_map x ON x.supplier_id=m.supplier_id WHERE x.code=v.supplier_code AND m.menu_code=v.code AND m.version=1)) THEN RAISE EXCEPTION 'Menu supplier or service reference missing'; END IF; END $$;
CREATE TEMP TABLE seed_menu_item(menu_code text,item_code text,product_code text,name text,portion text,unit text,unit_cost numeric,sale_price numeric,PRIMARY KEY(menu_code,item_code)) ON COMMIT DROP;
INSERT INTO seed_menu_item VALUES
('PRD26-STAR-CAFE', 'STAR-OP-PROD-001', 'OP-PROD-001', 'Nước suối 500ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 13000, 25000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-001', 'OP-PROD-001', 'Nước suối 500ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 14000, 30000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-002', 'OP-PROD-002', 'Nước suối 1.5L', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 23000, 45000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-002', 'OP-PROD-002', 'Nước suối 1.5L', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 55000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-003', 'OP-PROD-003', 'Nước khoáng có ga 330ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-003', 'OP-PROD-003', 'Nước khoáng có ga 330ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 65000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-004', 'OP-PROD-004', 'Nước dừa 330ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-004', 'OP-PROD-004', 'Nước dừa 330ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 65000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-005', 'OP-PROD-005', 'Nước cam 250ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 34000, 65000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-005', 'OP-PROD-005', 'Nước cam 250ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 38000, 75000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-006', 'OP-PROD-006', 'Nước táo 250ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 31000, 60000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-006', 'OP-PROD-006', 'Nước táo 250ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 35000, 70000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-007', 'OP-PROD-007', 'Trà xanh chai 450ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 23000, 45000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-007', 'OP-PROD-007', 'Trà xanh chai 450ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 55000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-008', 'OP-PROD-008', 'Trà đào 330ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-008', 'OP-PROD-008', 'Trà đào 330ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 65000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-009', 'OP-PROD-009', 'Nước chanh 330ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 50000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-009', 'OP-PROD-009', 'Nước chanh 330ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 60000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-010', 'OP-PROD-010', 'Sữa tươi 180ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 18000, 35000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-010', 'OP-PROD-010', 'Sữa tươi 180ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 20000, 40000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-011', 'OP-PROD-011', 'Espresso', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 25000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-011', 'OP-PROD-011', 'Espresso', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 32000, 70000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-012', 'OP-PROD-012', 'Americano', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 31000, 60000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-012', 'OP-PROD-012', 'Americano', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 35000, 70000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-013', 'OP-PROD-013', 'Cappuccino', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 39000, 75000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-013', 'OP-PROD-013', 'Cappuccino', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 44000, 90000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-014', 'OP-PROD-014', 'Latte', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 39000, 75000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-014', 'OP-PROD-014', 'Latte', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 44000, 90000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-015', 'OP-PROD-015', 'Bạc xỉu', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 34000, 65000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-015', 'OP-PROD-015', 'Bạc xỉu', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 38000, 75000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-016', 'OP-PROD-016', 'Cà phê sữa đá', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 31000, 60000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-016', 'OP-PROD-016', 'Cà phê sữa đá', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 35000, 70000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-017', 'OP-PROD-017', 'Cold brew', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 44000, 85000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-017', 'OP-PROD-017', 'Cold brew', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 49000, 100000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-018', 'OP-PROD-018', 'Trà sen', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 29000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-018', 'OP-PROD-018', 'Trà sen', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 32000, 65000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-019', 'OP-PROD-019', 'Trà gừng', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 26000, 50000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-019', 'OP-PROD-019', 'Trà gừng', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 29000, 60000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-020', 'OP-PROD-020', 'Chocolate nóng', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 39000, 75000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-020', 'OP-PROD-020', 'Chocolate nóng', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 44000, 90000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-021', 'OP-PROD-021', 'Hạt điều 50g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-021', 'OP-PROD-021', 'Hạt điều 50g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 65000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-022', 'OP-PROD-022', 'Hạnh nhân 50g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 34000, 65000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-022', 'OP-PROD-022', 'Hạnh nhân 50g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 38000, 75000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-023', 'OP-PROD-023', 'Xoài sấy 60g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 31000, 60000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-023', 'OP-PROD-023', 'Xoài sấy 60g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 35000, 70000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-024', 'OP-PROD-024', 'Chuối sấy 60g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 23000, 45000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-024', 'OP-PROD-024', 'Chuối sấy 60g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 55000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-025', 'OP-PROD-025', 'Bánh quy bơ 80g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 23000, 45000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-025', 'OP-PROD-025', 'Bánh quy bơ 80g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 55000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-026', 'OP-PROD-026', 'Bánh gạo 60g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 18000, 35000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-026', 'OP-PROD-026', 'Bánh gạo 60g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 20000, 40000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-027', 'OP-PROD-027', 'Khoai tây lát 60g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 23000, 45000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-027', 'OP-PROD-027', 'Khoai tây lát 60g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 55000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-028', 'OP-PROD-028', 'Socola đen 40g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-028', 'OP-PROD-028', 'Socola đen 40g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 65000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-029', 'OP-PROD-029', 'Thanh ngũ cốc 30g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 18000, 35000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-029', 'OP-PROD-029', 'Thanh ngũ cốc 30g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 20000, 40000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-030', 'OP-PROD-030', 'Trái cây cắt phần', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 34000, 65000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-030', 'OP-PROD-030', 'Trái cây cắt phần', 'Một ly tiêu chuẩn; dung tích xác nhận theo hợp đồng', 'CUP', 38000, 75000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-031', 'OP-PROD-031', 'Croissant bơ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-031', 'OP-PROD-031', 'Croissant bơ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 65000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-032', 'OP-PROD-032', 'Bánh mì socola', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 34000, 65000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-032', 'OP-PROD-032', 'Bánh mì socola', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 38000, 75000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-033', 'OP-PROD-033', 'Muffin việt quất', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 55000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-033', 'OP-PROD-033', 'Muffin việt quất', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 65000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-034', 'OP-PROD-034', 'Muffin chuối', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 50000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-034', 'OP-PROD-034', 'Muffin chuối', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 60000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-035', 'OP-PROD-035', 'Bánh mì kẹp gà', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 49000, 95000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-035', 'OP-PROD-035', 'Bánh mì kẹp gà', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 55000, 110000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-036', 'OP-PROD-036', 'Bánh mì kẹp rau', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 42000, 80000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-036', 'OP-PROD-036', 'Bánh mì kẹp rau', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 46000, 95000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-037', 'OP-PROD-037', 'Bánh bông lan', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 50000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-037', 'OP-PROD-037', 'Bánh bông lan', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 29000, 60000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-038', 'OP-PROD-038', 'Bánh tart trứng', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 23000, 45000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-038', 'OP-PROD-038', 'Bánh tart trứng', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 26000, 55000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-039', 'OP-PROD-039', 'Bánh tart trái cây', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 39000, 75000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-039', 'OP-PROD-039', 'Bánh tart trái cây', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 44000, 90000),
('PRD26-STAR-CAFE', 'STAR-OP-PROD-040', 'OP-PROD-040', 'Bánh cuộn quế', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 31000, 60000),
('PRD26-HPT-CAFE', 'HPT-OP-PROD-040', 'OP-PROD-040', 'Bánh cuộn quế', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 35000, 70000),
('PRD26-COOP-RETAIL', 'COOP-MD-PROD-001', 'MD-PROD-001', 'Sổ tay hành trình', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 56000, 95000),
('PRD26-MMVN-RETAIL', 'MMVN-MD-PROD-001', 'MD-PROD-001', 'Sổ tay hành trình', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 53000, 105000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-042', 'OP-PROD-042', 'Nam châm Hạ Long', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 38000, 65000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-042', 'OP-PROD-042', 'Nam châm Hạ Long', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 36000, 70000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-043', 'OP-PROD-043', 'Nam châm Hội An', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 38000, 65000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-043', 'OP-PROD-043', 'Nam châm Hội An', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 36000, 70000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-044', 'OP-PROD-044', 'Bưu thiếp biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 15000, 25000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-044', 'OP-PROD-044', 'Bưu thiếp biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 14000, 25000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-045', 'OP-PROD-045', 'Móc khóa mỏ neo', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 44000, 75000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-045', 'OP-PROD-045', 'Móc khóa mỏ neo', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 42000, 80000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-046', 'OP-PROD-046', 'Mô hình tàu nhỏ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 148000, 250000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-046', 'OP-PROD-046', 'Mô hình tàu nhỏ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 140000, 270000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-047', 'OP-PROD-047', 'Túi vải du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 88000, 150000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-047', 'OP-PROD-047', 'Túi vải du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 84000, 160000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-048', 'OP-PROD-048', 'Bình nước lưu niệm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 130000, 220000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-048', 'OP-PROD-048', 'Bình nước lưu niệm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 123000, 240000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-049', 'OP-PROD-049', 'Huy hiệu du thuyền', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 38000, 65000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-049', 'OP-PROD-049', 'Huy hiệu du thuyền', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 36000, 70000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-050', 'OP-PROD-050', 'Khung ảnh lưu niệm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 106000, 180000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-050', 'OP-PROD-050', 'Khung ảnh lưu niệm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 101000, 195000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-051', 'OP-PROD-051', 'Túi chống nước điện thoại', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 71000, 120000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-051', 'OP-PROD-051', 'Túi chống nước điện thoại', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 67000, 130000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-052', 'OP-PROD-052', 'Thẻ hành lý', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 47000, 80000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-052', 'OP-PROD-052', 'Thẻ hành lý', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 45000, 85000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-053', 'OP-PROD-053', 'Khóa vali', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 83000, 140000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-053', 'OP-PROD-053', 'Khóa vali', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 78000, 150000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-054', 'OP-PROD-054', 'Gối cổ du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 130000, 220000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-054', 'OP-PROD-054', 'Gối cổ du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 123000, 240000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-055', 'OP-PROD-055', 'Bịt mắt ngủ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 53000, 90000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-055', 'OP-PROD-055', 'Bịt mắt ngủ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 50000, 95000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-056', 'OP-PROD-056', 'Nút tai', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 27000, 45000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-056', 'OP-PROD-056', 'Nút tai', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 25000, 50000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-057', 'OP-PROD-057', 'Túi đựng hộ chiếu', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 94000, 160000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-057', 'OP-PROD-057', 'Túi đựng hộ chiếu', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 90000, 175000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-058', 'OP-PROD-058', 'Túi đựng mỹ phẩm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 94000, 160000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-058', 'OP-PROD-058', 'Túi đựng mỹ phẩm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 90000, 175000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-059', 'OP-PROD-059', 'Áo mưa gấp gọn', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 65000, 110000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-059', 'OP-PROD-059', 'Áo mưa gấp gọn', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 62000, 120000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-060', 'OP-PROD-060', 'Ô gấp', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 106000, 180000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-060', 'OP-PROD-060', 'Ô gấp', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 101000, 195000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-061', 'OP-PROD-061', 'Nón rộng vành', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 130000, 220000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-061', 'OP-PROD-061', 'Nón rộng vành', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 123000, 240000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-062', 'OP-PROD-062', 'Nón lưỡi trai', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 94000, 160000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-062', 'OP-PROD-062', 'Nón lưỡi trai', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 90000, 175000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-063', 'OP-PROD-063', 'Kính râm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 148000, 250000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-063', 'OP-PROD-063', 'Kính râm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 140000, 270000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-064', 'OP-PROD-064', 'Khăn biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 142000, 240000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-064', 'OP-PROD-064', 'Khăn biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 134000, 260000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-065', 'OP-PROD-065', 'Dép đi biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 106000, 180000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-065', 'OP-PROD-065', 'Dép đi biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 101000, 195000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-066', 'OP-PROD-066', 'Túi biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 118000, 200000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-066', 'OP-PROD-066', 'Túi biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 112000, 215000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-067', 'OP-PROD-067', 'Túi khô 5L', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 130000, 220000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-067', 'OP-PROD-067', 'Túi khô 5L', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 123000, 240000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-068', 'OP-PROD-068', 'Túi khô 10L', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 177000, 300000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-068', 'OP-PROD-068', 'Túi khô 10L', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 168000, 325000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-069', 'OP-PROD-069', 'Kính bơi', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 106000, 180000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-069', 'OP-PROD-069', 'Kính bơi', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 101000, 195000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-070', 'OP-PROD-070', 'Mũ bơi', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 53000, 90000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-070', 'OP-PROD-070', 'Mũ bơi', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 50000, 95000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-071', 'OP-PROD-071', 'Bàn chải du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 21000, 35000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-071', 'OP-PROD-071', 'Bàn chải du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 20000, 40000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-072', 'OP-PROD-072', 'Kem đánh răng 30g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 24000, 40000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-072', 'OP-PROD-072', 'Kem đánh răng 30g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 22000, 45000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-073', 'OP-PROD-073', 'Dầu gội 50ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 55000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-073', 'OP-PROD-073', 'Dầu gội 50ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 31000, 60000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-074', 'OP-PROD-074', 'Sữa tắm 50ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 55000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-074', 'OP-PROD-074', 'Sữa tắm 50ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 31000, 60000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-075', 'OP-PROD-075', 'Kem dưỡng tay 30ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 53000, 90000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-075', 'OP-PROD-075', 'Kem dưỡng tay 30ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 50000, 95000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-076', 'OP-PROD-076', 'Son dưỡng môi', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 50000, 85000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-076', 'OP-PROD-076', 'Son dưỡng môi', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 48000, 90000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-077', 'OP-PROD-077', 'Kem chống nắng 50ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 130000, 220000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-077', 'OP-PROD-077', 'Kem chống nắng 50ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 123000, 240000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-078', 'OP-PROD-078', 'Khăn giấy bỏ túi', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 15000, 25000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-078', 'OP-PROD-078', 'Khăn giấy bỏ túi', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 14000, 25000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-079', 'OP-PROD-079', 'Khăn ướt 10 miếng', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 21000, 35000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-079', 'OP-PROD-079', 'Khăn ướt 10 miếng', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 20000, 40000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-080', 'OP-PROD-080', 'Lược gấp', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 27000, 45000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-080', 'OP-PROD-080', 'Lược gấp', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 25000, 50000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-081', 'OP-PROD-081', 'Bộ bút màu 12 cây', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 44000, 75000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-081', 'OP-PROD-081', 'Bộ bút màu 12 cây', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 42000, 80000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-082', 'OP-PROD-082', 'Sách tô màu biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 38000, 65000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-082', 'OP-PROD-082', 'Sách tô màu biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 36000, 70000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-083', 'OP-PROD-083', 'Bộ xếp hình 100 mảnh', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 94000, 160000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-083', 'OP-PROD-083', 'Bộ xếp hình 100 mảnh', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 90000, 175000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-084', 'OP-PROD-084', 'Bộ bài màu', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 71000, 120000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-084', 'OP-PROD-084', 'Bộ bài màu', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 67000, 130000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-085', 'OP-PROD-085', 'Bộ cờ cá ngựa', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 88000, 150000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-085', 'OP-PROD-085', 'Bộ cờ cá ngựa', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 84000, 160000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-086', 'OP-PROD-086', 'Bộ domino', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 77000, 130000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-086', 'OP-PROD-086', 'Bộ domino', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 73000, 140000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-087', 'OP-PROD-087', 'Giấy gấp origami', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 55000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-087', 'OP-PROD-087', 'Giấy gấp origami', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 31000, 60000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-088', 'OP-PROD-088', 'Sổ vẽ A5', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 44000, 75000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-088', 'OP-PROD-088', 'Sổ vẽ A5', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 42000, 80000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-089', 'OP-PROD-089', 'Bộ sticker biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 27000, 45000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-089', 'OP-PROD-089', 'Bộ sticker biển', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 25000, 50000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-090', 'OP-PROD-090', 'Gấu bông cá heo', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 130000, 220000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-090', 'OP-PROD-090', 'Gấu bông cá heo', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 123000, 240000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-091', 'OP-PROD-091', 'Ảnh in 10x15', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 38000, 90000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-092', 'OP-PROD-092', 'Ảnh in 13x18', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 48000, 110000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-093', 'OP-PROD-093', 'Ảnh in 20x30', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 86000, 200000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-094', 'OP-PROD-094', 'Khung ảnh 10x15', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 58000, 130000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-095', 'OP-PROD-095', 'Khung ảnh 13x18', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 72000, 165000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-096', 'OP-PROD-096', 'Album 20 ảnh', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 144000, 330000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-097', 'OP-PROD-097', 'Album 40 ảnh', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 216000, 495000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-098', 'OP-PROD-098', 'Ảnh kỹ thuật số đơn', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 58000, 130000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-099', 'OP-PROD-099', 'Bộ 5 ảnh kỹ thuật số', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 216000, 495000),
('PRD26-LAV-PHOTO', 'LAV-OP-PROD-100', 'OP-PROD-100', 'Bộ 10 ảnh kỹ thuật số', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 384000, 880000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-101', 'OP-PROD-101', 'Mặt nạ dưỡng ẩm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 50000, 85000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-101', 'OP-PROD-101', 'Mặt nạ dưỡng ẩm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 48000, 90000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-102', 'OP-PROD-102', 'Dầu massage 30ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 88000, 150000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-102', 'OP-PROD-102', 'Dầu massage 30ml', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 84000, 160000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-103', 'OP-PROD-103', 'Muối tắm 100g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 71000, 120000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-103', 'OP-PROD-103', 'Muối tắm 100g', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 67000, 130000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-104', 'OP-PROD-104', 'Bọt biển tắm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 32000, 55000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-104', 'OP-PROD-104', 'Bọt biển tắm', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 31000, 60000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-105', 'OP-PROD-105', 'Băng đô spa', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 44000, 75000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-105', 'OP-PROD-105', 'Băng đô spa', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 42000, 80000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-106', 'OP-PROD-106', 'Khăn mặt cotton', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 50000, 85000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-106', 'OP-PROD-106', 'Khăn mặt cotton', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 48000, 90000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-107', 'OP-PROD-107', 'Bóng massage', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 65000, 110000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-107', 'OP-PROD-107', 'Bóng massage', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 62000, 120000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-108', 'OP-PROD-108', 'Dây kháng lực nhẹ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 88000, 150000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-108', 'OP-PROD-108', 'Dây kháng lực nhẹ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 84000, 160000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-109', 'OP-PROD-109', 'Dây kháng lực vừa', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 100000, 170000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-109', 'OP-PROD-109', 'Dây kháng lực vừa', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 95000, 185000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-110', 'OP-PROD-110', 'Bình lắc thể thao', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 106000, 180000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-110', 'OP-PROD-110', 'Bình lắc thể thao', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 101000, 195000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-111', 'OP-PROD-111', 'Cáp USB-C 1m', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 94000, 160000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-111', 'OP-PROD-111', 'Cáp USB-C 1m', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 90000, 175000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-112', 'OP-PROD-112', 'Cáp USB-A to C', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 83000, 140000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-112', 'OP-PROD-112', 'Cáp USB-A to C', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 78000, 150000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-113', 'OP-PROD-113', 'Bộ sạc USB-C 20W', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 189000, 320000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-113', 'OP-PROD-113', 'Bộ sạc USB-C 20W', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 179000, 345000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-114', 'OP-PROD-114', 'Đầu chuyển du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 165000, 280000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-114', 'OP-PROD-114', 'Đầu chuyển du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 157000, 300000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-115', 'OP-PROD-115', 'Túi đựng cáp', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 59000, 100000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-115', 'OP-PROD-115', 'Túi đựng cáp', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 56000, 110000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-116', 'OP-PROD-116', 'Giá đỡ điện thoại', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 77000, 130000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-116', 'OP-PROD-116', 'Giá đỡ điện thoại', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 73000, 140000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-117', 'OP-PROD-117', 'Dây đeo điện thoại', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 47000, 80000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-117', 'OP-PROD-117', 'Dây đeo điện thoại', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 45000, 85000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-118', 'OP-PROD-118', 'Túi đựng kính', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 53000, 90000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-118', 'OP-PROD-118', 'Túi đựng kính', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 50000, 95000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-119', 'OP-PROD-119', 'Túi đựng thẻ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 59000, 100000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-119', 'OP-PROD-119', 'Túi đựng thẻ', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 56000, 110000),
('PRD26-COOP-RETAIL', 'COOP-OP-PROD-120', 'OP-PROD-120', 'Bút bi du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 27000, 45000),
('PRD26-MMVN-RETAIL', 'MMVN-OP-PROD-120', 'OP-PROD-120', 'Bút bi du lịch', 'Một đơn vị theo tên và quy cách mặt hàng', 'ITEM', 25000, 50000);
INSERT INTO public."SupplierMenuItem"(menu_item_id,menu_id,product_id,item_code,display_name,portion_description,unit_code,unit_cost_vnd,reference_sale_price_vnd,evidence)
SELECT md5('CASMS-PRD26-MENUITEM:'||v.menu_code||':'||v.item_code)::uuid,m.menu_id,p.product_id,v.item_code,v.name,v.portion,v.unit,v.unit_cost,v.sale_price,'Ước tính giá vốn/giá bán CASMS; chưa gồm thuế; không phải báo giá của doanh nghiệp.'
FROM seed_menu_item v JOIN seed_menu n ON n.code=v.menu_code JOIN seed_supplier_map x ON x.code=n.supplier_code JOIN public."SupplierMenu" m ON m.supplier_id=x.supplier_id AND m.menu_code=v.menu_code AND m.version=1 AND m.status='ESTIMATE' JOIN public."Product" p ON p.product_code=v.product_code
ON CONFLICT(menu_id,item_code) DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption)
SELECT 'SUPPLIER_MENU',v.code,'ESTIMATE',v.source_url,'Giá và danh sách mặt hàng là phương án dự toán CASMS; không phải menu công bố.' FROM seed_menu v ON CONFLICT DO NOTHING;
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM seed_menu_item v WHERE NOT EXISTS (SELECT 1 FROM public."Product" p WHERE p.product_code=v.product_code)) THEN RAISE EXCEPTION 'Menu product reference missing'; END IF;
 IF EXISTS(SELECT 1 FROM seed_product v WHERE NOT EXISTS(SELECT 1 FROM seed_menu_item i WHERE i.product_code=v.code)) THEN RAISE EXCEPTION 'Reference product missing from proposed menus'; END IF;
 IF EXISTS(SELECT 1 FROM seed_menu_item WHERE unit_cost>sale_price) THEN RAISE EXCEPTION 'Menu estimate below cost'; END IF;
END $$;
-- Same product may have distinct prices across suppliers. No global Product price override.
SELECT p.product_code,p.product_name,s.supplier_name,m.menu_code,i.unit_cost_vnd,i.reference_sale_price_vnd,m.status
FROM public."SupplierMenuItem" i JOIN public."SupplierMenu" m USING(menu_id) JOIN public."Supplier" s USING(supplier_id) JOIN public."Product" p USING(product_id)
WHERE p.product_code='OP-PROD-011' AND m.menu_code IN ('PRD26-STAR-CAFE','PRD26-HPT-CAFE') ORDER BY m.menu_code;

-- 9. Clean demonstrably fake, unreferenced master rows. No CASCADE; retain referenced rows.
-- The helper checks ALL declared incoming FKs, including CASCADE/SET NULL, and serialized
-- snapshots. If an unusual/composite FK appears, retain the candidate conservatively.
CREATE TEMP TABLE cleanup_candidate(entity text,id_column text,code_column text,id uuid,code text) ON COMMIT DROP;
INSERT INTO cleanup_candidate SELECT 'Service','service_id','service_code',service_id,service_code FROM public."Service" WHERE service_code ILIKE 'DEMO-%';
INSERT INTO cleanup_candidate SELECT 'Product','product_id','product_code',product_id,product_code FROM public."Product" WHERE product_code ILIKE 'DEMO-%';
INSERT INTO cleanup_candidate SELECT 'TourPackage','tour_package_id','package_code',tour_package_id,package_code FROM public."TourPackage" WHERE package_code ILIKE 'DEMO-%' AND owner_cruise_id IS NULL;
INSERT INTO cleanup_candidate SELECT 'ShoreExcursion','shore_excursion_id','excursion_code',shore_excursion_id,excursion_code FROM public."ShoreExcursion" WHERE excursion_code ILIKE 'DEMO-%' AND definition_status IN ('DRAFT','INACTIVE') AND status IN ('PLANNED','CANCELLED') AND cruise_stop_id IS NULL AND source_excursion_id IS NULL;
INSERT INTO cleanup_candidate SELECT 'OnboardActivity','onboard_activity_id','activity_code',onboard_activity_id,activity_code FROM public."OnboardActivity" WHERE activity_code ILIKE 'DEMO-%' AND status IN ('PLANNED','CANCELLED') AND catalog_entry AND cruise_id IS NULL AND source_activity_id IS NULL;
CREATE TEMP TABLE cleanup_result(entity text,code text,action text,reason text) ON COMMIT DROP;
DO $$
DECLARE r record; fk record; col record; hit boolean; blocked text; parent_oid oid; parent_att smallint; deleted_count int;
BEGIN
 FOR r IN SELECT * FROM cleanup_candidate ORDER BY entity,code LOOP
  EXECUTE format('SELECT 1 FROM public.%I WHERE %I=$1 AND %I=$2 FOR UPDATE',r.entity,r.id_column,r.code_column) USING r.id,r.code;
  parent_oid:=to_regclass(format('public.%I',r.entity));
  SELECT attnum INTO parent_att FROM pg_attribute WHERE attrelid=parent_oid AND attname=r.id_column;
  blocked:=NULL;
  FOR fk IN SELECT c.conrelid,c.conkey,c.confkey,c.conname,a.attname FROM pg_constraint c LEFT JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=c.conkey[1] WHERE c.contype='f' AND c.confrelid=parent_oid LOOP
   IF array_length(fk.conkey,1)<>1 OR fk.confkey[1]<>parent_att THEN blocked:='Composite/non-ID FK: '||fk.conname;EXIT; END IF;
   EXECUTE format('SELECT EXISTS (SELECT 1 FROM %s WHERE %I=$1)',fk.conrelid::regclass,fk.attname) INTO hit USING r.id;
   IF hit THEN blocked:='Referenced by '||fk.conrelid::regclass::text;EXIT; END IF;
  END LOOP;
  IF blocked IS NULL THEN
   FOR col IN SELECT table_schema,table_name,column_name FROM information_schema.columns WHERE table_schema='public' AND udt_name='uuid' AND (table_name<>r.entity OR column_name<>r.id_column) AND column_name ~* '(source|reference|product|service|activity|excursion|package).*id$' LOOP
    EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I.%I WHERE %I=$1)',col.table_schema,col.table_name,col.column_name) INTO hit USING r.id;
    IF hit THEN blocked:='UUID reference in '||col.table_name||'.'||col.column_name;EXIT; END IF;
   END LOOP;
  END IF;
  IF blocked IS NULL THEN
   FOR col IN SELECT table_schema,table_name,column_name FROM information_schema.columns WHERE table_schema='public' AND (udt_name IN ('json','jsonb') OR (data_type IN ('text','character varying') AND column_name ~* '(snapshot|payload|evidence)')) LOOP
    EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I.%I WHERE strpos(lower(%I::text),lower($1))>0 OR strpos(lower(%I::text),lower($2))>0)',col.table_schema,col.table_name,col.column_name,col.column_name) INTO hit USING r.id::text,r.code;
    IF hit THEN blocked:='Serialized evidence in '||col.table_name||'.'||col.column_name;EXIT; END IF;
   END LOOP;
  END IF;
  IF blocked IS NOT NULL THEN INSERT INTO cleanup_result VALUES(r.entity,r.code,'RETAIN','History/dependency: '||blocked); CONTINUE; END IF;
  BEGIN
   EXECUTE format('DELETE FROM public.%I WHERE %I=$1 AND %I=$2',r.entity,r.id_column,r.code_column) USING r.id,r.code;
   GET DIAGNOSTICS deleted_count=ROW_COUNT;
   IF deleted_count=1 THEN
    DELETE FROM public."CatalogTranslation" WHERE entity_code=r.code AND entity_kind=CASE r.entity WHEN 'Service' THEN 'SERVICE' WHEN 'TourPackage' THEN 'PACKAGE' WHEN 'ShoreExcursion' THEN 'SHORE_TOUR' WHEN 'OnboardActivity' THEN 'ACTIVITY' ELSE '__NONE__' END;
    INSERT INTO cleanup_result VALUES(r.entity,r.code,'DELETE','Explicit DEMO code, no declared or detected snapshot reference');
   ELSE INSERT INTO cleanup_result VALUES(r.entity,r.code,'RETAIN','Concurrent change or already removed'); END IF;
  EXCEPTION WHEN foreign_key_violation OR check_violation OR restrict_violation THEN
   INSERT INTO cleanup_result VALUES(r.entity,r.code,'RETAIN','Database constraint prevented deletion');
  END;
 END LOOP;
END $$;
-- No automatic deletion of suppliers, persons, fleet, policies, tax rules, or transactional records.
-- Keep current verified rates, published legal terms, port geography, and signed commercial snapshots.

-- 10. Import report. Missing exact source data is visible, never concealed with fake values.
SELECT 'service_seed_rows' AS metric,count(*) AS amount FROM seed_service UNION ALL SELECT 'activity_seed_rows',count(*) FROM seed_activity UNION ALL SELECT 'product_seed_rows',count(*) FROM seed_product UNION ALL SELECT 'shore_seed_rows',count(*) FROM seed_shore UNION ALL SELECT 'public_supplier_candidates',count(*) FROM seed_supplier_map UNION ALL SELECT 'workforce_reference_profiles',count(*) FROM seed_team;
SELECT * FROM cleanup_result ORDER BY entity,code;
SELECT v.code,v.port_code,v.destination_name,'MISSING_OR_AMBIGUOUS_CANONICAL_RELATION' AS blocker FROM seed_shore v WHERE NOT EXISTS(SELECT 1 FROM public."ShoreExcursion" e WHERE e.excursion_code=v.code AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL);
SELECT team_code,team_name,planned_headcount,pricing_unit,reference_unit_cost_vnd,status FROM public."SupplierWorkforceTeam" WHERE team_code LIKE 'PRD26-%' ORDER BY team_code;

SELECT 'menu_reference_profiles' AS metric,count(*) AS amount FROM seed_menu UNION ALL SELECT 'menu_item_reference_rows',count(*) FROM seed_menu_item;

-- Coverage checks for source-owned catalogs. Fail atomically on missing mandatory seed rows.
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM seed_service v WHERE NOT EXISTS(SELECT 1 FROM public."Service" s WHERE s.service_code=v.code)) THEN RAISE EXCEPTION 'Service seed coverage failure'; END IF;
 IF EXISTS(SELECT 1 FROM seed_activity v WHERE NOT EXISTS(SELECT 1 FROM public."OnboardActivity" a WHERE a.activity_code=v.code AND a.catalog_entry AND a.cruise_id IS NULL)) THEN RAISE EXCEPTION 'Activity seed coverage failure'; END IF;
 IF EXISTS(SELECT 1 FROM seed_product v WHERE NOT EXISTS(SELECT 1 FROM public."Product" p WHERE p.product_code=v.code)) THEN RAISE EXCEPTION 'Product seed coverage failure'; END IF;
 IF EXISTS(SELECT 1 FROM seed_menu_item v JOIN seed_menu n ON n.code=v.menu_code JOIN seed_supplier_map x ON x.code=n.supplier_code JOIN public."SupplierMenu" m ON m.supplier_id=x.supplier_id AND m.menu_code=n.code AND m.version=1 AND m.status='ESTIMATE' WHERE NOT EXISTS(SELECT 1 FROM public."SupplierMenuItem" i WHERE i.menu_id=m.menu_id AND i.item_code=v.item_code)) THEN RAISE EXCEPTION 'Menu seed coverage failure'; END IF;
END $$;
