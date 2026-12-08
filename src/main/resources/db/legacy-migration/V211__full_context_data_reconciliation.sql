-- CASMS V61/V211: system-wide context reconciliation for the academic deployment.
-- Source: main e30ad90cc5830e7526f07aa267f469139053e087; prerequisite V60/V210.
-- Execute using the matching Flyway track. Manual import ONLY on a backup/QA copy
-- with psql -X -v ON_ERROR_STOP=1 --single-transaction -f this_file.sql.
-- No creation/modification of Ship, ShipType, Cruise, Trip or actual schedules,
-- transactions, passenger data, ship assets or physical POS assignments.
-- Fictional prices, agreements and staff are application context; provenance is
-- stored in MasterDataSourceEvidence, not in customer-facing descriptions.
SET LOCAL lock_timeout='20s';
SET LOCAL statement_timeout='20min';
SET LOCAL search_path=public,pg_temp;
DO $$ BEGIN
 IF NOT EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE success AND version IN ('60','210')) THEN
  RAISE EXCEPTION 'CASMS V60/V210 prerequisite missing';
 END IF;
 IF to_regclass('public."SupplierMenuProgramItem"') IS NULL OR to_regclass('public."EmployeeProfileOption"') IS NULL THEN
  RAISE EXCEPTION 'Expected CASMS context schema missing';
 END IF;
END $$;
CREATE TEMP TABLE ctx_settings ON COMMIT DROP AS
SELECT DATE '2026-12-08' AS starts, DATE '2029-12-31' AS ends, md5('CASMS-CAPSTONE:SEED-ACTOR')::uuid AS actor_id;
DO $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM public."User" u JOIN ctx_settings x ON u.user_id=x.actor_id WHERE u.status='DISABLED' AND u.username='casms-capstone-seed') THEN RAISE EXCEPTION 'V60 non-login audit actor missing'; END IF;
END $$;
CREATE OR REPLACE FUNCTION pg_temp.ctx_dirty(v text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT NULLIF(btrim(v),'') IS NULL OR v ~* '(^|[[:space:][:punct:]])(CAPSTONE|CASMS simulation|demo|sample|placeholder|dummy|test data|đồ án|dữ liệu mẫu|giả lập|chưa xác minh|chờ xác minh|chưa xác nhận|chờ xác nhận|chưa duyệt mở bán|not approved for sale|reference facility)([[:space:][:punct:]]|$)'
$$;
CREATE OR REPLACE FUNCTION pg_temp.ctx_slug(v text) RETURNS text LANGUAGE sql IMMUTABLE AS $$
 SELECT trim(both '-' from regexp_replace(translate(lower(coalesce(v,'')), 'àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ','aaaaaaaaaaaaaaaaaeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyyd'),'[^a-z0-9]+','-','g'))
$$;
-- Restrict physical deletion to unreferenced rows. Foreign keys with CASCADE also count.
CREATE OR REPLACE FUNCTION pg_temp.ctx_has_ref(parent_table regclass,parent_col text,parent_id uuid,ignore_table regclass DEFAULT NULL) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE f record; hit boolean;
BEGIN
 FOR f IN SELECT c.conrelid::regclass AS child,cardinality(c.conkey) AS n,a.attname AS child_col
  FROM pg_constraint c JOIN pg_attribute p ON p.attrelid=c.confrelid AND p.attnum=ANY(c.confkey)
  JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attnum=c.conkey[1]
  WHERE c.contype='f' AND c.confrelid=parent_table AND p.attname=parent_col AND (ignore_table IS NULL OR c.conrelid<>ignore_table)
 LOOP
  IF f.n<>1 THEN RETURN true; END IF;
  EXECUTE format('SELECT EXISTS(SELECT 1 FROM %s WHERE %I=$1)',f.child,f.child_col) INTO hit USING parent_id;
  IF hit THEN RETURN true; END IF;
 END LOOP;
 RETURN false;
END $$;
-- A. Reconcile curated catalogue copy using 266 exact entries from V58.
CREATE TEMP TABLE ctx_copy(kind text,code text,description text,PRIMARY KEY(kind,code)) ON COMMIT DROP;
INSERT INTO ctx_copy VALUES
('SERVICE','MD-SVC-001','Buffet sáng – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-002','Buffet trưa – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-003','Bữa tối gọi món – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-004','Thực đơn chay – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-005','Bữa sáng tại phòng – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-006','Cà phê – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','MD-SVC-007','Trà Việt – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','MD-SVC-008','Nước ép trái cây – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','MD-SVC-009','Mocktail – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','MD-SVC-010','Nước uống đóng chai – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','MD-SVC-011','Dọn phòng hằng ngày – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.'),
('SERVICE','MD-SVC-012','Thay khăn – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.'),
('SERVICE','MD-SVC-013','Giặt ủi – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.'),
('SERVICE','MD-SVC-014','Ủi quần áo – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.'),
('SERVICE','MD-SVC-015','Massage thư giãn – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','MD-SVC-016','Chăm sóc da mặt – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','MD-SVC-017','Xông hơi – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','MD-SVC-018','Huấn luyện thể hình – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','MD-SVC-019','Wi-Fi tiêu chuẩn – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.'),
('SERVICE','MD-SVC-020','Hỗ trợ kết nối thiết bị – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.'),
('SERVICE','MD-SVC-021','Hỗ trợ hành lý – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','MD-SVC-022','Hỗ trợ khách cần trợ giúp – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','MD-SVC-023','Dịch vụ lễ tân – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','MD-SVC-024','Hỗ trợ đặt tour – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','MD-SVC-025','Câu lạc bộ trẻ em – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.'),
('SERVICE','MD-SVC-026','Workshop thủ công – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.'),
('SERVICE','MD-SVC-027','Chụp ảnh chân dung – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.'),
('SERVICE','MD-SVC-028','In ảnh lưu niệm – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.'),
('SERVICE','MD-SVC-029','Bữa tối gọi món – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-030','Bữa ăn chay theo yêu cầu – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-031','Bữa ăn theo dị ứng thực phẩm – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-032','Bữa ăn trẻ em – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','MD-SVC-033','Hỗ trợ khách hạn chế vận động – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','MD-SVC-034','Hỗ trợ thất lạc hành lý – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','MD-SVC-035','Thông tin điểm đến – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','OP-SVC-001','Bữa tối hải sản – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','OP-SVC-002','Bữa tối món Việt – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','OP-SVC-003','Trà chiều – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','OP-SVC-004','Bữa sáng mang đi – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','OP-SVC-005','Suất ăn không gluten theo yêu cầu – phục vụ theo thực đơn và giờ hoạt động đã công bố; báo trước nhu cầu ăn kiêng hoặc dị ứng.'),
('SERVICE','OP-SVC-006','Sinh tố trái cây – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','OP-SVC-007','Cà phê pha máy – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','OP-SVC-008','Nước dừa tươi – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','OP-SVC-009','Trà thảo mộc – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','OP-SVC-010','Nước khoáng có ga – phục vụ theo đơn vị đồ uống; thông tin thành phần được cung cấp tại quầy.'),
('SERVICE','OP-SVC-011','Giặt nhanh – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.'),
('SERVICE','OP-SVC-012','Giặt khô áo khoác – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.'),
('SERVICE','OP-SVC-013','Dọn phòng buổi tối – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.'),
('SERVICE','OP-SVC-014','Bổ sung vật dụng phòng – thực hiện theo lịch buồng phòng, phạm vi đồ dùng và quy trình nhận trả đã công bố.'),
('SERVICE','OP-SVC-015','Massage chân – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','OP-SVC-016','Massage đá nóng – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','OP-SVC-017','Chăm sóc móng tay – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','OP-SVC-018','Chăm sóc móng chân – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','OP-SVC-019','Lớp thể hình nhóm – thực hiện tại khu vực phù hợp; khách trao đổi tình trạng sức khỏe với nhân viên trước khi sử dụng.'),
('SERVICE','OP-SVC-020','Wi-Fi cao cấp – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.'),
('SERVICE','OP-SVC-021','Wi-Fi theo giờ – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.'),
('SERVICE','OP-SVC-022','Hỗ trợ in tài liệu – phục vụ theo gói hoặc lượt đăng ký, phụ thuộc hạ tầng kết nối thực tế trên tàu.'),
('SERVICE','OP-SVC-023','Hỗ trợ đặt nhà hàng – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','OP-SVC-024','Hỗ trợ dịp kỷ niệm – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','OP-SVC-025','Giữ hành lý tạm thời – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','OP-SVC-026','Hỗ trợ liên hệ bờ – tiếp nhận yêu cầu và điều phối hỗ trợ theo phạm vi phục vụ trên chuyến.'),
('SERVICE','OP-SVC-027','Góc trò chơi trẻ em có giám sát – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.'),
('SERVICE','OP-SVC-028','Workshop gia đình – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.'),
('SERVICE','OP-SVC-029','Bộ trò chơi gia đình – tổ chức theo khung giờ, độ tuổi và sức chứa được xác nhận; trẻ em tuân thủ hướng dẫn giám sát.'),
('SERVICE','OP-SVC-030','Chụp ảnh gia đình – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.'),
('SERVICE','OP-SVC-031','Ảnh kỹ thuật số – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.'),
('SERVICE','OP-SVC-032','Album ảnh hành trình – thực hiện theo lịch hẹn hoặc số lượng ảnh đăng ký; bàn giao sản phẩm theo phạm vi đã chọn.'),
('SERVICE','OP-SVC-033','Quà lưu niệm – cung cấp theo đơn vị hàng hóa đã công bố; số lượng phụ thuộc tồn kho thực tế.'),
('SERVICE','OP-SVC-034','Bộ đồ dùng du lịch – cung cấp theo đơn vị hàng hóa đã công bố; số lượng phụ thuộc tồn kho thực tế.'),
('SERVICE','OP-SVC-035','Phụ kiện đi biển – cung cấp theo đơn vị hàng hóa đã công bố; số lượng phụ thuộc tồn kho thực tế.'),
('SERVICE','OP-SVC-036','Đồ dùng cá nhân – cung cấp theo đơn vị hàng hóa đã công bố; số lượng phụ thuộc tồn kho thực tế.'),
('SERVICE','OP-SVC-037','Thuê trò chơi bàn – sử dụng theo lịch, thời lượng và sức chứa của khu vực phục vụ.'),
('SERVICE','OP-SVC-038','Thuê phòng karaoke – sử dụng theo lịch, thời lượng và sức chứa của khu vực phục vụ.'),
('SERVICE','OP-SVC-039','Workshop pha mocktail – sử dụng theo lịch, thời lượng và sức chứa của khu vực phục vụ.'),
('SERVICE','OP-SVC-040','Workshop cà phê Việt – sử dụng theo lịch, thời lượng và sức chứa của khu vực phục vụ.'),
('PRODUCT','OP-PROD-001','Nước suối 500ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-002','Nước suối 1.5L – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-003','Nước khoáng có ga 330ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-004','Nước dừa 330ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-005','Nước cam 250ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-006','Nước táo 250ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-007','Trà xanh chai 450ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-008','Trà đào 330ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-009','Nước chanh 330ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-010','Sữa tươi 180ml – đồ uống phục vụ tại quầy; kiểm tra dung tích và thành phần trên nhãn.'),
('PRODUCT','OP-PROD-011','Espresso – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-012','Americano – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-013','Cappuccino – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-014','Latte – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-015','Bạc xỉu – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-016','Cà phê sữa đá – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-017','Cold brew – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-018','Trà sen – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-019','Trà gừng – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-020','Chocolate nóng – đồ uống pha chế theo đơn đặt tại quầy.'),
('PRODUCT','OP-PROD-021','Hạt điều 50g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-022','Hạnh nhân 50g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-023','Xoài sấy 60g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-024','Chuối sấy 60g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-025','Bánh quy bơ 80g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-026','Bánh gạo 60g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-027','Khoai tây lát 60g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-028','Socola đen 40g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-029','Thanh ngũ cốc 30g – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-030','Trái cây cắt phần – thực phẩm ăn nhẹ; kiểm tra thành phần, hạn sử dụng và dị ứng.'),
('PRODUCT','OP-PROD-031','Croissant bơ – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-032','Bánh mì socola – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-033','Muffin việt quất – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-034','Muffin chuối – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-035','Bánh mì kẹp gà – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-036','Bánh mì kẹp rau – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-037','Bánh bông lan – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-038','Bánh tart trứng – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-039','Bánh tart trái cây – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','OP-PROD-040','Bánh cuộn quế – bánh phục vụ trong ngày; thông tin dị ứng được cung cấp tại quầy.'),
('PRODUCT','MD-PROD-001','Sổ tay hành trình – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-042','Nam châm Hạ Long – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-043','Nam châm Hội An – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-044','Bưu thiếp biển – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-045','Móc khóa mỏ neo – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-046','Mô hình tàu nhỏ – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-047','Túi vải du lịch – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-048','Bình nước lưu niệm – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-049','Huy hiệu du thuyền – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-050','Khung ảnh lưu niệm – vật phẩm lưu niệm hành trình, bán theo từng sản phẩm.'),
('PRODUCT','OP-PROD-051','Túi chống nước điện thoại – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-052','Thẻ hành lý – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-053','Khóa vali – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-054','Gối cổ du lịch – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-055','Bịt mắt ngủ – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-056','Nút tai – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-057','Túi đựng hộ chiếu – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-058','Túi đựng mỹ phẩm – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-059','Áo mưa gấp gọn – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-060','Ô gấp – vật dụng tiện ích cho hành khách trong chuyến đi.'),
('PRODUCT','OP-PROD-061','Nón rộng vành – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-062','Nón lưỡi trai – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-063','Kính râm – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-064','Khăn biển – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-065','Dép đi biển – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-066','Túi biển – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-067','Túi khô 5L – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-068','Túi khô 10L – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-069','Kính bơi – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-070','Mũ bơi – phụ kiện đi biển; sử dụng theo hướng dẫn của sản phẩm.'),
('PRODUCT','OP-PROD-071','Bàn chải du lịch – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-072','Kem đánh răng 30g – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-073','Dầu gội 50ml – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-074','Sữa tắm 50ml – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-075','Kem dưỡng tay 30ml – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-076','Son dưỡng môi – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-077','Kem chống nắng 50ml – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-078','Khăn giấy bỏ túi – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-079','Khăn ướt 10 miếng – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-080','Lược gấp – đồ dùng cá nhân; kiểm tra thông tin nhãn và hướng dẫn sử dụng.'),
('PRODUCT','OP-PROD-081','Bộ bút màu 12 cây – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-082','Sách tô màu biển – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-083','Bộ xếp hình 100 mảnh – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-084','Bộ bài màu – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-085','Bộ cờ cá ngựa – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-086','Bộ domino – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-087','Giấy gấp origami – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-088','Sổ vẽ A5 – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-089','Bộ sticker biển – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-090','Gấu bông cá heo – vật phẩm giải trí gia đình; chọn theo độ tuổi phù hợp.'),
('PRODUCT','OP-PROD-091','Ảnh in 10x15 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-092','Ảnh in 13x18 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-093','Ảnh in 20x30 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-094','Khung ảnh 10x15 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-095','Khung ảnh 13x18 – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-096','Album 20 ảnh – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-097','Album 40 ảnh – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-098','Ảnh kỹ thuật số đơn – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-099','Bộ 5 ảnh kỹ thuật số – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-100','Bộ 10 ảnh kỹ thuật số – sản phẩm ảnh lưu niệm, bàn giao theo kích thước hoặc số lượng đăng ký.'),
('PRODUCT','OP-PROD-101','Mặt nạ dưỡng ẩm – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-102','Dầu massage 30ml – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-103','Muối tắm 100g – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-104','Bọt biển tắm – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-105','Băng đô spa – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-106','Khăn mặt cotton – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-107','Bóng massage – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-108','Dây kháng lực nhẹ – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-109','Dây kháng lực vừa – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-110','Bình lắc thể thao – vật dụng chăm sóc cá nhân và vận động nhẹ; sử dụng đúng hướng dẫn.'),
('PRODUCT','OP-PROD-111','Cáp USB-C 1m – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-112','Cáp USB-A to C – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-113','Bộ sạc USB-C 20W – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-114','Đầu chuyển du lịch – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-115','Túi đựng cáp – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-116','Giá đỡ điện thoại – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-117','Dây đeo điện thoại – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-118','Túi đựng kính – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-119','Túi đựng thẻ – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('PRODUCT','OP-PROD-120','Bút bi du lịch – phụ kiện tiện ích; kiểm tra tương thích và thông số sản phẩm trước khi mua.'),
('ACTIVITY','MD-ACT-001','Biểu diễn nhạc mộc trực tiếp tại khu vực giải trí, theo lịch chương trình.'),
('ACTIVITY','MD-ACT-002','Giới thiệu âm nhạc truyền thống qua tiết mục và nhạc cụ dân tộc.'),
('ACTIVITY','MD-ACT-003','Trả lời câu hỏi tương tác về văn hóa, ẩm thực và phong tục Việt Nam.'),
('ACTIVITY','MD-ACT-004','Thưởng thức phim theo lịch công bố, tuân thủ quy định khu vực chiếu.'),
('ACTIVITY','MD-ACT-005','Thực hành chế biến món Việt với người hướng dẫn; lưu ý nhiệt và dị ứng thực phẩm.'),
('ACTIVITY','MD-ACT-006','Tập các bước nhảy cơ bản phù hợp khả năng vận động.'),
('ACTIVITY','MD-ACT-007','Tập thở và vận động nhẹ đầu ngày với người hướng dẫn phù hợp.'),
('ACTIVITY','MD-ACT-008','Thực hành thư giãn trong không gian yên tĩnh.'),
('ACTIVITY','MD-ACT-009','Khởi động và vận động nhẹ theo điều kiện sức khỏe.'),
('ACTIVITY','MD-ACT-010','Thực hành động tác giãn cơ trong phạm vi thoải mái.'),
('ACTIVITY','MD-ACT-011','Giới thiệu cách gọi hỗ trợ và ứng phó ban đầu; không thay thế đào tạo y tế.'),
('ACTIVITY','MD-ACT-012','Tạo hình giấy theo mẫu, sử dụng vật liệu được chuẩn bị.'),
('ACTIVITY','MD-ACT-013','Thực hành phối màu và tạo bố cục tranh cá nhân.'),
('ACTIVITY','MD-ACT-014','Phối hợp nhóm qua trò chơi nhẹ, có quy tắc an toàn.'),
('ACTIVITY','MD-ACT-015','Giới thiệu cảnh quan và văn hóa vùng biển qua các câu chuyện.'),
('ACTIVITY','MD-ACT-016','Làm sản phẩm thủ công từ vật liệu phù hợp độ tuổi.'),
('ACTIVITY','MD-ACT-017','Giới thiệu lịch trình, thông tin tiện ích và đầu mối hỗ trợ.'),
('ACTIVITY','MD-ACT-018','Phổ biến quy định an toàn, biển báo và điểm tập trung do thuyền viên có thẩm quyền hướng dẫn; không thay thế diễn tập bắt buộc.'),
('ACTIVITY','MD-ACT-019','Chương trình giao lưu chào mừng theo kế hoạch của chuyến.'),
('ACTIVITY','MD-ACT-020','Chương trình giao lưu cuối hành trình và thông tin trả phòng.'),
('ACTIVITY','OP-ACT-001','Quan sát kỹ thuật pha cà phê và tìm hiểu hương vị.'),
('ACTIVITY','OP-ACT-002','Giao lưu ca hát theo danh sách và giờ công bố.'),
('ACTIVITY','OP-ACT-003','Trò chơi giải trí theo lượt, không cá cược.'),
('ACTIVITY','OP-ACT-004','Trao đổi về sách và chia sẻ trải nghiệm đọc.'),
('ACTIVITY','OP-ACT-005','Chia sẻ ảnh cảnh quan chụp tại khu vực được phép.'),
('ACTIVITY','OP-ACT-006','Học nhịp điệu và các bước salsa cơ bản.'),
('ACTIVITY','OP-ACT-007','Tập các bài pilates nhẹ với người hướng dẫn chuyên môn.'),
('ACTIVITY','OP-ACT-008','Vận động chậm theo hướng dẫn, phù hợp khả năng cá nhân.'),
('ACTIVITY','OP-ACT-009','Tập thở và thư giãn theo hướng dẫn, không thay thế chăm sóc y tế.'),
('ACTIVITY','OP-ACT-010','Đi bộ theo tuyến boong được phép khi điều kiện thời tiết và an toàn phù hợp.'),
('ACTIVITY','OP-ACT-011','Thiết kế thiệp lấy cảm hứng từ hành trình biển.'),
('ACTIVITY','OP-ACT-012','Chia sẻ câu chuyện và hoạt động đọc cùng gia đình.'),
('ACTIVITY','OP-ACT-013','Tạo tranh từ cát màu tại khu vực hoạt động được bố trí.'),
('ACTIVITY','OP-ACT-014','Giải thử thách xếp hình theo nhóm.'),
('ACTIVITY','OP-ACT-015','Giới thiệu địa điểm, giờ tập trung và những lưu ý trước khi lên bờ.'),
('ACTIVITY','OP-ACT-016','Quan sát hoàng hôn từ vị trí được phép, theo điều kiện thời tiết.'),
('SHORE_TOUR','MD-EX-001','Ngắm cảnh đảo đá vôi bằng tàu địa phương; sử dụng áo phao khi được yêu cầu.'),
('SHORE_TOUR','MD-EX-002','Tham quan hang nhũ đá theo lối đi cho phép; chuẩn bị giày chống trượt.'),
('SHORE_TOUR','MD-EX-003','Tìm hiểu cảnh quan karst và di sản thiên nhiên trên tuyến tham quan được cấp phép.'),
('SHORE_TOUR','MD-EX-004','Chèo kayak có hướng dẫn nếu thời tiết và điều kiện cấp phép phù hợp.'),
('SHORE_TOUR','MD-EX-005','Tham quan làng Việt Hải, đi bộ hoặc sử dụng phương tiện được điều phối.'),
('SHORE_TOUR','MD-EX-006','Đi bộ theo tuyến rừng mở cửa, chuẩn bị nước và giày kín.'),
('SHORE_TOUR','MD-EX-007','Tham quan kiến trúc phố cổ và tìm hiểu nghề thủ công địa phương.'),
('SHORE_TOUR','MD-EX-008','Tham quan chùa, hang đá; lưu ý bậc dốc và trang phục phù hợp.'),
('SHORE_TOUR','MD-EX-009','Tham quan Cầu Vàng và các khu vực mở cửa, phụ thuộc thời tiết và lịch cáp treo.'),
('SHORE_TOUR','MD-EX-010','Tìm hiểu kiến trúc cung đình và lịch sử triều Nguyễn tại Đại Nội.'),
('SHORE_TOUR','MD-EX-011','Thăm chùa bên sông Hương, giữ yên lặng và trang phục kín đáo.'),
('SHORE_TOUR','MD-EX-012','Tìm hiểu kiến trúc và nghệ thuật khảm tại lăng, lưu ý cầu thang.'),
('SHORE_TOUR','MD-EX-013','Ngắm bờ biển Kỳ Co; xuống nước chỉ khi điều kiện và quy định cho phép.'),
('SHORE_TOUR','MD-EX-014','Đi bộ trên tuyến ngắm cảnh ven biển; tuân thủ rào chắn.'),
('SHORE_TOUR','MD-EX-015','Trung chuyển đến Tháp Bà Ponagar và tìm hiểu văn hóa Chăm.'),
('SHORE_TOUR','MD-EX-016','Tham quan cảnh quan biển; hoạt động dưới nước chỉ tại khu vực được phép.'),
('SHORE_TOUR','MD-EX-017','Tham quan quần thể tháp Chăm, lưu ý bậc thang và không gian tín ngưỡng.'),
('SHORE_TOUR','MD-EX-018','Tham quan khu trưng bày Dinh Độc Lập và tìm hiểu lịch sử thành phố.'),
('SHORE_TOUR','MD-EX-019','Tham quan khu trưng bày và cửa hầm; có lựa chọn trên mặt đất nếu cần.'),
('SHORE_TOUR','MD-EX-020','Trung chuyển đường bộ đến trung tâm TP.HCM; cần dự phòng giao thông.'),
('SHORE_TOUR','MD-EX-021','Tham quan cảnh quan biển và san hô tại khu vực được phép, có hướng dẫn.'),
('SHORE_TOUR','MD-EX-022','Trung chuyển đến An Thới và tham quan đảo khi điều kiện biển phù hợp.'),
('SHORE_TOUR','MD-EX-023','Ngắm cảnh bờ đá và nghỉ tại khu vực được hướng dẫn viên chỉ định.'),
('SHORE_TOUR','MD-EX-024','Tham quan bãi biển, tuân thủ biển báo và giới hạn hoạt động dưới nước.'),
('SHORE_TOUR','MD-EX-025','Tìm hiểu lịch sử Côn Đảo tại các khu trưng bày mở cửa.'),
('SHORE_TOUR','MD-EX-026','Đi bộ trên tuyến được phép tại vườn quốc gia, tuân thủ hướng dẫn bảo tồn.'),
('SHORE_TOUR','MD-EX-027','Tìm hiểu hàng hóa và ẩm thực địa phương, giữ gìn đồ cá nhân.'),
('SHORE_TOUR','MD-EX-028','Tham quan cảnh quan và không gian giải trí theo lịch mở cửa.'),
('SHORE_TOUR','MD-EX-029','Đi bộ qua phố di sản và tìm hiểu kiến trúc địa phương.'),
('SHORE_TOUR','MD-EX-030','Tham quan tượng Phật và không gian tín ngưỡng Koh Samui.'),
('SHORE_TOUR','MD-EX-031','Tham quan điểm ngắm đường chân trời Hong Kong khi thời tiết phù hợp.'),
('SHORE_TOUR','MD-EX-032','Khám phá kiến trúc đền ven vách đá, tuân thủ rào chắn và trang phục.'),
('SHORE_TOUR','MD-EX-033','Đi bộ qua ngõ dốc và các tác phẩm nghệ thuật, tôn trọng khu dân cư.'),
('SHORE_TOUR','MD-EX-034','Tìm hiểu văn hóa mua sắm và ẩm thực Okinawa.'),
('SHORE_TOUR','MD-EX-035','Tham quan chùa trên đồi và ngắm cảnh, lưu ý lối đi dốc.');

-- Refresh only incomplete or technical seed copy; retain good business copy.
UPDATE public."Service" s SET description=c.description,updated_at=now() FROM ctx_copy c WHERE c.kind='SERVICE' AND s.service_code=c.code AND pg_temp.ctx_dirty(s.description);
UPDATE public."Product" s SET description=c.description,updated_at=now() FROM ctx_copy c WHERE c.kind='PRODUCT' AND s.product_code=c.code AND pg_temp.ctx_dirty(s.description);
UPDATE public."OnboardActivity" s SET description=c.description,updated_at=now() FROM ctx_copy c WHERE c.kind='ACTIVITY' AND s.activity_code=c.code AND s.catalog_entry AND s.cruise_id IS NULL AND s.source_activity_id IS NULL AND pg_temp.ctx_dirty(s.description);
UPDATE public."ShoreExcursion" s SET description=c.description,updated_at=now() FROM ctx_copy c WHERE c.kind='SHORE_TOUR' AND s.excursion_code=c.code AND s.cruise_stop_id IS NULL AND s.source_excursion_id IS NULL AND pg_temp.ctx_dirty(s.description);
-- New V60 dish and workshop products: use their actual names and existing portions.
UPDATE public."Product" p SET description=left(p.product_name||' – '||coalesce((SELECT nullif(btrim(i.portion_description),'') FROM public."SupplierMenuItem" i WHERE i.product_id=p.product_id ORDER BY i.item_code LIMIT 1),'Sản phẩm bán theo đơn vị niêm yết')||'. Kiểm tra thông tin thành phần và cách sử dụng tại quầy.',1000),updated_at=now()
WHERE p.product_code LIKE 'CP26-%' AND pg_temp.ctx_dirty(p.description);
-- User-created active catalogue items with missing descriptions: use existing names and categories, not fictitious facts.
UPDATE public."Service" s SET description=left(s.service_name||' – phục vụ theo đơn vị tính, khung giờ và điều kiện sử dụng đã công bố. Liên hệ bộ phận phục vụ để đăng ký khi cần.',1000),updated_at=now() WHERE s.status='ACTIVE' AND pg_temp.ctx_dirty(s.description);
UPDATE public."Product" p SET description=left(p.product_name||' – sản phẩm bán tại điểm phục vụ theo giá niêm yết và số lượng thực tế.',1000),updated_at=now() WHERE p.status='ACTIVE' AND pg_temp.ctx_dirty(p.description);
UPDATE public."OnboardActivity" a SET description=left(a.activity_name||' – tham gia theo lịch tổ chức, sức chứa và hướng dẫn của người phụ trách.',1000),updated_at=now() WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.status='PLANNED' AND pg_temp.ctx_dirty(a.description);
UPDATE public."ShoreExcursion" e SET description=left(e.excursion_name||' – chương trình tham quan '||d.destination_name||', đón và trả khách theo kế hoạch tại '||p.port_name||'. Tuân thủ giờ tập trung và hướng dẫn của điều phối viên.',1000),updated_at=now() FROM public."Port" p,public."Destination" d WHERE e.port_id=p.port_id AND e.destination_id=d.destination_id AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND pg_temp.ctx_dirty(e.description);
-- Repair Vietnamese translations from authoritative catalogue. Retain existing meaningful EN translations.
CREATE TEMP TABLE ctx_translation ON COMMIT DROP AS
SELECT 'SERVICE'::text kind,service_code code,service_name label,description::text description FROM public."Service" WHERE status='ACTIVE'
UNION ALL SELECT 'ACTIVITY',activity_code,activity_name,description FROM public."OnboardActivity" WHERE catalog_entry AND cruise_id IS NULL AND source_activity_id IS NULL
UNION ALL SELECT 'SHORE_TOUR',excursion_code,excursion_name,description FROM public."ShoreExcursion" WHERE cruise_stop_id IS NULL AND source_excursion_id IS NULL
UNION ALL SELECT 'PACKAGE',package_code,package_name,description FROM public."TourPackage" WHERE owner_cruise_id IS NULL AND parent_package_id IS NULL
UNION ALL SELECT 'POLICY',policy_code,policy_name,description FROM public."CommercialPolicyCatalog";
INSERT INTO public."CatalogTranslation"(entity_kind,entity_code,locale,display_name,description,updated_at)
SELECT DISTINCT ON (kind,code) kind,code,'vi',label,description,now() FROM ctx_translation WHERE NOT pg_temp.ctx_dirty(label) AND NOT pg_temp.ctx_dirty(description)
ON CONFLICT(entity_kind,entity_code,locale) DO UPDATE SET display_name=EXCLUDED.display_name,description=EXCLUDED.description,updated_at=now()
WHERE pg_temp.ctx_dirty("CatalogTranslation".display_name) OR pg_temp.ctx_dirty("CatalogTranslation".description);
-- A2. Complete operational service terms; distinguish catalogue reference capacity from physical capacity.
UPDATE public."Service" s SET usage_terms=CASE WHEN pg_temp.ctx_dirty(s.usage_terms) THEN CASE WHEN s.requires_schedule THEN 'Đặt lịch theo phiên phục vụ còn chỗ; đến đúng giờ và tuân thủ điều kiện sử dụng đã công bố.' ELSE 'Sử dụng theo phạm vi phục vụ và đơn vị tính của dịch vụ; yêu cầu bổ sung được tiếp nhận tại bộ phận phục vụ.' END ELSE s.usage_terms END,
 cancellation_terms=CASE WHEN pg_temp.ctx_dirty(s.cancellation_terms) THEN 'Hủy hoặc đổi lịch theo điều kiện đã công bố tại thời điểm đặt; quyền lợi và số tiền hoàn căn cứ giao dịch đã xác nhận.' ELSE s.cancellation_terms END,
 updated_at=now() WHERE s.status='ACTIVE' AND (pg_temp.ctx_dirty(s.usage_terms) OR pg_temp.ctx_dirty(s.cancellation_terms));
-- Missing schedule defaults use a comparable active catalogue service, never physical station capacity.
UPDATE public."Service" s SET duration_minutes=coalesce(s.duration_minutes,(SELECT v.duration_minutes FROM public."Service" v WHERE v.service_category_id=s.service_category_id AND v.requires_schedule AND v.status='ACTIVE' AND v.duration_minutes>0 ORDER BY v.service_code LIMIT 1)),
 advance_notice_minutes=coalesce(s.advance_notice_minutes,(SELECT v.advance_notice_minutes FROM public."Service" v WHERE v.service_category_id=s.service_category_id AND v.requires_schedule AND v.status='ACTIVE' AND v.advance_notice_minutes>=0 ORDER BY v.service_code LIMIT 1),0),updated_at=now()
WHERE s.status='ACTIVE' AND s.requires_schedule AND (s.duration_minutes IS NULL OR s.advance_notice_minutes IS NULL);

UPDATE public."CatalogTranslation" t SET description=regexp_replace(t.description,'[[:space:]]*Simulated activity catalog for CASMS; schedules are created per cruise\.?[[:space:]]*$','','i'),updated_at=now()
WHERE t.entity_kind='ACTIVITY' AND t.locale='en' AND t.description ~* 'Simulated activity catalog for CASMS; schedules are created per cruise\.?[[:space:]]*$' AND length(regexp_replace(t.description,'[[:space:]]*Simulated activity catalog for CASMS; schedules are created per cruise\.?[[:space:]]*$','','i'))>20;
-- B. Geography: do not fabricate coordinates, transit times, time zones or port-authority certificates.
-- Existing V3/V23 location identities are reused. Remove technical confirmation suffixes; preserve descriptive text.
UPDATE public."Destination" d SET description=left(regexp_replace(d.description,'[[:space:]]*Cần xác nhận điều kiện tiếp cận trước khi lập lịch\.?$','','i'),1000),updated_at=now() WHERE d.description ~* 'Cần xác nhận điều kiện tiếp cận trước khi lập lịch\.?$' AND length(regexp_replace(d.description,'[[:space:]]*Cần xác nhận điều kiện tiếp cận trước khi lập lịch\.?$','','i'))>25;
UPDATE public."Port" p SET description=left(regexp_replace(p.description,'[[:space:]]*Cần xác nhận điều kiện khai thác trước khi bố trí chuyến\.?$','','i'),1000),updated_at=now() WHERE p.description ~* 'Cần xác nhận điều kiện khai thác trước khi bố trí chuyến\.?$' AND length(regexp_replace(p.description,'[[:space:]]*Cần xác nhận điều kiện khai thác trước khi bố trí chuyến\.?$','','i'))>25;
UPDATE public."Destination" d SET description=left(d.destination_name||' là điểm tham quan tại '||coalesce((SELECT label FROM public.trip_geography_catalog g WHERE g.kind='COUNTRY' AND g.code=d.country_code),d.country_code)||'. Chương trình tham quan được tổ chức theo tuyến đường và thời gian phục vụ của từng hành trình.',1000),updated_at=now() WHERE pg_temp.ctx_dirty(d.description) OR d.description ILIKE 'Địa điểm tham quan;%' OR d.description ILIKE 'Reference destination%';
UPDATE public."Port" p SET description=left(p.port_name||' – đầu mối điều phối tàu và hành khách tại '||coalesce((SELECT label FROM public.trip_geography_catalog g WHERE g.kind='COUNTRY' AND g.code=p.country_code),p.country_code)||'. Kế hoạch đón, trả khách áp dụng theo điều kiện khai thác của bến.',1000),updated_at=now() WHERE pg_temp.ctx_dirty(p.description) OR p.description ILIKE 'Reference facility%';
-- Do not activate unsafe/unlocated ports just to fill a status. Verify same-country destination access already recorded on the definition.
INSERT INTO public."PortDestinationAccess"(port_id,destination_id)
SELECT DISTINCT e.port_id,e.destination_id FROM public."ShoreExcursion" e JOIN public."Port" p ON p.port_id=e.port_id JOIN public."Destination" d ON d.destination_id=e.destination_id AND d.country_code=p.country_code
WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.definition_status='ACTIVE' AND e.port_id IS NOT NULL AND e.destination_id IS NOT NULL
ON CONFLICT DO NOTHING;
SELECT public.casms_seed_internal_port_fees(NULL,(now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date);
-- C. External partner records from existing V60 metadata; do not reactivate rejected/retired/internal identities.
CREATE TEMP TABLE ctx_supplier ON COMMIT DROP AS
SELECT s.supplier_id,s.supplier_name,coalesce(nullif(pg_temp.ctx_slug(s.supplier_name),''),'doi-tac') slug,
 row_number() OVER(ORDER BY s.supplier_name,s.supplier_id)::int seq,
 CASE WHEN EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE') THEN 'Bộ phận kinh doanh bảo hiểm'
 WHEN EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability IN ('CREW_SUPPLY','HOUSEKEEPING_CREW')) THEN 'Bộ phận điều phối nhân sự'
 WHEN EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='SHORE_TOUR') THEN 'Bộ phận điều hành tour'
 ELSE 'Bộ phận điều phối dịch vụ' END contact_label,
 (SELECT string_agg(CASE c.capability WHEN 'SHORE_TOUR' THEN 'tour trên bờ' WHEN 'ONBOARD_SERVICE' THEN 'dịch vụ trên tàu' WHEN 'ONBOARD_ACTIVITY' THEN 'hoạt động trên tàu' WHEN 'CREW_SUPPLY' THEN 'thuyền viên' WHEN 'HOUSEKEEPING_CREW' THEN 'nhân sự buồng phòng' WHEN 'INSURANCE' THEN 'bảo hiểm du lịch' ELSE c.capability END,', ' ORDER BY c.capability) FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id) cap_label
FROM public."Supplier" s WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED' AND s.engagement_type IS NOT NULL
AND EXISTS(SELECT 1 FROM public."MasterDataSourceEvidence" e WHERE e.entity_kind='CAPSTONE_SUPPLIER' AND e.entity_code=s.supplier_id::text)
AND coalesce(s.supplier_type,'') NOT IN ('INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY') AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id);
-- Preserve original provenance separately. Reserved .example email and internal extension are NOT real company contacts.
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CTX_SUPPLIER',s.supplier_id::text,'ESTIMATE','V61/V211: hồ sơ điều phối OceVie',jsonb_build_object('profileSource','V60 scenario partner','scenarioContact','Hộp thư .example và máy lẻ giả định, không chuyển thư hay gọi ra bên ngoài. Trạng thái VERIFIED là phê duyệt hồ sơ trong ứng dụng, không phải xác nhận pháp nhân.')::text,x.starts
FROM public."Supplier" s JOIN ctx_supplier q USING(supplier_id) CROSS JOIN ctx_settings x ON CONFLICT DO NOTHING;
UPDATE public."Supplier" s SET supplier_name=CASE WHEN s.supplier_name ~ ' \(CASMS\)$' AND s.supplier_type IN ('CAPSTONE_SERVICE','ENTERTAINMENT') AND NOT EXISTS(SELECT 1 FROM public."Supplier" d WHERE d.supplier_id<>s.supplier_id AND lower(d.supplier_name)=lower(regexp_replace(s.supplier_name,' \(CASMS\)$',''))) THEN regexp_replace(s.supplier_name,' \(CASMS\)$','') ELSE s.supplier_name END,
 contact_name=CASE WHEN pg_temp.ctx_dirty(s.contact_name) OR s.contact_name ~* '(CASMS|điều phối đối tác|không có đầu mối|unknown)' THEN q.contact_label ELSE s.contact_name END,
 contact_email=CASE WHEN nullif(btrim(s.contact_email),'') IS NULL OR s.contact_email ~* '(@example\.(invalid|com|org|net)$|@.*\.invalid$|^ops\+)' THEN left(q.slug,48)||'-'||lpad(q.seq::text,3,'0')||'@doitac.ocevie.example' ELSE s.contact_email END,
 contact_phone=CASE WHEN nullif(btrim(s.contact_phone),'') IS NULL OR s.contact_phone IN ('-','—','N/A','0000000000') THEN (2100+q.seq)::text ELSE s.contact_phone END,
 notes=CASE WHEN pg_temp.ctx_dirty(s.notes) OR s.notes ~* '(hư cấu|không đại diện|đầu mối|nguồn tham khảo)' THEN left('Đối tác cung ứng '||q.cap_label||'. Điều phối lịch, số lượng và chi phí theo phạm vi hợp đồng. Đầu mối liên hệ theo danh bạ điều phối nội bộ.',1000) ELSE s.notes END,
 verification_notes=CASE WHEN pg_temp.ctx_dirty(s.verification_notes) OR s.verification_notes ~* '(nội bộ đồ án|tham chiếu|không phải)' THEN left('Hồ sơ cung ứng đã được rà soát. Phạm vi hợp tác: '||q.cap_label||'. Điều kiện thực hiện theo hợp đồng và lịch phục vụ đã thống nhất.',1000) ELSE s.verification_notes END,
 verified_by=coalesce(s.verified_by,x.actor_id),verified_at=coalesce(s.verified_at,x.starts::timestamptz),updated_at=now()
FROM ctx_supplier q CROSS JOIN ctx_settings x WHERE s.supplier_id=q.supplier_id;
-- Business-facing copy only; preserve IDs, rates, revisions, document refs and historical assignments.
UPDATE public."SupplierContract" k SET terms='Phạm vi và đơn giá áp dụng theo danh mục cung ứng của hợp đồng. Hai bên thống nhất lịch phục vụ, số lượng và thay đổi trước khi thực hiện. Nghiệm thu theo khối lượng hoàn thành; thanh toán bằng VND theo đối soát. Dịch vụ phát sinh chỉ thực hiện khi được xác nhận.'
WHERE k.contract_code LIKE 'CP26-%' AND k.status='ACTIVE' AND pg_temp.ctx_dirty(k.terms);
UPDATE public."SupplierContractOffering" o SET terms=concat('Cung ứng theo đơn vị ',o.unit,'. ',CASE WHEN o.max_quantity IS NOT NULL THEN 'Hạn mức '||o.max_quantity||' đơn vị theo điều kiện hợp đồng. ' ELSE '' END,'Điều phối lịch và số lượng trước khi phục vụ; nghiệm thu theo khối lượng thực hiện.')
FROM public."SupplierContract" k WHERE k.contract_id=o.contract_id AND k.contract_code LIKE 'CP26-%' AND o.retired_at IS NULL AND pg_temp.ctx_dirty(o.terms);
UPDATE public."SupplierContractOffering" o SET retired_reason='Phạm vi cung ứng không còn phù hợp với năng lực hoặc cấu hình dịch vụ.' FROM public."SupplierContract" k WHERE k.contract_id=o.contract_id AND o.retired_at IS NOT NULL AND o.retired_reason LIKE 'CAPSTONE:%';
UPDATE public."SupplierMenu" m SET evidence='Danh mục phục vụ theo hợp đồng; quy cách, đơn giá và phạm vi áp dụng được xác nhận trong phiên bản này.' WHERE m.menu_code LIKE 'CP26-%' AND m.status='ACTIVE' AND pg_temp.ctx_dirty(m.evidence);
UPDATE public."SupplierMenuItem" i SET evidence='Quy cách và đơn giá theo danh mục cung ứng; thuế áp dụng theo mã thuế của mặt hàng.' FROM public."SupplierMenu" m WHERE m.menu_id=i.menu_id AND m.menu_code LIKE 'CP26-%' AND m.status='ACTIVE' AND pg_temp.ctx_dirty(i.evidence);
UPDATE public."SupplierWorkforceTeam" t SET team_name=regexp_replace(t.team_name,'[[:space:]]*\(CASMS\)[[:space:]]*$','','i'),evidence='Cơ cấu nhân sự và định mức phục vụ theo quy mô hành khách, số ngày khai thác và phạm vi hợp đồng.' WHERE t.team_code LIKE 'CP26-%' AND t.status='ACTIVE' AND (pg_temp.ctx_dirty(t.evidence) OR t.team_name LIKE '%(CASMS)');
UPDATE public."ShipWorkforceRequirement" r SET evidence='Định mức bố trí nhân sự theo quy mô phục vụ và cơ cấu chức danh đã thiết lập trong hệ thống.' WHERE r.requirement_code LIKE 'CP26-REQ-%' AND r.status='APPROVED' AND pg_temp.ctx_dirty(r.evidence);
UPDATE public."InsuranceReferencePlan" p SET coverage_note=concat('Bảo hiểm du lịch theo mức ',CASE p.risk_level WHEN 'LOW' THEN 'cơ bản' WHEN 'MEDIUM' THEN 'mở rộng' ELSE 'nâng cao' END,'. Phí tính theo người và ngày. Phạm vi, quyền lợi và điều khoản loại trừ được xác định trong phương án bảo hiểm của từng chuyến.') WHERE p.plan_code LIKE 'CP26-INS-%' AND p.status='ESTIMATE' AND pg_temp.ctx_dirty(p.coverage_note);
-- D. Clean demonstrably invalid current menu links. Never delete used versions or historical financial data.
CREATE TEMP TABLE ctx_bad_program ON COMMIT DROP AS
SELECT DISTINCT m.menu_id,i.offering_id FROM public."SupplierMenuProgramItem" i JOIN public."SupplierMenu" m USING(menu_id)
LEFT JOIN public."SupplierContractOffering" anchor ON anchor.offering_id=m.offering_id JOIN public."SupplierContractOffering" o ON o.offering_id=i.offering_id JOIN public."SupplierContract" k ON k.contract_id=o.contract_id
WHERE m.status<>'RETIRED' AND (anchor.offering_id IS NULL OR o.contract_id IS DISTINCT FROM anchor.contract_id OR k.supplier_id<>m.supplier_id OR o.retired_at IS NOT NULL OR o.fulfillment_mode='MENU_ONLY' OR (o.service_id IS NULL AND o.activity_id IS NULL) OR (m.service_id IS NOT NULL AND o.service_id IS NULL) OR (m.activity_id IS NOT NULL AND o.activity_id IS NULL));
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CTX_BAD_MENU',menu_id::text,'REPO_REFERENCE','V61/V211 menu link audit','Liên kết chương trình không phù hợp hợp đồng; bản nháp được sửa hoặc bản có lịch sử được ngừng áp dụng.',DATE '2026-12-08' FROM ctx_bad_program GROUP BY menu_id ON CONFLICT DO NOTHING;
UPDATE public."SupplierMenu" m SET status='RETIRED' WHERE m.status='ACTIVE' AND EXISTS(SELECT 1 FROM ctx_bad_program b WHERE b.menu_id=m.menu_id);
DELETE FROM public."SupplierMenuProgramItem" i USING ctx_bad_program b,public."SupplierMenu" m WHERE i.menu_id=b.menu_id AND i.offering_id=b.offering_id AND m.menu_id=i.menu_id AND m.status IN ('DRAFT','ESTIMATE') AND NOT pg_temp.ctx_has_ref('public."SupplierMenu"','menu_id',m.menu_id,'public."SupplierMenuProgramItem"');
-- Draft source with wrong supplier/capability is not a valid live offering; retire without affecting prior assignments.
UPDATE public."SupplierContractOffering" o SET retired_at=now(),retired_reason='Phạm vi cung ứng không phù hợp với năng lực nhà cung cấp.' FROM public."SupplierContract" k
WHERE o.contract_id=k.contract_id AND o.retired_at IS NULL AND k.status IN ('DRAFT','ACTIVE') AND NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=k.supplier_id AND c.capability=CASE WHEN o.service_id IS NOT NULL THEN 'ONBOARD_SERVICE' WHEN o.activity_id IS NOT NULL THEN 'ONBOARD_ACTIVITY' WHEN o.excursion_id IS NOT NULL THEN 'SHORE_TOUR' WHEN upper(o.workforce_position) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END);
UPDATE public."SupplierMenu" m SET status='RETIRED' FROM public."SupplierContractOffering" o WHERE m.offering_id=o.offering_id AND m.status IN ('ACTIVE','DRAFT','ESTIMATE') AND o.retired_at IS NOT NULL;
UPDATE public."SupplierWorkforceTeam" t SET status='RETIRED',revision=revision+1 WHERE t.status<>'RETIRED' AND (NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=t.supplier_id AND c.capability=CASE WHEN t.team_type='HOUSEKEEPING' THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END) OR EXISTS(SELECT 1 FROM public."SupplierContractOffering" o WHERE o.offering_id=t.offering_id AND o.retired_at IS NOT NULL));
UPDATE public."SupplierWorkforceMember" m SET status='INACTIVE',revision=revision+1 WHERE m.status<>'INACTIVE' AND NOT EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=m.supplier_id AND c.capability=CASE WHEN upper(m.position_code) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY') THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END);
-- Remaining invalid draft links belong to a referenced menu; withdraw the version rather than deleting history.
UPDATE public."SupplierMenu" m SET status='RETIRED' WHERE m.status IN ('DRAFT','ESTIMATE') AND EXISTS(SELECT 1 FROM ctx_bad_program b JOIN public."SupplierMenuProgramItem" i ON i.menu_id=b.menu_id AND i.offering_id=b.offering_id WHERE b.menu_id=m.menu_id);
DELETE FROM public."SupplierContractOffering" o USING public."SupplierContract" k WHERE o.contract_id=k.contract_id AND k.status='DRAFT' AND o.retired_at>=transaction_timestamp() AND o.retired_reason='Phạm vi cung ứng không phù hợp với năng lực nhà cung cấp.' AND NOT pg_temp.ctx_has_ref('public."SupplierContractOffering"','offering_id',o.offering_id);
-- D1b. Reconcile reusable shore definitions from existing geography and schedule data only.
-- No real port opening time or transfer duration is fabricated. Never create a CruiseStop or tour occurrence.
UPDATE public."ShoreExcursion" e SET estimated_duration_minutes=coalesce(e.estimated_duration_minutes,t.duration_minutes),
 meeting_point=CASE WHEN pg_temp.ctx_dirty(e.meeting_point) OR e.meeting_point IN ('-','—','TBD') THEN left('Khu vực đón khách tại '||p.port_name||' – nhận diện đoàn theo biển hướng dẫn',250) ELSE e.meeting_point END,
 location_text=coalesce(nullif(btrim(e.location_text),''),left(d.destination_name,255)),updated_at=now()
FROM public."Port" p,public."Destination" d,public."ShoreExcursionScheduleTemplate" t
WHERE e.port_id=p.port_id AND e.destination_id=d.destination_id AND d.country_code=p.country_code AND t.shore_excursion_id=e.shore_excursion_id AND e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.definition_status IN ('DRAFT','ACTIVE')
AND (e.estimated_duration_minutes IS NULL OR pg_temp.ctx_dirty(e.meeting_point) OR e.meeting_point IN ('-','—','TBD') OR nullif(btrim(e.location_text),'') IS NULL);
-- Reuse actual supplier link when the provider is already eligible. Scope the new agreement to the existing definition.
CREATE TEMP TABLE ctx_shore_gap ON COMMIT DROP AS
SELECT e.shore_excursion_id,e.excursion_code,e.excursion_name,e.supplier_id,e.price,e.maximum_capacity,
 md5('CASMS-CTX61:SHORE-CONTRACT:'||e.supplier_id)::uuid contract_id,md5('CASMS-CTX61:SHORE-OFFER:'||e.shore_excursion_id)::uuid offering_id
FROM public."ShoreExcursion" e JOIN public."Port" p USING(port_id) JOIN public."Destination" d ON d.destination_id=e.destination_id AND d.country_code=p.country_code JOIN public."Supplier" s USING(supplier_id)
WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.definition_status IN ('DRAFT','ACTIVE') AND p.status='ACTIVE' AND d.status='ACTIVE' AND p.country_code='VN'
AND e.price>=0 AND e.currency_code='VND' AND e.estimated_duration_minutes>0 AND e.minimum_participants>0 AND e.maximum_capacity>=e.minimum_participants AND e.required_staff_count>0 AND nullif(btrim(e.meeting_point),'') IS NOT NULL
AND s.status='ACTIVE' AND s.verification_status='VERIFIED' AND s.engagement_type IS NOT NULL AND coalesce(s.supplier_type,'') NOT IN ('INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY')
AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='SHORE_TOUR')
AND EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id)
AND NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) WHERE o.excursion_id=e.shore_excursion_id AND k.supplier_id=e.supplier_id AND k.status='ACTIVE' AND k.valid_from<=CURRENT_DATE AND k.valid_to>=CURRENT_DATE AND o.retired_at IS NULL);
INSERT INTO public."SupplierContract"(contract_id,supplier_id,contract_code,version,status,valid_from,valid_to,signed_on,document_ref,terms,created_by,engagement_type)
SELECT DISTINCT g.contract_id,g.supplier_id,'CTX26-TOUR',1,'ACTIVE',x.starts,x.ends,x.starts,'OCEVIE/TOUR/CTX26/'||substr(md5(g.supplier_id::text),1,10),'Đón, hướng dẫn và trả khách theo chương trình tham quan. Giá và hạn mức áp dụng theo từng tour; điều phối viên xác nhận lịch và thời hạn trở lại tàu. Nghiệm thu theo số khách thực tế.',x.actor_id,'SHORT_TERM' FROM ctx_shore_gap g CROSS JOIN ctx_settings x ON CONFLICT(contract_id) DO NOTHING;
INSERT INTO public."SupplierContractOffering"(offering_id,contract_id,offering_code,excursion_id,unit,unit_cost,currency,max_quantity,terms,cost_component,fulfillment_mode,menu_goods_included_in_contract)
SELECT g.offering_id,g.contract_id,'CTX26-'||g.excursion_code,g.shore_excursion_id,'PERSON_TRIP',round(g.price*0.75/1000)*1000,'VND',g.maximum_capacity,'Giá vốn theo khách trong chương trình; đón trả khách và điều phối theo lịch được thống nhất.','ALL_IN','SERVICE_ONLY',false FROM ctx_shore_gap g ON CONFLICT(offering_id) DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CAPSTONE_OFFER',offering_id::text,'ESTIMATE','V61/V211: existing shore definition',jsonb_build_object('origin','CAPSTONE_SCENARIO','scope','DOMESTIC','operationalInApplication',true,'costBasis','75% existing tour reference price; scenario only')::text,DATE '2026-12-08' FROM ctx_shore_gap ON CONFLICT DO NOTHING;
UPDATE public."ShoreExcursion" e SET definition_status='ACTIVE',updated_at=now()
FROM public."Port" p,public."Destination" d,public."Supplier" s WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.definition_status='DRAFT' AND e.port_id=p.port_id AND e.destination_id=d.destination_id AND p.country_code=d.country_code AND p.status='ACTIVE' AND d.status='ACTIVE' AND s.supplier_id=e.supplier_id AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
AND e.price>=0 AND e.currency_code='VND' AND e.estimated_duration_minutes>0 AND e.minimum_participants>0 AND e.maximum_capacity>=e.minimum_participants AND e.required_staff_count>0 AND nullif(btrim(e.meeting_point),'') IS NOT NULL
AND EXISTS(SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id)
AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='SHORE_TOUR')
AND EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) WHERE o.excursion_id=e.shore_excursion_id AND k.supplier_id=e.supplier_id AND k.status='ACTIVE' AND CURRENT_DATE BETWEEN k.valid_from AND k.valid_to AND o.retired_at IS NULL);

-- D2. Fill context coverage for eligible local catalogue additions not covered by V60.
-- Never invent a real business's scope. Use a distinct internal commercial scenario partner.
CREATE TEMP TABLE ctx_missing_resource ON COMMIT DROP AS
WITH resource AS (
 SELECT 'SERVICE'::text kind,s.service_id resource_id,s.service_code code,s.service_name label,sc.category_code::text grp,s.price,coalesce(nullif(s.unit_code,''),'USE') unit,coalesce(s.capacity,100) cap,
 CASE WHEN s.service_code IN ('MD-SVC-003','MD-SVC-029') OR sc.category_code='MD-RETAIL' THEN 'MENU_ONLY' ELSE 'SERVICE_ONLY' END mode
 FROM public."Service" s JOIN public."ServiceCategory" sc USING(service_category_id) WHERE s.status='ACTIVE' AND s.currency_code='VND' AND s.price>=0
 UNION ALL SELECT 'ACTIVITY',a.onboard_activity_id,a.activity_code,a.activity_name,'ACTIVITY',a.price,'SESSION',a.capacity,'SERVICE_ONLY'
 FROM public."OnboardActivity" a WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.status='PLANNED' AND a.currency_code='VND' AND a.price>=0 AND a.capacity>0 AND NOT (a.internal_guidance_allowed AND a.price=0)
), valid AS (
 SELECT o.*,k.supplier_id FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" s ON s.supplier_id=k.supplier_id
 WHERE o.retired_at IS NULL AND k.status='ACTIVE' AND k.valid_from<=CURRENT_DATE AND k.valid_to>=CURRENT_DATE AND o.currency='VND' AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
 AND coalesce(s.supplier_type,'') NOT IN ('INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY') AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
)
SELECT r.*,md5('CASMS-CTX61:PARTNER:'||kind||':'||grp)::uuid supplier_id,md5('CASMS-CTX61:AGREEMENT:'||kind||':'||grp)::uuid contract_id,md5('CASMS-CTX61:OFFER:'||kind||':'||resource_id)::uuid offering_id
FROM resource r WHERE NOT EXISTS(SELECT 1 FROM valid v WHERE CASE r.kind WHEN 'SERVICE' THEN v.service_id=r.resource_id ELSE v.activity_id=r.resource_id END
AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=v.supplier_id AND c.capability=CASE r.kind WHEN 'SERVICE' THEN 'ONBOARD_SERVICE' ELSE 'ONBOARD_ACTIVITY' END));
CREATE TEMP TABLE ctx_gap_partner ON COMMIT DROP AS
SELECT DISTINCT supplier_id,contract_id,kind,grp,CASE grp WHEN 'MD-DINING' THEN 'Hải Đăng Ẩm thực' WHEN 'MD-BEVERAGE' THEN 'Hải Đăng Đồ uống' WHEN 'MD-WELLNESS' THEN 'Hải Đăng Chăm sóc sức khỏe' WHEN 'MD-HOUSEKEEPING' THEN 'Hải Đăng Dịch vụ buồng phòng' WHEN 'MD-CONNECTIVITY' THEN 'Hải Đăng Kết nối' WHEN 'MD-GUEST' THEN 'Hải Đăng Hỗ trợ hành khách' WHEN 'MD-FAMILY' THEN 'Hải Đăng Gia đình' WHEN 'MD-PHOTO' THEN 'Hải Đăng Studio' WHEN 'MD-RETAIL' THEN 'Hải Đăng Bán lẻ' WHEN 'ACTIVITY' THEN 'Hải Đăng Giải trí' ELSE 'Hải Đăng Dịch vụ - '||grp END label,
CASE grp WHEN 'MD-DINING' THEN 'CATERING' WHEN 'MD-BEVERAGE' THEN 'CATERING' WHEN 'MD-WELLNESS' THEN 'SPA' WHEN 'MD-RETAIL' THEN 'RETAIL' WHEN 'MD-PHOTO' THEN 'PHOTO' WHEN 'MD-CONNECTIVITY' THEN 'CONNECTIVITY' WHEN 'ACTIVITY' THEN 'ENTERTAINMENT' ELSE 'SERVICE_PROVIDER' END partner_type
FROM ctx_missing_resource;
INSERT INTO public."Supplier"(supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,status,verification_status,verified_by,verified_at,verification_notes,engagement_type,notes,created_at,updated_at)
SELECT q.supplier_id,q.label,q.partner_type,'Bộ phận điều phối dịch vụ',(2500+row_number() OVER(ORDER BY q.grp))::text,left(pg_temp.ctx_slug(q.label),48)||'@doitac.ocevie.example','ACTIVE','VERIFIED',x.actor_id,now(),'Hồ sơ cung ứng đã được rà soát theo phạm vi hợp tác.','SHORT_TERM','Cung ứng theo lịch và hạn mức của hợp đồng.',now(),now() FROM ctx_gap_partner q CROSS JOIN ctx_settings x ON CONFLICT(supplier_id) DO NOTHING;
INSERT INTO public."SupplierCapability"(supplier_id,capability) SELECT supplier_id,CASE kind WHEN 'ACTIVITY' THEN 'ONBOARD_ACTIVITY' ELSE 'ONBOARD_SERVICE' END FROM ctx_gap_partner ON CONFLICT DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on) SELECT 'CTX_SUPPLIER',supplier_id::text,'ESTIMATE','V61/V211','Nhà cung cấp hư cấu độc lập. Thông tin liên hệ là danh bạ nội bộ, không phải doanh nghiệp hoặc số điện thoại công khai.',DATE '2026-12-08' FROM ctx_gap_partner ON CONFLICT DO NOTHING;
INSERT INTO public."SupplierContract"(contract_id,supplier_id,contract_code,version,status,valid_from,valid_to,signed_on,document_ref,terms,created_by,engagement_type)
SELECT q.contract_id,q.supplier_id,'CTX26-'||q.grp,1,'ACTIVE',x.starts,x.ends,x.starts,'OCEVIE/CTX26/'||q.grp,'Cung ứng theo lịch, giá vốn và hạn mức đã thống nhất. Nghiệm thu theo khối lượng thực hiện; thanh toán bằng VND theo kỳ đối soát.',x.actor_id,'SHORT_TERM' FROM ctx_gap_partner q CROSS JOIN ctx_settings x ON CONFLICT(contract_id) DO NOTHING;
INSERT INTO public."SupplierContractOffering"(offering_id,contract_id,offering_code,service_id,activity_id,unit,unit_cost,currency,max_quantity,terms,cost_component,fulfillment_mode,menu_goods_included_in_contract)
SELECT r.offering_id,r.contract_id,'CTX26-'||r.code,CASE WHEN r.kind='SERVICE' THEN r.resource_id END,CASE WHEN r.kind='ACTIVITY' THEN r.resource_id END,
 CASE WHEN r.mode='MENU_ONLY' THEN 'SESSION' ELSE r.unit END,CASE WHEN r.mode='MENU_ONLY' THEN 500000 WHEN r.kind='ACTIVITY' THEN greatest(350000,round(r.price*r.cap*0.45/1000)*1000) WHEN r.price=0 THEN 15000 ELSE greatest(1000,round(r.price*0.60/1000)*1000) END,'VND',CASE WHEN r.mode='MENU_ONLY' THEN 30 ELSE greatest(1,r.cap) END,
 'Cung ứng theo lịch phục vụ và hạn mức của hợp đồng. Điều phối số lượng trước khi thực hiện.',CASE WHEN r.mode='MENU_ONLY' THEN 'DIRECT_NON_LABOR' ELSE 'ALL_IN' END,r.mode,false FROM ctx_missing_resource r ON CONFLICT(offering_id) DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on) SELECT 'CAPSTONE_OFFER',offering_id::text,'ESTIMATE','V61/V211',jsonb_build_object('origin','CAPSTONE_SCENARIO','scope','DOMESTIC','operationalInApplication',true,'priceBasis',CASE WHEN mode='MENU_ONLY' THEN '500000 VND setup/session' WHEN kind='ACTIVITY' THEN '45% projected full-capacity revenue, min 350000' ELSE '60% sale price or 15000 free service' END)::text,DATE '2026-12-08' FROM ctx_missing_resource ON CONFLICT DO NOTHING;
-- D3. Reconcile missing product menus for CURRENT scenario offerings, using the exact context's existing products first.
-- Never map products solely because a supplier exists. No financial snapshot is updated.
CREATE TEMP TABLE ctx_menu_gap ON COMMIT DROP AS
SELECT o.offering_id,k.supplier_id,k.contract_id,o.service_id,o.activity_id,o.fulfillment_mode,k.valid_from,k.valid_to,
 s.service_name,s.service_code,sc.category_code,a.activity_name,md5('CASMS-CTX61:MENU:'||o.offering_id)::uuid menu_id,
 (SELECT m.menu_id FROM public."SupplierMenu" m JOIN public."SupplierContractOffering" mo ON mo.offering_id=m.offering_id
 WHERE m.status='ACTIVE' AND m.service_id IS NOT DISTINCT FROM o.service_id AND m.activity_id IS NOT DISTINCT FROM o.activity_id AND mo.retired_at IS NULL
 AND EXISTS(SELECT 1 FROM public."SupplierMenuItem" i JOIN public."Product" p USING(product_id) WHERE i.menu_id=m.menu_id AND i.enabled AND p.status='ACTIVE' AND p.currency_code='VND') ORDER BY (m.supplier_id=k.supplier_id) DESC,m.version DESC,m.menu_id LIMIT 1) source_menu_id
FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" sp ON sp.supplier_id=k.supplier_id LEFT JOIN public."Service" s USING(service_id) LEFT JOIN public."ServiceCategory" sc ON sc.service_category_id=s.service_category_id LEFT JOIN public."OnboardActivity" a ON a.onboard_activity_id=o.activity_id
WHERE k.status='ACTIVE' AND k.valid_from<=CURRENT_DATE AND k.valid_to>=CURRENT_DATE AND o.retired_at IS NULL AND o.fulfillment_mode IN ('MENU_ONLY','HYBRID') AND (o.service_id IS NOT NULL OR o.activity_id IS NOT NULL) AND sp.status='ACTIVE' AND sp.verification_status='VERIFIED'
AND (k.contract_code LIKE 'CP26-%' OR k.contract_code LIKE 'CTX26-%')
AND NOT EXISTS(SELECT 1 FROM public."SupplierMenu" m JOIN public."SupplierMenuItem" i USING(menu_id) JOIN public."Product" p USING(product_id) WHERE m.offering_id=o.offering_id AND m.supplier_id=k.supplier_id AND m.status='ACTIVE' AND m.effective_from<=CURRENT_DATE AND (m.effective_to IS NULL OR m.effective_to>CURRENT_DATE) AND i.enabled AND p.status='ACTIVE');
CREATE TEMP TABLE ctx_menu_product ON COMMIT DROP AS
SELECT g.menu_id,p.product_id,i.item_code,i.display_name,i.portion_description,i.unit_code,i.unit_cost_vnd,i.reference_sale_price_vnd,i.tax_code,i.tax_included
FROM ctx_menu_gap g JOIN public."SupplierMenuItem" i ON i.menu_id=g.source_menu_id JOIN public."Product" p USING(product_id) WHERE i.enabled AND p.status='ACTIVE' AND p.currency_code='VND'
UNION ALL SELECT g.menu_id,p.product_id,p.product_code,p.product_name,left(coalesce(nullif(btrim(p.description),''),p.product_name),250),'ITEM',greatest(1,round(p.unit_price*0.60)),round(p.unit_price),'VAT_STANDARD',false
FROM ctx_menu_gap g CROSS JOIN public."Product" p WHERE g.source_menu_id IS NULL AND p.status='ACTIVE' AND p.currency_code='VND' AND p.unit_price>0 AND (
 (g.category_code='MD-DINING' AND p.product_code LIKE 'CP26-FOOD-%') OR (g.category_code='MD-BEVERAGE' AND p.product_code ~ '^OP-PROD-(00[1-9]|01[0-9]|020)$') OR (g.category_code='MD-PHOTO' AND p.product_type IN ('PHOTO','PHOTO_PRODUCT','PHOTOGRAPHY'))
 OR (g.category_code='MD-RETAIL' AND CASE g.service_code WHEN 'OP-SVC-033' THEN p.product_type='SOUVENIR' WHEN 'OP-SVC-034' THEN p.product_type IN ('TRAVEL','ACCESSORY') WHEN 'OP-SVC-035' THEN p.product_type='BEACH' WHEN 'OP-SVC-036' THEN p.product_type='PERSONAL_CARE' ELSE p.product_type IN ('SOUVENIR','TRAVEL','ACCESSORY','BEACH','PERSONAL_CARE') END));
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,service_id,activity_id,menu_code,menu_name,version,status,effective_from,effective_to,evidence)
SELECT g.menu_id,g.supplier_id,g.offering_id,g.service_id,g.activity_id,'CTX26-MENU-'||substr(md5(g.offering_id::text),1,20),left('Danh mục - '||coalesce(g.service_name,g.activity_name),200),1,'ACTIVE',g.valid_from,g.valid_to+1,'Danh mục mặt hàng phục vụ theo phạm vi hợp đồng.' FROM ctx_menu_gap g WHERE EXISTS(SELECT 1 FROM ctx_menu_product p WHERE p.menu_id=g.menu_id) ON CONFLICT(menu_id) DO NOTHING;
INSERT INTO public."SupplierMenuItem"(menu_item_id,menu_id,product_id,item_code,display_name,portion_description,unit_code,unit_cost_vnd,reference_sale_price_vnd,currency,tax_code,tax_included,enabled,evidence)
SELECT md5('CASMS-CTX61:MENUITEM:'||p.menu_id||':'||p.item_code)::uuid,p.menu_id,p.product_id,p.item_code,p.display_name,coalesce(nullif(btrim(p.portion_description),''),'Một đơn vị theo quy cách sản phẩm'),p.unit_code,p.unit_cost_vnd,p.reference_sale_price_vnd,'VND',p.tax_code,p.tax_included,true,'Quy cách và đơn giá theo danh mục cung ứng.' FROM ctx_menu_product p ON CONFLICT(menu_id,item_code) DO NOTHING;
INSERT INTO public."SupplierMenuProgramItem"(menu_id,offering_id,sort_order) SELECT g.menu_id,g.offering_id,0 FROM ctx_menu_gap g JOIN public."SupplierMenu" m USING(menu_id) WHERE g.fulfillment_mode='HYBRID' ON CONFLICT DO NOTHING;
-- Complete display-only program lists for newly generated SERVICE_ONLY offerings.
CREATE TEMP TABLE ctx_program_menu ON COMMIT DROP AS
SELECT DISTINCT ON (r.contract_id,r.kind) r.contract_id,r.supplier_id,r.kind,r.resource_id,r.offering_id,md5('CASMS-CTX61:PROGRAM:'||r.contract_id||':'||r.kind)::uuid menu_id FROM ctx_missing_resource r WHERE r.mode='SERVICE_ONLY' ORDER BY r.contract_id,r.kind,r.offering_id;
INSERT INTO public."SupplierMenu"(menu_id,supplier_id,offering_id,service_id,activity_id,menu_code,menu_name,version,status,effective_from,effective_to,evidence)
SELECT m.menu_id,m.supplier_id,m.offering_id,CASE WHEN m.kind='SERVICE' THEN m.resource_id END,CASE WHEN m.kind='ACTIVITY' THEN m.resource_id END,'CTX26-PROGRAM-'||substr(md5(m.menu_id::text),1,20),CASE WHEN m.kind='SERVICE' THEN 'Danh mục dịch vụ' ELSE 'Danh mục hoạt động' END,1,'ACTIVE',x.starts,x.ends+1,'Phạm vi phục vụ theo các lựa chọn trong hợp đồng.' FROM ctx_program_menu m CROSS JOIN ctx_settings x ON CONFLICT(menu_id) DO NOTHING;
INSERT INTO public."SupplierMenuProgramItem"(menu_id,offering_id,sort_order)
SELECT m.menu_id,r.offering_id,row_number() OVER(PARTITION BY m.menu_id ORDER BY r.code)::int FROM ctx_program_menu m JOIN ctx_missing_resource r ON r.contract_id=m.contract_id AND r.kind=m.kind AND r.mode='SERVICE_ONLY' ON CONFLICT DO NOTHING;

-- D4. Complete the remaining canonical shop/snack/creative/wellness products using compatible retail contexts.
-- Existing ACTIVE seed menu is changed only if none of its items has ever been selected for a voyage.
-- If a menu has history, leave it untouched and report the uncovered product for a new menu revision.
CREATE TEMP TABLE ctx_unlinked_product ON COMMIT DROP AS
SELECT p.product_id,p.product_code,p.product_name,p.description,p.unit_price,
 CASE WHEN p.product_code ~ '^OP-PROD-0(2[1-9]|3[0-9]|40)$' THEN 'SNACK'
 WHEN p.product_type='FAMILY' AND p.product_code ~ '^OP-PROD-' THEN 'FAMILY'
 WHEN p.product_type='WELLNESS' AND p.product_code ~ '^OP-PROD-' THEN 'WELLNESS' END grp
FROM public."Product" p WHERE p.status='ACTIVE' AND p.currency_code='VND' AND p.unit_price>0
AND (p.product_code ~ '^OP-PROD-0(2[1-9]|3[0-9]|40)$' OR (p.product_code ~ '^OP-PROD-' AND p.product_type IN ('FAMILY','WELLNESS')))
AND NOT EXISTS(SELECT 1 FROM public."SupplierMenuItem" i JOIN public."SupplierMenu" m USING(menu_id) JOIN public."SupplierContractOffering" o ON o.offering_id=m.offering_id JOIN public."SupplierContract" k USING(contract_id) WHERE i.product_id=p.product_id AND i.enabled AND m.status='ACTIVE' AND o.retired_at IS NULL AND k.status='ACTIVE' AND CURRENT_DATE BETWEEN k.valid_from AND k.valid_to AND m.effective_from<=CURRENT_DATE AND (m.effective_to IS NULL OR m.effective_to>CURRENT_DATE));
CREATE TEMP TABLE ctx_extra_product ON COMMIT DROP AS
SELECT p.*,z.menu_id FROM ctx_unlinked_product p JOIN LATERAL (
 SELECT m.menu_id FROM public."SupplierMenu" m JOIN public."SupplierContractOffering" o ON o.offering_id=m.offering_id JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" sp ON sp.supplier_id=m.supplier_id JOIN public."Service" s ON s.service_id=m.service_id JOIN public."ServiceCategory" sc ON sc.service_category_id=s.service_category_id
 WHERE m.status='ACTIVE' AND m.effective_from<=CURRENT_DATE AND (m.effective_to IS NULL OR m.effective_to>CURRENT_DATE) AND k.supplier_id=m.supplier_id AND k.status='ACTIVE' AND CURRENT_DATE BETWEEN k.valid_from AND k.valid_to AND o.retired_at IS NULL AND o.fulfillment_mode IN ('MENU_ONLY','HYBRID') AND sp.status='ACTIVE' AND sp.verification_status='VERIFIED'
 AND (m.menu_code LIKE 'CP26-%' OR m.menu_code LIKE 'CTX26-%')
 AND (p.grp='SNACK' AND sc.category_code IN ('MD-BEVERAGE','MD-DINING') OR p.grp='FAMILY' AND s.service_code='OP-SVC-033' OR p.grp='WELLNESS' AND s.service_code='OP-SVC-036')
 AND NOT EXISTS(SELECT 1 FROM public."SupplierMenuItem" i JOIN public."CruiseSupplierMenuItem" c USING(menu_item_id) WHERE i.menu_id=m.menu_id)
 ORDER BY CASE WHEN p.grp='SNACK' AND sc.category_code='MD-BEVERAGE' THEN 0 ELSE 1 END,m.menu_code,m.menu_id LIMIT 1
) z ON true;
INSERT INTO public."SupplierMenuItem"(menu_item_id,menu_id,product_id,item_code,display_name,portion_description,unit_code,unit_cost_vnd,reference_sale_price_vnd,currency,tax_code,tax_included,enabled,evidence)
SELECT md5('CASMS-CTX61:EXTRA-PRODUCT:'||p.menu_id||':'||p.product_id)::uuid,p.menu_id,p.product_id,p.product_code,p.product_name,left(coalesce(nullif(btrim(p.description),''),p.product_name),250),'ITEM',greatest(1,round(p.unit_price*0.60)),round(p.unit_price),'VND','VAT_STANDARD',false,true,'Mặt hàng bán theo đơn vị niêm yết và số lượng thực tế.' FROM ctx_extra_product p ON CONFLICT(menu_id,item_code) DO NOTHING;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CTX_MENU_PRODUCT',p.product_code,'ESTIMATE','V61/V211 category mapping','Thực phẩm ăn nhẹ tại điểm ẩm thực, vật phẩm sáng tạo tại quầy lưu niệm, sản phẩm chăm sóc tại quầy đồ dùng cá nhân; giá vốn nội bộ 60% giá tham chiếu.',DATE '2026-12-08' FROM ctx_extra_product p ON CONFLICT DO NOTHING;

-- E. Provide an approved context cost reference from each valid contract's authoritative offering.
-- One reference per catalogue resource; no duplicate commercial price authority.
CREATE TEMP TABLE ctx_offer ON COMMIT DROP AS
SELECT DISTINCT ON (kind,resource_id) z.* FROM (
 SELECT o.offering_id,k.supplier_id,k.valid_from,k.valid_to,o.unit,o.unit_cost,o.cost_component,o.service_id,o.activity_id,o.excursion_id,
 CASE WHEN o.service_id IS NOT NULL THEN 'SERVICE' WHEN o.activity_id IS NOT NULL THEN 'ACTIVITY' ELSE 'SHORE' END kind,
 coalesce(o.service_id,o.activity_id,o.excursion_id) resource_id,coalesce(s.service_name,a.activity_name,e.excursion_name) label
 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) JOIN public."Supplier" sp ON sp.supplier_id=k.supplier_id
 LEFT JOIN public."Service" s USING(service_id) LEFT JOIN public."OnboardActivity" a ON a.onboard_activity_id=o.activity_id LEFT JOIN public."ShoreExcursion" e ON e.shore_excursion_id=o.excursion_id
 WHERE k.status='ACTIVE' AND k.valid_from<=CURRENT_DATE AND k.valid_to>=CURRENT_DATE AND o.retired_at IS NULL AND o.currency='VND' AND sp.status='ACTIVE' AND sp.verification_status='VERIFIED'
 AND (s.status='ACTIVE' OR (a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND NOT (a.internal_guidance_allowed AND a.price=0)) OR (e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.definition_status='ACTIVE' AND EXISTS(SELECT 1 FROM public."Port" p WHERE p.port_id=e.port_id AND p.country_code='VN')))
 AND EXISTS(SELECT 1 FROM public."SupplierCapability" c WHERE c.supplier_id=k.supplier_id AND c.capability=CASE WHEN o.service_id IS NOT NULL THEN 'ONBOARD_SERVICE' WHEN o.activity_id IS NOT NULL THEN 'ONBOARD_ACTIVITY' ELSE 'SHORE_TOUR' END)
 AND coalesce(sp.supplier_type,'') NOT IN ('INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY') AND NOT EXISTS(SELECT 1 FROM public."SupplierInternalShip" i WHERE i.supplier_id=sp.supplier_id)
) z ORDER BY kind,resource_id,valid_to DESC,offering_id;
-- Existing approved defaults retain precedence. Old unresolved/draft reference can remain nondefault.
UPDATE public."CatalogSupply" c SET is_default=false WHERE c.is_default AND c.status='ESTIMATE' AND c.source_type='UNRESOLVED' AND EXISTS(SELECT 1 FROM ctx_offer o WHERE o.service_id=c.service_id OR o.activity_id=c.activity_id OR o.excursion_id=c.excursion_id);
INSERT INTO public."CatalogSupply"(supply_id,supplier_id,service_id,activity_id,excursion_id,source_type,is_default,cost_unit,unit_cost_vnd,cost_component,status,evidence,effective_from,effective_to)
SELECT md5('CASMS-CTX61:SUPPLY:'||o.offering_id)::uuid,o.supplier_id,o.service_id,o.activity_id,o.excursion_id,'OUTSOURCED',NOT EXISTS(SELECT 1 FROM public."CatalogSupply" c WHERE c.is_default AND c.status<>'RETIRED' AND (o.service_id=c.service_id OR o.activity_id=c.activity_id OR o.excursion_id=c.excursion_id)),o.unit,o.unit_cost,o.cost_component,'APPROVED','Căn cứ đơn giá và điều khoản cung ứng đã thiết lập theo hợp đồng.',o.valid_from,o.valid_to
FROM ctx_offer o WHERE o.cost_component IN ('DIRECT_NON_LABOR','ALL_IN') AND NOT EXISTS(SELECT 1 FROM public."CatalogSupply" c WHERE c.status='APPROVED' AND c.source_type='OUTSOURCED' AND (o.service_id=c.service_id OR o.activity_id=c.activity_id OR o.excursion_id=c.excursion_id) AND c.effective_from<=CURRENT_DATE AND (c.effective_to IS NULL OR c.effective_to>=CURRENT_DATE)) ON CONFLICT(supply_id) DO NOTHING;
INSERT INTO public."EconomicsReferenceRate"(rate_code,name_vi,name_en,category,service_id,activity_id,excursion_id,unit,unit_cost,basis,component,scope,effective_from,effective_to,evidence,assumption,status)
SELECT 'CTX61-'||substr(md5(o.offering_id::text),1,24),left('Chi phí '||o.label,200),left('Supply cost - '||o.label,200),o.kind,o.service_id,o.activity_id,o.excursion_id,o.unit,o.unit_cost,CASE WHEN o.unit IN ('TRIP','DAY','CALL','SESSION','DEVICE_TRIP','SHIFT') THEN 'FIXED' ELSE 'VARIABLE' END,o.cost_component,'DOMESTIC',o.valid_from,o.valid_to,'Căn cứ đơn giá trong hợp đồng cung ứng.','Áp dụng theo đơn vị tính và hạn mức của nguồn cung được chọn.','APPROVED'
FROM ctx_offer o WHERE o.unit IN ('TRIP','DAY','CALL','PERSON_DAY','PERSON_TRIP','USE','SESSION','ITEM','DEVICE_TRIP','SHIFT') AND o.cost_component IN ('DIRECT_NON_LABOR','ALL_IN') AND NOT EXISTS(SELECT 1 FROM public."EconomicsReferenceRate" r WHERE r.status<>'RETIRED' AND (o.service_id=r.service_id OR o.activity_id=r.activity_id OR o.excursion_id=r.excursion_id) AND r.unit=o.unit AND r.effective_from<=CURRENT_DATE AND (r.effective_to IS NULL OR r.effective_to>=CURRENT_DATE)) ON CONFLICT(rate_code) DO NOTHING;
-- F. Policies, general regulations and published document catalogue (not cruise-specific policy assignments).
UPDATE public."CommercialPolicyCatalog" p SET description=CASE p.policy_code
 WHEN 'MD-POL-SAFETY' THEN 'Hành khách được hướng dẫn an toàn, điểm tập trung và cách liên hệ trợ giúp trước khi khởi hành. Đội vận hành kiểm tra các điều kiện sẵn sàng theo quy trình của chuyến.'
 WHEN 'MD-POL-SHORE' THEN 'Tour trên bờ áp dụng lịch đón, trả khách và thời gian dự phòng. Điều phối viên thông báo điểm tập trung và thời hạn trở lại tàu trước khi khách xuống cảng.'
 WHEN 'MD-POL-STAFF' THEN 'Nhân sự được phân công theo chức danh, năng lực và khung thời gian phù hợp. Quản lý kiểm tra sức chứa, lịch làm việc và xung đột phân công trước khi hoàn tất hồ sơ.'
 WHEN 'MD-POL-SALE' THEN 'Giá và quyền lợi sử dụng theo cấu hình đã được phê duyệt của chuyến. Báo giá thể hiện giá bán, ưu đãi, phí và thuế áp dụng; giao dịch đã xác nhận giữ nguyên điều kiện tại thời điểm mua.'
 WHEN 'MD-POL-ACCESS' THEN 'Tiếp nhận nhu cầu hỗ trợ của khách và bố trí phương án phù hợp với khả năng tiếp cận của tàu, cảng và địa điểm tham quan.' END,
 status='APPROVED',effective_from=coalesce(p.effective_from,x.starts::timestamptz),approved_by=coalesce(p.approved_by,x.actor_id),approved_at=coalesce(p.approved_at,now()),updated_at=now()
FROM ctx_settings x WHERE p.policy_code IN ('MD-POL-SAFETY','MD-POL-SHORE','MD-POL-STAFF','MD-POL-SALE','MD-POL-ACCESS') AND p.status='DRAFT';
UPDATE public."OperationalRegulation" r SET description='Hành khách tham gia hướng dẫn an toàn trước khởi hành, ghi nhớ điểm tập trung và tuân thủ chỉ dẫn của đội vận hành.',value='Bắt buộc',status='ACTIVE',updated_at=now() WHERE r.regulation_code='MD-REG-001' AND r.scope='GLOBAL' AND r.owning_cruise_id IS NULL AND r.status='DRAFT';
UPDATE public."RegulationDocumentVersion" d SET status='PUBLISHED',created_by=coalesce(d.created_by,x.actor_id),published_by=x.actor_id,published_at=now(),revision=d.revision+1
FROM ctx_settings x WHERE d.document_code IN ('POL-GUEST','POL-DOMESTIC','POL-INTERNATIONAL','POL-BOOKING') AND d.version=1 AND d.status='DRAFT' AND nullif(btrim(d.content_vi),'') IS NOT NULL AND nullif(btrim(d.content_en),'') IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM public."RegulationDocumentVersion" p WHERE p.document_code=d.document_code AND p.status='PUBLISHED' AND daterange(p.effective_from,p.effective_to,'[)') && daterange(d.effective_from,d.effective_to,'[)'));
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CTX_POLICY',policy_code,'REPO_REFERENCE','CASMS: chính sách vận hành nội bộ','Quy tắc nội bộ dành cho ứng dụng; không thay thế quy định pháp luật hoặc phê duyệt hàng hải.',DATE '2026-12-08' FROM public."CommercialPolicyCatalog" WHERE policy_code LIKE 'MD-POL-%' AND status='APPROVED' ON CONFLICT DO NOTHING;
-- G. Generic packages: preserve legacy templates, never create cruise bundles or cabin packages.
UPDATE public."TourPackage" p SET description=left(t.description,1000),updated_at=now() FROM public."CatalogTranslation" t WHERE p.owner_cruise_id IS NULL AND p.parent_package_id IS NULL AND t.entity_kind='PACKAGE' AND t.entity_code=p.package_code AND t.locale='vi' AND NOT pg_temp.ctx_dirty(t.description) AND pg_temp.ctx_dirty(p.description);
-- Only generic service/activity packages with valid catalogue components can be activated. V3 per-cruise packages remain a business action.
UPDATE public."TourPackage" p SET status='ACTIVE',updated_at=now() WHERE p.owner_cruise_id IS NULL AND p.parent_package_id IS NULL AND p.status='DRAFT' AND p.package_code LIKE 'OP-PKG-%' AND p.currency_code='VND' AND p.price>=0 AND NOT pg_temp.ctx_dirty(p.description)
AND (EXISTS(SELECT 1 FROM public."TourPackageService" z WHERE z.tour_package_id=p.tour_package_id) OR EXISTS(SELECT 1 FROM public."TourPackageActivity" z WHERE z.tour_package_id=p.tour_package_id))
AND NOT EXISTS(SELECT 1 FROM public."TourPackageExcursion" z WHERE z.tour_package_id=p.tour_package_id)
AND NOT EXISTS(SELECT 1 FROM public."TourPackageService" z JOIN public."Service" s USING(service_id) WHERE z.tour_package_id=p.tour_package_id AND (s.status<>'ACTIVE' OR NOT EXISTS(SELECT 1 FROM public."SupplierContractOffering" o JOIN public."SupplierContract" k USING(contract_id) WHERE o.service_id=s.service_id AND k.status='ACTIVE' AND o.retired_at IS NULL AND o.fulfillment_mode IN ('SERVICE_ONLY','HYBRID'))))
AND NOT EXISTS(SELECT 1 FROM public."TourPackageActivity" z JOIN public."OnboardActivity" a USING(onboard_activity_id) WHERE z.tour_package_id=p.tour_package_id AND (NOT a.catalog_entry OR a.cruise_id IS NOT NULL OR a.status<>'PLANNED'))
AND NOT EXISTS(SELECT 1 FROM public."BookingPassengerPackage" b WHERE b.tour_package_id=p.tour_package_id);
-- H. Staff selection context: materialize 120 existing ONBOARD_STAFF staged profiles with unreachable synthetic emails.
-- No management/admin account is created, no existing login credentials are reset, no email is sent.
CREATE TEMP TABLE ctx_staff_hash(employee_code text PRIMARY KEY,password_hash text NOT NULL) ON COMMIT DROP;
INSERT INTO ctx_staff_hash VALUES
('MD-EMP-0001','$2a$05$H8QBZFWQ0ZhEQ3MjWePeUeUu0GJDhyOZXlvDB7ypidopvM1D0xTeq'),
('MD-EMP-0002','$2a$05$HzffjH0a0smjRqEicUWdhO6mSeoh7Pb3vslBbJZJ7td0mUCJI307y'),
('MD-EMP-0003','$2a$05$q/A.XaHS321b6QJ.7QRuLeCEMfKlLUIq4LIYZ7071STLNBqvrDjGW'),
('MD-EMP-0004','$2a$05$jeX./l72pVQ8cLO94v1kYualEdUN2Bk8zyYZ3Kc6oJMafLr8D0v/2'),
('MD-EMP-0005','$2a$05$Rmh2ZD.6N0KInT9/XnwCvenVwJ7ywgFko/mIzugXTYcPOY0ODGMcW'),
('MD-EMP-0006','$2a$05$/.Y4BVss0klVZ3zcwayw4u1gIOeaVo688wEruiiZTsddOI780Q8Va'),
('MD-EMP-0007','$2a$05$kOgl9MAzFtLb3tjI2aQfReXlst4tg.CRmjeGovkQQ5ttzFgoaWkT6'),
('MD-EMP-0008','$2a$05$NKtZy0W5N.BwKrReKz1Gy.N4/1I3ajOqF62z0lPP7lDgz8Jb/7ojq'),
('MD-EMP-0009','$2a$05$AHVHjzqICfG2A.LocR8MauLv7pgFqKulKwhbN1.nwrG1Pcm45qFVS'),
('MD-EMP-0010','$2a$05$hh4XwFaTP9G0XRQdF0kC7ePemdk4q0uNyHIg86XhYQFyVsC5D8BGa'),
('MD-EMP-0011','$2a$05$offV/UPWnL1Kw1qf7PKiIuHHehAVztfZ6jasqzkInkOuDInzrQuIW'),
('MD-EMP-0012','$2a$05$CW/sMqO0rU1OYh3NtooZMe25B1FRqw5rh3xPxiwWM8i1qbpcGta76'),
('MD-EMP-0013','$2a$05$YU/KgWc2bDK2xhRRx2FNKuU.MxOaSZ8PaQrehlhY20lFqcWWhxSQ.'),
('MD-EMP-0014','$2a$05$.DeOyXyPX9T0JgfxLWLBbuXUgpeFAgewfiTTJLcjLCakJUahMG9Um'),
('MD-EMP-0015','$2a$05$bxRibo9gLzP0ZHK4uS8QA.kEtwFkHVoXu.9n6v2qQ3/CtofN/Z9V2'),
('MD-EMP-0016','$2a$05$6Ylxwdner448qm.UmE5rhufID4PLFbEv7XlR9q524z3ixWZoymgjO'),
('MD-EMP-0017','$2a$05$Su3FBTjQ3zMjYgJPLPVpnu0AKrKNQRhJ7EluW7dfsTj.zGM.Hja7q'),
('MD-EMP-0018','$2a$05$9aa54dfZnhlVKJM9Eircxe.vijm33yq3u.zKLYHde7M0baNZgJAhS'),
('MD-EMP-0019','$2a$05$Vql3P2yEwXOD7I9dyTIcie2.I9zQ6OmniQdcezbw19DwzU3sZThsu'),
('MD-EMP-0020','$2a$05$DjA/oeXIEzu8H88DoV7lfONVS5AMANEUGRsmYSe6ko/qp12RdRQwu'),
('MD-EMP-0021','$2a$05$KCFaU0oUWPfWXp28OBS.nuQjtn55w0XuiLewK43zPlU/qzNHeliqW'),
('MD-EMP-0022','$2a$05$pxlis7OGulwMUYHgm.gafONWZYCvKpdl5aB6DX6EFMhSC.r34JuvC'),
('MD-EMP-0023','$2a$05$pWGP969uBbaSTkaJOE0/LOwl/q58a7Lw9gKUo72w2ggCq94odXEoa'),
('MD-EMP-0024','$2a$05$zVQLjSHS6hplc3bvGeMBOuIqnQU72fMS4maktCXyfjAHlyZ9RTLsW'),
('MD-EMP-0025','$2a$05$znCG2SPF16OnncfFQ9E/g.kixQ52bexityNf0xXnSGEW8nKFfZkn6'),
('MD-EMP-0026','$2a$05$qkJYxQr8ZKuf9JB8Dkksr.LMhBUuwYBeeSfMX4AfgB42F29BWht9e'),
('MD-EMP-0027','$2a$05$1d/DouRUZGmsH2nDlp1c5ehHvK/Z6CZFNID0dgFHxcNbzmGUAnl1G'),
('MD-EMP-0028','$2a$05$VOVmAPBvhprBcPohaHBLV.VQNScGZduerrgdswWDmLp5w/C6JDhEq'),
('MD-EMP-0029','$2a$05$O5PqLSv1fF2g1DQ2ba.2IOHcjeAVec5mWn3MsklE5omJ0hKTMNFFi'),
('MD-EMP-0030','$2a$05$bBP6c.yOZfpu7yQ2ulqNp.9IhuJJUmDlcOP2EWwUzpTc4Y9vyrbee'),
('MD-EMP-0031','$2a$05$be9wrZDY0IOV2ZWznfV6huQV/EFxIeDUnBZ/7zME6.2E6Ee/cGAae'),
('MD-EMP-0032','$2a$05$xHTzbQtn.wcolyP4ASDzp.5CV36ox21wZg5nvmzwHB/w7wwR0VzxC'),
('MD-EMP-0033','$2a$05$yo59/iDUmUk.K1sbqDT/AehFq6gV1TTbJBFKA42qDD1hVZVe2DaBO'),
('MD-EMP-0034','$2a$05$wZJRtYITzD5k15YcjEKsPuPElpCBE2KaZAb7wW2V9NkvUS5Pg8hFa'),
('MD-EMP-0035','$2a$05$cZ.sYx920lt69bYrou1jNemCBE9IRbjShNiUMow25vwHnAjZuBJru'),
('MD-EMP-0036','$2a$05$d.o0VH0Wj/ChxgtJUBE2nuKFuF1nfyolhSltUMFqnMe13rSSQB6T6'),
('MD-EMP-0037','$2a$05$y2PfSFVhvsjYrL7NVIP8huRpjsMZbNyomevhP9fks7D2Fzl7extxK'),
('MD-EMP-0038','$2a$05$aKk9QKGfSH1EaBW9fSSaEeNaLz1gIYSi8NoCsrf32GguO8CgqszDa'),
('MD-EMP-0039','$2a$05$92ysR7SZHPn003uRoMPwoOuUw.ZpdDGKEtSCa3pkIka/Z4WVFOZuC'),
('MD-EMP-0040','$2a$05$cP79JoyNTNoSsVq1HdwpWO4EU3smWZIlN3aLxMGKTM1aYxiGEDuRm'),
('MD-EMP-0041','$2a$05$urNzQqfIglxwXyW3nF7dE.trttinTNnPLFtZSb8TSpYCHFLBjdvIm'),
('MD-EMP-0042','$2a$05$R5r.ZQBfZOPkiL7wew2v0.lJSTOA7hIyNgaFOd9nMFjxFWsn1DVc.'),
('MD-EMP-0043','$2a$05$X1OkLUd4Gp/d6q7jTtlXbe6VwWmdpjD0zmXOOv6QQKuHOR3Hve8lW'),
('MD-EMP-0044','$2a$05$6g9JjcPO9om3s3adwehkJuIonAtKytJ4nO4UddwQhS8PH8zVkvBqq'),
('MD-EMP-0045','$2a$05$ust/t0ogyKtnhjL19yJaxuXsUJIZGxEM6ka0ca7xaWAcCQmQnO72W'),
('MD-EMP-0046','$2a$05$n/4LnIWg6THIQWjE5.hjs.eCZzDCFvzM3DqmX5k9ecybfWOh6KL.2'),
('MD-EMP-0047','$2a$05$6OZAGn3sFtcINEcK/7w4hel.mBomTLHll1JSlSEhfC9aEms41iVMO'),
('MD-EMP-0048','$2a$05$FOWUs5T.7J46856gm6t3UulBHHwEuVKXve4gV0C1eNNPJ8/7nOApm'),
('MD-EMP-0049','$2a$05$bX.MPkS36DisFYNyUQbEpurzeK3zvi9Rjwpun7BzXggEtkNCUT.ke'),
('MD-EMP-0050','$2a$05$Yx8c6Kv5wr8CWO4c8h7gdepR3vCC56Dw27ql3v4L/L/3SuyInA/Ti'),
('MD-EMP-0051','$2a$05$KzS7Ipgn7DIDM9kDH8/6pORAYC/pk6Si1NOZXg5ar.7NRhwslYp5e'),
('MD-EMP-0052','$2a$05$v3gnSvrJZhOv1Ob0g0GgPO8i6/6w31Wxaj1nxXeygaoQRYZX9uEym'),
('MD-EMP-0053','$2a$05$UDr6FXExto7LM.HHxcJvsufYWVKlss2LrX29QAwD34IdBOSovUphS'),
('MD-EMP-0054','$2a$05$lanfRiFyHA1EGrPdidjx1uNyDJsxQ38E2W1tC4rHAhchFo3hhL8by'),
('MD-EMP-0055','$2a$05$GbNxg5wrUUDElkZ2tTIvE.cKWRmMLovL00P.ene.kI7F7ZAZ7ut8.'),
('MD-EMP-0056','$2a$05$HEqPt86dpXJ6fLyYZOaPVO9YPzZp1fWmzxZL4zxBxJfyuhYWNhNXS'),
('MD-EMP-0057','$2a$05$eGJN4wds/.nYhEnp91NMcea.I27BA2u0gz9f1pvF7sjhgr8EWB2j2'),
('MD-EMP-0058','$2a$05$IxZPjrhcXO.gU/GzSMYaJe9JTAmUhv6pW59nCrgTPQyvaaM1p.4/u'),
('MD-EMP-0059','$2a$05$5ROA7zMo/vmO5kyCQAciFey2ZqzjAqFu.d8X0k0RWz99.F98QzRwy'),
('MD-EMP-0060','$2a$05$HU.P.SoHj5SC4UOYIp.4te.ag8N7HpuCAFdXcUSp1tekiy0waKc1i'),
('MD-EMP-0061','$2a$05$QYsVBB/.jfr6T6J3fcKZte.SPshnXnyqrXYy4COl0mamPLB4jNE2a'),
('MD-EMP-0062','$2a$05$6GSDjERqPMW3VNPYhgB5VOVKG2vSoNLPJAgjPMXImeiofcFJLzrRO'),
('MD-EMP-0063','$2a$05$ozuWDzJkTgQyNdsu8Ug5xufaARyz1VWEP3UQfwtYlnZ5dsYBcu6dC'),
('MD-EMP-0064','$2a$05$52YTJhJGbGLvr0yneBisy.IocmM9ijJhPQzOZtNPydVQ88Ur/iohm'),
('MD-EMP-0065','$2a$05$fHwjiKVWpGMqYICSu7UrQ.0n7uUIQAu4NL6GFTEbOYR4OZJp/KRb6'),
('MD-EMP-0066','$2a$05$b9rE6VTP6R3TWj.sN4R5U.5WI7WrIjy/iWnOzfqZAeRyJA7alzNR.'),
('MD-EMP-0067','$2a$05$LB9aInzmJ7U6Ejms1ZxIs.0160nj0JdUEbKaYX3yDa1/1gr4YEYWG'),
('MD-EMP-0068','$2a$05$O966lG5qlFy6kPqD0PrLt.feJI5M1CvrAhSRcHWuq8yg8IxWQo8z2'),
('MD-EMP-0069','$2a$05$iFYAdC9vMeHmgx5Rm0L8K.h1rGpTP3SA0UeXmcAoTcQBeooByopuC'),
('MD-EMP-0070','$2a$05$N1J2B0m7CJyJfTN2NZxVSeM6sS4amcjZdfJTPFXo2zpQb7rVTzPga'),
('MD-EMP-0071','$2a$05$/Zm5InmA9RML/EI.xihnR.MtHMqiKZTKtwSWAtqDgGJ2lyQptuQhe'),
('MD-EMP-0072','$2a$05$zHCVVfifRFDmKwHi68.87OjIeIjaYovEu58u9eoCv5JC58fcDWxDK'),
('MD-EMP-0073','$2a$05$mPPqIfUQcotqTuTBpD0E/eR0YyioOcszvmlp0Y1qLH3v9GKWtRfu.'),
('MD-EMP-0074','$2a$05$YxWgweUmagVwbrfvZbIJsOVSo46vnP3XD70R2kwGUYh0xzOqro9Qq'),
('MD-EMP-0075','$2a$05$fO8g4uYpptZ5bCyEbzAq1eBhmlT.dqa1eBsF5rIAq/OUF8kNyNeQO'),
('MD-EMP-0076','$2a$05$PDKzz9OJwG28yuU/rcl2i.9HEwRnlfS0Vucu9bN.gsa671Vqs6F8u'),
('MD-EMP-0077','$2a$05$Q9tbS99sfClgZLNnZUgT/egawEYVoU.rYlQiu91vHREBbAL1RRyy6'),
('MD-EMP-0078','$2a$05$3RJO4pETu6m6GRUatg5I3OXlY4nEWA2kfMl67M2KQ32H04VYhUNTa'),
('MD-EMP-0079','$2a$05$GevsoAgzBlR5nuB.TgLF5.S1E2KkJeVwh.RKCLW/poEg0hCPBMvn.'),
('MD-EMP-0080','$2a$05$5RDtbnZAbJnO0B/xyM/se.zBf2.4EQfy8AJICKBVMbUFgraJoaxae'),
('MD-EMP-0081','$2a$05$VwVOAilHVC3wbyLV4rCNAeoNJwCFlo2ZVVB1kaQLDWjNIRxNhIziG'),
('MD-EMP-0082','$2a$05$PIo2pxDM/iUwwQ/xqq4XTOquQ0./J66thcakjS6WHKOrxDuImNFdy'),
('MD-EMP-0083','$2a$05$sQ9CoQ7ChCi1LqllvfyR3eOh6DXfpAThIfOyIEBoqGh6VltyMimz2'),
('MD-EMP-0084','$2a$05$vxOBlMRcyosO7BGLqRvZbeJ0xI0rQIAhf/E1.7GHhp7RgQcLo/1ZO'),
('MD-EMP-0085','$2a$05$wqTRhahMUpRg8iKsViMbT.pfwwyu7dRXYaWp8y3YfUZVNtjmzBkPe'),
('MD-EMP-0086','$2a$05$YvTqjZ0qUWWS4WUGrLYqveihYvPuyN.8Xx5FbKC9EKYyorssLfS1W'),
('MD-EMP-0087','$2a$05$NrHm/C6QErsTYLlxPvV7ZeEwcg25EB6O9qUrv6wXXhKbklYmKyke.'),
('MD-EMP-0088','$2a$05$4GDPH4FaJYkSuqwoAAJzo.gE4jx9ign1yQVDp8Q3eTWC1.OO0c4M6'),
('MD-EMP-0089','$2a$05$BPY2tAMkSZg6XiUwtJZVZ.z8QYhx4.6DJUAwceQItbfpJnGZFhXCS'),
('MD-EMP-0090','$2a$05$I1n/Lu88o4ZdfB.0qmbPHOwoDVCFV7/03PFylYexnoAMPbV1ohsdi'),
('MD-EMP-0091','$2a$05$ND5NregxU5tEMDWpZm4cluBo280BIl4ynYiBUAOoWBqsoxohRFkUO'),
('MD-EMP-0092','$2a$05$0rfjjt9r2TivTRPh0SEHaeYgw95XOc8r5KsLPDGez8cQvODs3zCEe'),
('MD-EMP-0093','$2a$05$Lxx9ovmEKgivLTUNSNWsZuM1N9OKOGgwOhQkFc11CljQvUNi3HdZO'),
('MD-EMP-0094','$2a$05$ypJG0iQpgCyxt1jNIETLNeoiCaReMpeo1BxGR6WCDtA4LuPWVim1G'),
('MD-EMP-0095','$2a$05$4AeEpO0Bhak6Fd.p/7/DNuxX/oJsH2DPvwI2wSo5gRva/p3k5IP5y'),
('MD-EMP-0096','$2a$05$4YXWGq2ohkgjJUCrDaI79.X93sVUs.zvEJvEnNFBdzdYDKld1iiq6'),
('MD-EMP-0097','$2a$05$E1s2SxCQP.FYFX2iPbcIROEbWYzehqoNFPLN/Gb4dDxxYPQIg1See'),
('MD-EMP-0098','$2a$05$XxUBGd68kQyVgqSHjEx/W.UvtBxbo..rl6mK8VCa3skWZNW7nOrua'),
('MD-EMP-0099','$2a$05$AMYLhZgKLThvedlhB8rgZeQIbrw6EYc4G28UdDQ0612zL2j1pyjC6'),
('MD-EMP-0100','$2a$05$UuhpFRbzmccgnK8n0TUPvuClk4s8LAb/Lq6U/jXpXwdQe/XRfS/Pi'),
('MD-EMP-0101','$2a$05$/unJ9wn8DbxlCBFguHEDUuPZSEATFjQg5N1AR5kOy/iCjnrO27lta'),
('MD-EMP-0102','$2a$05$z/rv5GNRyj0IjuZ1xwaTiurNQneHQIlY4M1Txnl6D1UIFRSes5Q76'),
('MD-EMP-0103','$2a$05$nc01EpLKAso7sEIcIaGN3uBd3K9ZT0.y7z1rm0oCTvKsYMQ4RH/qW'),
('MD-EMP-0104','$2a$05$ealz5JEb1jNH832wWxsfuefNn87Vpp1f7ATDY5Yv1RD1QHAdQL03K'),
('MD-EMP-0105','$2a$05$w9nVFejqACgKvF8ssCi8DODue0q50uMxfFd/JSNwjGiPoGhLfmOTW'),
('MD-EMP-0106','$2a$05$34Bds2U0/Fn3SEIQs.fyUehYdneO0OB.pBCpPaVS30Kc.w9U3OTlO'),
('MD-EMP-0107','$2a$05$3Udr64Qk4dbHLEtgUOAfo.gwItRJsc61XUrB5h1Jgt66bGqsMmof.'),
('MD-EMP-0108','$2a$05$qODVTO1kNtm3Vq9HVCAIuOJROv2uabmmdnf.ebS40o2tQvXN1P13G'),
('MD-EMP-0109','$2a$05$eCXd35l.HD//b1ku7VGW.ug77nsz5kjQzWZmLxYXRTLMYWyXLy3xy'),
('MD-EMP-0110','$2a$05$foArXXsbA6OFgu5YjEYKXeOfS1v3Z1.pRm47XgbdJwMI.NbjzIBC.'),
('MD-EMP-0111','$2a$05$alQ4/fanI3zP0MeCIJZ1FO2B9qyATCwCx.wO3EtFhWXG2wqnwNUJu'),
('MD-EMP-0112','$2a$05$tO4P3C3DgKx1ncR9C0dgW.4kBlNDgQl50JrbVvEAStYqoq1ktU4FS'),
('MD-EMP-0113','$2a$05$r5ywGe/tCR7oX.zsApB.yuCCMShTA9SYjixHC0htSqScy8TrGmocK'),
('MD-EMP-0114','$2a$05$maPSm8rWGAi9oqwYNokCneSJvM.ozioyZ7zbZWIzpUDHL5199pFp6'),
('MD-EMP-0115','$2a$05$X98nW175tAvno.HkQA10quDPpnXNF386e8SRQwKJ5nNvDneCGhXTS'),
('MD-EMP-0116','$2a$05$G0YBDR0RauuZW8vcxDz.d.2N6ht1AJ/AmBKrJZOeMZ2SLnakseJyO'),
('MD-EMP-0117','$2a$05$lmf1HREPn4/tVIbgaUDkP.4SJE4vg9iVVzBIAPiD2KEFb6cCmMSve'),
('MD-EMP-0118','$2a$05$.KcRcdv7XrAOYQ/LyPL5L.SQWZJ/ktcFuxnrod75swnHizZ8C250m'),
('MD-EMP-0119','$2a$05$ulSMFykPiQDJy7iCQ7ChGO3LiexbZYcQAAWutUxDoKsgy4081xmWK'),
('MD-EMP-0120','$2a$05$raUfCJltAL795wP8/LyNwewZJphiqyPC3I/HJgHm5MdbG4twbbmom');
CREATE TEMP TABLE ctx_staff ON COMMIT DROP AS
SELECT s.*,md5('CASMS-CTX61:EMPLOYEE:'||s.employee_code)::uuid employee_id,md5('CASMS-CTX61:USER:'||s.employee_code)::uuid user_id,
 lower(s.employee_code)||'@nhansu.ocevie.example' email,h.password_hash,substring(s.employee_code from '[0-9]+$')::int seq
FROM public."OperationalSeedEmployee" s JOIN ctx_staff_hash h USING(employee_code)
WHERE s.status='DRAFT' AND s.proposed_role='ONBOARD_STAFF' AND EXISTS(SELECT 1 FROM public."EmployeeProfileOption" p WHERE p.role=s.proposed_role AND p.department=s.department AND p.position=s.position)
AND NOT EXISTS(SELECT 1 FROM public."Employee" e WHERE e.employee_code=s.employee_code)
AND NOT EXISTS(SELECT 1 FROM public."User" u WHERE u.user_id=md5('CASMS-CTX61:USER:'||s.employee_code)::uuid OR lower(u.username)=lower(s.employee_code)||'@nhansu.ocevie.example' OR lower(u.email)=lower(s.employee_code)||'@nhansu.ocevie.example');
INSERT INTO public."User"(user_id,username,password_hash,email,status,created_at,updated_at)
SELECT user_id,email,password_hash,email,'ACTIVE',now(),now() FROM ctx_staff;
INSERT INTO public."UserRole"(user_id,role) SELECT user_id,'ONBOARD_STAFF' FROM ctx_staff ON CONFLICT DO NOTHING;
INSERT INTO public."Employee"(employee_id,user_id,employee_code,full_name,phone,gender,date_of_birth,address,department,position,status,created_by,created_at,updated_at)
SELECT s.employee_id,s.user_id,s.employee_code,s.full_name,(3100+s.seq)::text,CASE WHEN s.seq%2=0 THEN 'FEMALE' ELSE 'MALE' END,DATE '1988-01-01'+(s.seq*47)%6500,'Khu vực làm việc: Thành phố Hồ Chí Minh',s.department,s.position,'ACTIVE',x.actor_id,now(),now()
FROM ctx_staff s CROSS JOIN ctx_settings x;
UPDATE public."OperationalSeedEmployee" s SET status='IMPORTED',proposed_email=q.email FROM ctx_staff q WHERE q.employee_code=s.employee_code;
INSERT INTO public."MasterDataSourceEvidence"(entity_kind,entity_code,source_kind,source_ref,assumption,captured_on)
SELECT 'CTX_EMPLOYEE',employee_code,'ESTIMATE','Danh sách nhân sự nội bộ V3','Nhân sự giả định, ngày sinh và máy lẻ phục vụ hồ sơ chọn nhân sự. Hộp thư .example không gửi được; mật khẩu ngẫu nhiên không được lưu dưới dạng rõ. Không tự cấp quyền quản lý hoặc tài khoản đăng nhập sử dụng chung.',DATE '2026-12-08' FROM ctx_staff ON CONFLICT DO NOTHING;
-- I. Complete reusable operational policies and schedule template metadata without actual schedules.
INSERT INTO public."ServiceOperationPolicy"(service_id,permissions,updated_by_user_id)
SELECT s.service_id,ARRAY['SERVICE_READ']::text[] || CASE WHEN s.requires_staff THEN ARRAY['SERVICE_REQUEST_READ','SERVICE_REQUEST_ASSIGN','SERVICE_REQUEST_EXECUTE']::text[] ELSE ARRAY[]::text[] END || CASE WHEN s.price>0 AND (s.can_buy_onboard OR s.can_sell_independently OR s.can_buy_pre_cruise) THEN ARRAY['SERVICE_SALE']::text[] ELSE ARRAY[]::text[] END,x.actor_id
FROM public."Service" s CROSS JOIN ctx_settings x WHERE s.status='ACTIVE' ON CONFLICT(service_id) DO NOTHING;
INSERT INTO public."ActivityOperationPolicy"(activity_id,permissions,updated_by_user_id)
SELECT a.onboard_activity_id,ARRAY['ACTIVITY_READ']::text[],x.actor_id FROM public."OnboardActivity" a CROSS JOIN ctx_settings x WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.status='PLANNED' ON CONFLICT(activity_id) DO NOTHING;
INSERT INTO public."ShoreExcursionScheduleTemplate"(shore_excursion_id,duration_minutes,return_buffer_minutes,data_origin)
SELECT e.shore_excursion_id,e.estimated_duration_minutes,90,'SIMULATION_APPROVED' FROM public."ShoreExcursion" e WHERE e.cruise_stop_id IS NULL AND e.source_excursion_id IS NULL AND e.definition_status='ACTIVE' AND e.estimated_duration_minutes>0 ON CONFLICT(shore_excursion_id) DO NOTHING;
-- Template for new reusable activity definitions only: default by category (60 minutes when no comparable reference exists).
INSERT INTO public."OnboardActivityScheduleTemplate"(onboard_activity_id,duration_minutes,data_origin)
SELECT a.onboard_activity_id,coalesce((SELECT t.duration_minutes FROM public."OnboardActivityScheduleTemplate" t JOIN public."OnboardActivity" b USING(onboard_activity_id) WHERE b.catalog_entry AND b.category IS NOT DISTINCT FROM a.category ORDER BY b.activity_code LIMIT 1),60),'SIMULATION_APPROVED' FROM public."OnboardActivity" a WHERE a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.status='PLANNED' ON CONFLICT(onboard_activity_id) DO NOTHING;
-- Existing internal guidance is free; qualify only the newly generated entertainment staff for explicitly allowed definitions.
INSERT INTO public."StaffActivityQualification"(qualification_id,user_id,onboard_activity_id,assigned_by)
SELECT md5('CASMS-CTX61:QUAL:'||s.user_id||':'||a.onboard_activity_id)::uuid,s.user_id,a.onboard_activity_id,x.actor_id FROM ctx_staff s CROSS JOIN public."OnboardActivity" a CROSS JOIN ctx_settings x
WHERE s.department='Giải trí' AND a.catalog_entry AND a.cruise_id IS NULL AND a.source_activity_id IS NULL AND a.internal_guidance_allowed AND a.price=0 AND a.status='PLANNED'
AND NOT EXISTS(SELECT 1 FROM public."StaffActivityQualification" q WHERE q.user_id=s.user_id AND q.onboard_activity_id=a.onboard_activity_id AND q.ended_at IS NULL) ON CONFLICT DO NOTHING;
-- Rebuild clean policy translations after approval; preserve language labels and historical policy snapshots.
UPDATE public."CatalogTranslation" t SET description=p.description,updated_at=now() FROM public."CommercialPolicyCatalog" p WHERE t.entity_kind='POLICY' AND t.entity_code=p.policy_code AND t.locale='vi' AND p.policy_code LIKE 'MD-POL-%' AND p.status='APPROVED' AND pg_temp.ctx_dirty(t.description);
-- Assertions on new staff and partner records. Full cross-table audit is distributed separately.
DO $$ BEGIN
 IF EXISTS(SELECT 1 FROM ctx_staff s JOIN public."User" u USING(user_id) JOIN public."Employee" e USING(user_id) WHERE u.status<>'ACTIVE' OR e.status<>'ACTIVE' OR NOT EXISTS(SELECT 1 FROM public."UserRole" r WHERE r.user_id=u.user_id AND r.role='ONBOARD_STAFF')) THEN RAISE EXCEPTION 'New staff context is inconsistent'; END IF;
 IF EXISTS(SELECT 1 FROM ctx_supplier q JOIN public."Supplier" s USING(supplier_id) WHERE nullif(btrim(s.contact_name),'') IS NULL OR nullif(btrim(s.contact_email),'') IS NULL OR nullif(btrim(s.contact_phone),'') IS NULL OR nullif(btrim(s.verification_notes),'') IS NULL) THEN RAISE EXCEPTION 'Partner profile incomplete'; END IF;
END $$;
SELECT 'supplier_profiles_reviewed' metric,count(*) total FROM ctx_supplier UNION ALL SELECT 'new_staff_profiles',count(*) FROM ctx_staff UNION ALL SELECT 'curated_catalog_copy',count(*) FROM ctx_copy UNION ALL SELECT 'approved_cost_candidates',count(*) FROM ctx_offer UNION ALL SELECT 'invalid_program_links_detected',count(*) FROM ctx_bad_program;
