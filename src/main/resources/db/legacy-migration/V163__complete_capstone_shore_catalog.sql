-- Catalog enrichment uses proposed simulation values; commercial approval remains a separate gate.
-- Legacy EX demo rows and synthetic supplier contacts are quarantined below, preserving references.
CREATE TEMP TABLE casms_sim_shore_design (
    code text PRIMARY KEY, destination_name text NOT NULL, duration_minutes integer NOT NULL,
    price_vnd integer NOT NULL, title_en text NOT NULL, description_vi text NOT NULL, description_en text NOT NULL
) ON COMMIT DROP;

INSERT INTO casms_sim_shore_design VALUES
    ('MD-EX-001', 'Vịnh Hạ Long', 240, 850000, 'Ha Long Bay local boat cruise', 'Đi tàu địa phương qua các đảo đá vôi của vịnh Hạ Long và nghe giới thiệu cảnh quan karst. Khách cần di chuyển trên cầu tàu, mặc áo phao khi được yêu cầu.', 'Cruise among Ha Long Bay''s limestone islands and learn about the karst scenery. Guests should manage the gangway and wear life jackets when required.'),
    ('MD-EX-002', 'Hang Sửng Sốt', 180, 600000, 'Sung Sot Cave discovery', 'Tham quan hang Sửng Sốt theo lối bộ hành qua các khoang nhũ đá. Khách cần lên xuống bậc đá và dùng giày chống trượt.', 'Walk through Sung Sot Cave''s stalactite chambers. Guests should be able to climb stone steps and wear slip-resistant shoes.'),
    ('MD-EX-003', 'Vịnh Hạ Long', 300, 1100000, 'Ha Long Bay heritage panorama', 'Ngắm các cụm đảo đá vôi của vịnh và nghe giải thích về di sản thiên nhiên. Di chuyển bằng tàu, hạn chế đứng ở boong hở khi có sóng.', 'See the bay''s limestone formations and learn about its natural heritage by boat. Avoid exposed decks in rough water.'),
    ('MD-EX-004', 'Vịnh Lan Hạ', 300, 950000, 'Lan Ha Bay coastal kayaking', 'Chèo kayak theo nhóm qua các vũng nước và đảo đá của vịnh Lan Hạ. Khách cần lên xuống kayak an toàn và mặc áo phao suốt chặng chèo.', 'Paddle through Lan Ha Bay''s coves and limestone islands. Guests must board safely and wear a life jacket while kayaking.'),
    ('MD-EX-005', 'Làng Việt Hải', 360, 1150000, 'Viet Hai village visit', 'Đi thuyền đến khu vực Việt Hải và tham quan làng trong thung lũng Cát Bà. Chuẩn bị đi bộ, chọn xe điện theo điều phối và tránh tự tách đoàn.', 'Reach Viet Hai by boat and explore this Cat Ba valley village. Expect walking, use coordinated electric transport when available and stay with the group.'),
    ('MD-EX-006', 'Vườn quốc gia Cát Bà', 300, 950000, 'Cat Ba National Park forest hike', 'Đi bộ theo đường rừng Cát Bà để quan sát thảm thực vật và địa hình đá vôi. Khách cần thể lực đi dốc, giày kín và nước uống.', 'Hike Cat Ba forest trails to see vegetation and limestone terrain. Guests need uphill walking fitness, closed shoes and water.'),
    ('MD-EX-007', 'Phố cổ Hội An', 300, 850000, 'Hoi An Ancient Town walk', 'Dạo phố cổ Hội An, tìm hiểu kiến trúc nhà buôn và các nghề thủ công. Khách cần đi bộ trên phố nhỏ và giữ khoảng cách an toàn với bờ sông.', 'Explore merchant houses and crafts in Hoi An Ancient Town. Expect narrow streets and take care near the riverbank.'),
    ('MD-EX-008', 'Ngũ Hành Sơn', 240, 550000, 'Marble Mountains caves and pagodas', 'Đi bộ qua không gian chùa và hang đá ở Ngũ Hành Sơn. Tuyến có bậc đá cao, khách nên mặc kín đáo và mang giày bám tốt.', 'Explore the pagodas and limestone caves of the Marble Mountains. The route has steep stone stairs and requires respectful clothing and grippy shoes.'),
    ('MD-EX-009', 'Bà Nà Hills', 420, 1850000, 'Ba Na cable car and Golden Bridge', 'Đi cáp treo, thăm Cầu Vàng và các điểm ngắm cảnh trên núi Bà Nà. Chuẩn bị áo ấm, cân nhắc độ cao và giới hạn vận hành do thời tiết.', 'Ride the cable car and visit the Golden Bridge and mountain viewpoints. Bring a layer and observe height and weather restrictions.'),
    ('MD-EX-010', 'Đại Nội Huế', 360, 950000, 'Hue Imperial City heritage', 'Tham quan cổng, sân và cung điện trong Đại Nội Huế, tìm hiểu triều Nguyễn. Khách cần đi bộ ngoài trời và tuân thủ quy định tại khu di sản.', 'Visit gates, courtyards and palaces in Hue''s Imperial City and learn about the Nguyen dynasty. Expect outdoor walking and follow heritage-site rules.'),
    ('MD-EX-011', 'Chùa Thiên Mụ', 240, 650000, 'Thien Mu Pagoda and Perfume River', 'Thăm chùa Thiên Mụ bên sông Hương và tìm hiểu vai trò của ngôi chùa trong lịch sử Huế. Trang phục kín đáo và giữ yên lặng tại khu thờ tự.', 'Visit Thien Mu Pagoda by the Perfume River and learn about its place in Hue''s history. Dress modestly and keep worship areas quiet.'),
    ('MD-EX-012', 'Lăng Khải Định', 300, 850000, 'Khai Dinh Tomb architecture', 'Tham quan lăng Khải Định, quan sát bố cục bậc thang và trang trí khảm sành sứ. Khách cần lên nhiều bậc dốc và tránh tựa vào hiện vật.', 'Visit Khai Dinh Tomb and its terraced layout and ceramic mosaics. The route requires climbing steep stairs and avoiding contact with artifacts.'),
    ('MD-EX-013', 'Kỳ Co', 300, 820000, 'Ky Co beach visit', 'Tham quan bờ biển Kỳ Co và ngắm các vách đá ven vịnh. Việc xuống nước phụ thuộc biển, khách chỉ tắm tại khu vực được cho phép.', 'Visit Ky Co Beach and its coastal cliffs. Swimming depends on sea conditions and is limited to permitted areas.'),
    ('MD-EX-014', 'Eo Gió', 180, 480000, 'Eo Gio coastal viewpoint', 'Đi dọc lối ngắm cảnh Eo Gió, quan sát đường bờ nhiều đá và gió biển Quy Nhơn. Không trèo qua lan can và cần giày chống trượt.', 'Walk the Eo Gio lookout path above Quy Nhon''s rocky coast. Stay behind railings and wear slip-resistant shoes.'),
    ('MD-EX-015', 'Tháp Bà Ponagar', 240, 650000, 'Ponagar Cham heritage from Cam Ranh', 'Đi từ Cam Ranh đến Tháp Bà Ponagar để tìm hiểu kiến trúc gạch và văn hóa Chăm. Có bậc thang, nên mặc kín đáo và để thời gian di chuyển hai chiều.', 'Travel from Cam Ranh to the Ponagar towers to learn about Cham brick architecture. Allow for round-trip road travel, stairs and modest clothing.'),
    ('MD-EX-016', 'Hòn Mun', 360, 1250000, 'Hon Mun marine visit', 'Đi tàu đến vùng biển Hòn Mun để quan sát cảnh quan biển. Hoạt động dưới nước chỉ diễn ra khi được phép, có giám sát và phù hợp khả năng bơi.', 'Take a boat to the Hon Mun waters for marine scenery. Water activities require permission and supervision and depend on swimming ability.'),
    ('MD-EX-017', 'Tháp Bà Ponagar', 180, 450000, 'Ponagar Cham towers from Nha Trang', 'Tham quan quần thể tháp Chăm ở Nha Trang, tìm hiểu kỹ thuật xây gạch và sinh hoạt tín ngưỡng. Giữ trật tự và thận trọng trên bậc đá.', 'Visit Nha Trang''s Cham tower complex and learn about brickwork and worship traditions. Keep quiet and take care on stone steps.'),
    ('MD-EX-018', 'Dinh Độc Lập', 240, 650000, 'Independence Palace history tour', 'Thăm các phòng và không gian trưng bày tại Dinh Độc Lập để tìm hiểu lịch sử TP.HCM. Tuyến có đi bộ trong và ngoài nhà, theo quy định của điểm tham quan.', 'Explore Independence Palace''s rooms and exhibits for Ho Chi Minh City history. Expect indoor and outdoor walking and follow venue rules.'),
    ('MD-EX-019', 'Địa đạo Củ Chi', 360, 950000, 'Cu Chi wartime history', 'Tham quan các khu trưng bày và cửa hầm tại địa đạo Củ Chi. Khách khó chịu với không gian hẹp có thể theo phần tham quan trên mặt đất.', 'Visit exhibits and tunnel entrances at Cu Chi. Guests uncomfortable in enclosed spaces can take the above-ground portion.'),
    ('MD-EX-020', 'Dinh Độc Lập', 360, 980000, 'Ho Chi Minh City centre from Phu My', 'Trung chuyển từ khu cảng Cái Mép–Phú Mỹ để thăm Dinh Độc Lập và tìm hiểu khu trung tâm TP.HCM. Dành thời gian dự phòng ùn tắc và trở về theo giờ tập trung.', 'Transfer from the Cai Mep–Phu My port area to Independence Palace and central Ho Chi Minh City. Allow for traffic and respect the agreed return time.'),
    ('MD-EX-021', 'Hòn Gầm Ghì', 360, 1250000, 'Hon Gam Ghi guided snorkelling', 'Đi canô ra Hòn Gầm Ghì và quan sát san hô theo khu vực được phép. Khách phải theo hướng dẫn, mặc áo phao và tránh chạm san hô.', 'Take a speedboat to Hon Gam Ghi and observe coral in permitted areas. Follow the guide, wear flotation gear and avoid touching coral.'),
    ('MD-EX-022', 'Hòn Mây Rút Trong', 240, 1250000, 'May Rut Trong island experience', 'Trung chuyển từ cảng tàu khách ra bến An Thới, đi canô đến Hòn Mây Rút Trong và nghỉ trên đảo. Mặc áo phao khi di chuyển và ưu tiên quay về khi thời tiết xấu.', 'Transfer from the cruise port to An Thoi, take a speedboat to May Rut Trong and spend time on the island. Wear a life jacket and return early in adverse weather.'),
    ('MD-EX-023', 'Hòn Xưởng', 300, 1120000, 'Hon Xuong coastal scenery', 'Đi canô đến Hòn Xưởng, quan sát bờ đá và nghỉ tại khu vực được hướng dẫn viên chỉ định. Cần áo phao, giày phù hợp và theo giới hạn thời tiết.', 'Take a speedboat to Hon Xuong, see its rocky shore and rest in the area designated by the guide. Use flotation, suitable shoes and weather limits.'),
    ('MD-EX-024', 'Bãi Sao', 240, 650000, 'Bai Sao beach outing', 'Đi xe đến Bãi Sao và dành thời gian ngắm bờ biển phía nam Phú Quốc. Khách chuẩn bị đồ chống nắng và tuân thủ biển báo khi xuống nước.', 'Travel by road to Bai Sao and spend time on Phu Quoc''s southern coast. Bring sun protection and follow swimming signs.'),
    ('MD-EX-025', 'Bảo tàng Côn Đảo', 240, 760000, 'Con Dao Museum history', 'Thăm Bảo tàng Côn Đảo để tìm hiểu các giai đoạn lịch sử và ký ức địa phương. Giữ trật tự và tuân thủ điều kiện chụp ảnh tại khu trưng bày.', 'Visit Con Dao Museum to learn about the islands'' history and local memory. Keep exhibits quiet and follow photography rules.'),
    ('MD-EX-026', 'Vườn quốc gia Côn Đảo', 300, 1050000, 'Con Dao National Park nature walk', 'Đi bộ theo tuyến được mở tại Vườn quốc gia Côn Đảo để quan sát rừng và cảnh quan đảo. Khách cần giày kín, nước và không rời lối được phép.', 'Walk an authorised Con Dao National Park trail to see island forest and scenery. Wear closed shoes, carry water and remain on permitted routes.'),
    ('MD-EX-027', 'Chợ Bến Thành', 180, 580000, 'Ben Thanh Market food and culture', 'Dạo chợ Bến Thành và tìm hiểu nguyên liệu, quầy hàng, văn hóa ẩm thực TP.HCM. Khách có dị ứng cần báo trước khi nếm thử và giữ đồ cá nhân.', 'Walk Ben Thanh Market to explore ingredients, stalls and food culture. Declare allergies before tasting and secure personal items.'),
    ('MD-EX-028', 'Sentosa', 300, 1750000, 'Sentosa waterfront discovery', 'Từ HarbourFront đến Sentosa để dạo các điểm ngắm cảnh và tìm hiểu quá trình phát triển đảo. Vé điểm vui chơi tùy lịch, chuẩn bị chống nắng.', 'Travel from HarbourFront to Sentosa for waterfront viewpoints and island history. Attraction tickets depend on the itinerary. Bring sun protection.'),
    ('MD-EX-029', 'George Town', 240, 980000, 'George Town heritage walk', 'Đi bộ từ bến Swettenham qua các dãy nhà phố và khu di sản George Town. Khách cần chịu được thời tiết nóng và chú ý giao thông trên phố nhỏ.', 'Walk from Swettenham Pier through George Town''s heritage shophouses. Expect heat and take care with traffic on narrow streets.'),
    ('MD-EX-030', 'Wat Phra Yai', 240, 1050000, 'Wat Phra Yai temple visit', 'Đi đường bộ từ Nathon đến Wat Phra Yai, tìm hiểu tượng Phật lớn và không gian tín ngưỡng Koh Samui. Mặc kín đáo và chuẩn bị cho các bậc thang.', 'Travel from Nathon to Wat Phra Yai and learn about Koh Samui''s Big Buddha and religious traditions. Dress modestly and expect stairs.'),
    ('MD-EX-031', 'Victoria Peak', 300, 1850000, 'Victoria Peak and Hong Kong skyline', 'Đi từ Kai Tak đến các điểm ngắm cảnh Victoria Peak, tìm hiểu đường chân trời Hong Kong. Tầm nhìn tùy thời tiết và khách cần đi bộ trên đoạn dốc.', 'Travel from Kai Tak to Victoria Peak viewpoints and learn about Hong Kong''s skyline. Views depend on the weather and some paths are sloped.'),
    ('MD-EX-032', 'Uluwatu Temple', 300, 1450000, 'Uluwatu cliff temple visit', 'Tham quan đền Uluwatu trên vách biển Bali. Khách mặc trang phục theo quy định của đền, giữ kính và đồ nhỏ khi có khỉ, đứng sau rào chắn.', 'Visit Bali''s cliffside Uluwatu Temple. Follow temple dress rules, secure small items around monkeys and stay behind barriers.'),
    ('MD-EX-033', 'Gamcheon Culture Village', 240, 1100000, 'Gamcheon Culture Village walk', 'Khám phá các hẻm dốc, công trình nghệ thuật và nhà màu tại Gamcheon. Đi giày bám tốt và tôn trọng lối vào khu dân cư.', 'Explore Gamcheon''s steep lanes, art and colourful homes. Wear grippy shoes and respect residential entrances.'),
    ('MD-EX-034', 'Kokusai Dori', 180, 980000, 'Naha Kokusai Dori shopping walk', 'Dạo phố Kokusai Dori, tìm hiểu cửa hàng, món ăn và đồ thủ công Okinawa. Đường đông khách, cần tập trung đúng giờ và báo dị ứng khi ăn thử.', 'Explore Kokusai Dori''s Okinawan shops, food and crafts. Expect crowds, keep the meeting time and declare food allergies.'),
    ('MD-EX-035', 'Wat Leu', 180, 850000, 'Wat Leu and Sihanoukville viewpoints', 'Thăm chùa Wat Leu trên đồi, tìm hiểu sinh hoạt Phật giáo và ngắm cảnh Sihanoukville. Trang phục kín đáo, thận trọng trên lối đi dốc.', 'Visit hilltop Wat Leu for Buddhist traditions and Sihanoukville views. Dress modestly and take care on slopes.');

-- Activate only Vietnam passenger/cruise facilities with public operator/government evidence.
-- Facility activation does not confirm any specific cruise call or vessel assignment.
UPDATE public."Port"
SET status='ACTIVE', updated_at=now(),
    description = CASE port_code
      WHEN 'VNHLG' THEN 'Cảng tàu khách quốc tế Hạ Long; đơn vị cảng công bố 6 cầu bến và khả năng tiếp nhận tàu đến 225.000 GT. Xác nhận cầu và lịch theo từng chuyến. Nguồn: https://halongport.vn/gioi-thieu/?lang=en'
      WHEN 'VNDAD' THEN 'Cảng Tiên Sa có cầu phục vụ tàu khách; Cảng Đà Nẵng công bố năng lực tiếp nhận tàu khách đến 170.000 GT. Cầu cụ thể phụ thuộc phân công cảng. Nguồn: https://danangport.com/cau-ben/?lang=en'
      WHEN 'VNHUE' THEN 'Cảng Chân Mây có hoạt động đón tàu du lịch theo kế hoạch tàu công bố. Cầu và khả năng tiếp nhận cần được xác nhận theo chuyến. Nguồn: https://chanmayport.com/thong-tin-tau/ke-hoach-tau-vao-cang'
      WHEN 'VNUIH' THEN 'Cảng Quy Nhơn đã đón tàu du lịch quốc tế theo tin TTXVN; vị trí đón khách và điều kiện cập phải xác nhận theo chuyến. Nguồn: https://vietnam.vnanet.vn/english/tin-van/french-luxury-liner-docks-in-quy-nhon-for-cham-cultural-immersion-429493.html'
      WHEN 'VNCNA' THEN 'Cảng quốc tế Cam Ranh có hoạt động phục vụ tàu du lịch tại Khánh Hòa; cầu và vận hành phụ thuộc tàu/chuyến, cần xác nhận trước khi lập lịch. Nguồn: https://news.baokhanhhoa.vn/tourism/202604/khanh-hoa-issues-regulations-on-international-cruise-ship-service-management-cooperation-baf15b2/'
      WHEN 'VNPQC' THEN 'Cảng hành khách quốc tế Phú Quốc đã đón tàu du lịch quốc tế; vị trí đón thực tế có thể là cầu hoặc tender theo tàu và điều kiện chuyến. Nguồn: https://en.nhandan.vn/phu-quoc-welcomes-international-cruise-ship-with-2100-tourists-post144179.html'
      ELSE description END
WHERE port_code IN ('VNHLG','VNDAD','VNHUE','VNUIH','VNCNA','VNPQC') AND status='INACTIVE';

-- Enable passenger facilities supported by published port/operator or port-authority information.
-- This enables the facility record only; it does not create a cruise call or authorize a particular vessel.
-- Sources: https://www.vpa.org.vn/ben-dam-port/
-- https://www.stb.gov.sg/licensing-support/licenses/cruise-terminal-licence/
-- https://www.mmcports.com.my/swetterham-pier-cruise-terminal/
-- https://www.kaitakcruiseterminal.com.hk/about-us/
-- https://www.busanpa.com/eng/index.bpa?menuCd=DOM_000000202003000000
-- https://pas.gov.kh/en/page/ports-main-services
-- https://www.indonesia.travel/id/en/cruise/ports/port-of-benoa
-- https://nahaport.jp/introduction/cruise_promotion/
-- https://www.princess.com/en-int/cruise-destinations/asia-cruises/cruises-to-ko-samui
UPDATE public."Port"
SET status = 'ACTIVE', updated_at = now(),
    location_type = CASE WHEN port_code = 'MD-PORT-TH-NATHON' THEN 'PIER' ELSE location_type END,
    description = CASE port_code
        WHEN 'MD-PORT-VN-SAIGON' THEN 'Cảng Sài Gòn khu trung tâm có các cầu đón tàu khách theo thông tin Hiệp hội Cảng biển Việt Nam. Cầu đón cụ thể cần được xác nhận với cảng cho từng chuyến. Nguồn: https://www.vpa.org.vn/saigon-port/'
        WHEN 'MD-PORT-VN-BENDAM' THEN 'Cảng hành khách/tàu du lịch Bến Đầm. Hiệp hội Cảng biển Việt Nam công bố cầu dài 110 m, độ sâu 9 m; giới hạn tiếp nhận và quyền cập tàu phải được đối chiếu theo từng tàu. Nguồn: https://www.vpa.org.vn/vn/ben-dam-port/'
        WHEN 'MD-PORT-SG-HARBOURFRONT' THEN 'Singapore Cruise Centre (HarbourFront), địa chỉ 5 HarbourFront Avenue; giấy phép khai thác được Singapore Tourism Board liệt kê còn hiệu lực. Xác nhận bến và lối vào theo tài liệu của hãng tàu. Nguồn: https://www.stb.gov.sg/licensing-support/licenses/cruise-terminal-licence/'
        WHEN 'MD-PORT-MY-PENANG' THEN 'Swettenham Pier Cruise Terminal, George Town; đơn vị khai thác công bố tọa độ GPS 5.41907 N, 100.34553 E. Bến cụ thể còn tùy phân công của cảng. Nguồn: https://www.mmcports.com.my/swetterham-pier-cruise-terminal/'
        WHEN 'MD-PORT-HK-KAITAK' THEN 'Kai Tak Cruise Terminal, 33 Shing Fung Road, Kowloon. Hãng tàu/cảng có thể phân công terminal khác cho cùng khu vực Hong Kong; xác nhận theo chứng từ chuyến. Nguồn: https://www.kaitakcruiseterminal.com.hk/about-us/'
        WHEN 'MD-PORT-KR-BUSAN' THEN 'Cảng Busan có cơ sở tiếp nhận tàu khách và du thuyền theo thông tin của Busan Port Authority. Tên cầu và bến phục vụ chuyến cụ thể cần được xác nhận với hãng tàu/cảng. Nguồn: https://www.busanpa.com/eng/index.bpa?menuCd=DOM_000000202003000000'
        WHEN 'MD-PORT-KH-SIHANOUK' THEN 'Cảng tự trị Sihanoukville; cơ quan cảng công bố dịch vụ tàu khách quốc tế. Vị trí cầu đón khách và điều kiện cập phải được xác nhận cho từng chuyến. Nguồn: https://pas.gov.kh/en/page/ports-main-services'
        WHEN 'MD-PORT-ID-BENOA' THEN 'Cảng Benoa là cửa ngõ tàu du lịch tại Bali; dữ liệu công khai ghi một cầu dài 340 m, độ sâu 12 m, LOA tối đa 270 m. Phải xác nhận khả năng cập theo tàu và lịch thực tế. Nguồn: https://www.indonesia.travel/id/en/cruise/ports/port-of-benoa'
        WHEN 'MD-PORT-JP-NAHA' THEN 'Naha Cruise Terminal tại Tomari Wharf số 8; cơ quan cảng công bố cầu dài 372.5 m và độ sâu luồng/bến tương ứng trong hồ sơ kỹ thuật. Naha còn có bến du thuyền thứ hai; xác nhận bến theo chuyến. Nguồn: https://nahaport.jp/introduction/cruise_promotion/'
        WHEN 'MD-PORT-TH-NATHON' THEN 'Bến Nathon là điểm lên bờ bằng tender cho khách du thuyền neo ngoài khơi Koh Samui; đây không phải bến để tàu du thuyền cập mạn. Không tạo lịch ghé hoặc giả định cầu cập tàu. Nguồn: https://www.princess.com/en-int/cruise-destinations/asia-cruises/cruises-to-ko-samui'
        ELSE description END
WHERE port_code IN ('MD-PORT-VN-BENDAM', 'MD-PORT-SG-HARBOURFRONT', 'MD-PORT-MY-PENANG',
                    'MD-PORT-HK-KAITAK', 'MD-PORT-KR-BUSAN', 'MD-PORT-KH-SIHANOUK',
                    'MD-PORT-ID-BENOA', 'MD-PORT-JP-NAHA', 'MD-PORT-TH-NATHON', 'MD-PORT-VN-SAIGON')
  AND status = 'INACTIVE' AND description LIKE 'Danh mục cảng/bến thực.%Chưa xác minh%';

-- Remove the nine synthetic EX-* tours seeded by legacy V33 only when no business history references them.
-- If a reference exists on any path, retain the row as inactive and mark it for audit.
UPDATE public."ShoreExcursion" x
SET definition_status='INACTIVE',
    notes=concat_ws(E'\n',NULLIF(x.notes,''),
        'LEGACY_DEMO: synthetic V33 seed; retained because a business/history reference exists.'),
    updated_at=now()
WHERE x.excursion_code IN ('EX-DAD-BANA','EX-DAD-HOIAN','EX-DAD-MARBLE',
    'EX-HLG-KAYAK','EX-HLG-SUNGSOT','EX-SGN-CITY','EX-SGN-CUCHI',
    'EX-SIN-GARDENS','EX-SIN-SENTOSA') AND x.cruise_stop_id IS NULL
  AND (EXISTS (SELECT 1 FROM public."Participation" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."Registration" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."TourGroup" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."TourPackageExcursion" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."FarePackageBenefit" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."DepartureFarePackageBenefit" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."BookingFareBenefitSnapshot" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."CruisePackageAddonOffer" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."StaffActivityQualification" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."CruiseStaffDuty" r WHERE r.shore_excursion_id=x.shore_excursion_id)
    OR EXISTS (SELECT 1 FROM public."ShoreExcursion" source WHERE source.source_excursion_id=x.shore_excursion_id));

DELETE FROM public."CatalogTranslation" t
WHERE t.entity_kind='SHORE_TOUR' AND t.entity_code IN (
    'EX-DAD-BANA','EX-DAD-HOIAN','EX-DAD-MARBLE','EX-HLG-KAYAK','EX-HLG-SUNGSOT',
    'EX-SGN-CITY','EX-SGN-CUCHI','EX-SIN-GARDENS','EX-SIN-SENTOSA')
;

DELETE FROM public."ShoreExcursionScheduleTemplate" t
WHERE EXISTS (SELECT 1 FROM public."ShoreExcursion" x WHERE x.shore_excursion_id=t.shore_excursion_id
    AND x.excursion_code IN ('EX-DAD-BANA','EX-DAD-HOIAN','EX-DAD-MARBLE',
        'EX-HLG-KAYAK','EX-HLG-SUNGSOT','EX-SGN-CITY','EX-SGN-CUCHI',
        'EX-SIN-GARDENS','EX-SIN-SENTOSA'));

DELETE FROM public."ShoreExcursion" x
WHERE x.excursion_code IN ('EX-DAD-BANA','EX-DAD-HOIAN','EX-DAD-MARBLE',
    'EX-HLG-KAYAK','EX-HLG-SUNGSOT','EX-SGN-CITY','EX-SGN-CUCHI',
    'EX-SIN-GARDENS','EX-SIN-SENTOSA') AND x.cruise_stop_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM public."Participation" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."Registration" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."TourGroup" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."TourPackageExcursion" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."FarePackageBenefit" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."DepartureFarePackageBenefit" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."BookingFareBenefitSnapshot" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."CruisePackageAddonOffer" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."StaffActivityQualification" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."CruiseStaffDuty" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."ShoreExcursion" source WHERE source.source_excursion_id=x.shore_excursion_id);

-- The four fake V33 suppliers can be deleted only if no real tour or supplier-owned schedule refers to them.
-- Otherwise scrub synthetic contacts and retain the supplier as inactive/unverified.
UPDATE public."Supplier" s
SET supplier_name='Legacy demo supplier (disabled) ' || right(s.supplier_id::text,4),
    contact_name='Legacy demo record', contact_phone=NULL, contact_email=NULL,
    status='INACTIVE', verification_status='PENDING', verified_at=NULL, verified_by=NULL,
    verification_notes='LEGACY_DEMO: synthetic V33 supplier; no commercial verification.',
    notes='LEGACY_DEMO: retained for referential integrity; not an approved supplier.', updated_at=now()
WHERE s.supplier_id IN (
    'c1000000-0000-0000-0000-000000000001',
    'c1000000-0000-0000-0000-000000000002',
    'c1000000-0000-0000-0000-000000000003',
    'c1000000-0000-0000-0000-000000000004')
  AND NOT EXISTS (SELECT 1 FROM public."ShoreExcursion" other
      WHERE other.supplier_id=s.supplier_id AND other.excursion_code NOT LIKE 'EX-%')
  AND NOT EXISTS (SELECT 1 FROM public."ServiceSchedule" schedule WHERE schedule.supplier_id=s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."OperationalSeedTour" seed WHERE seed.verified_supplier_id=s.supplier_id);

DELETE FROM public."Supplier" s
WHERE s.supplier_name LIKE 'Legacy demo supplier (disabled) %'
  AND NOT EXISTS (SELECT 1 FROM public."ShoreExcursion" x WHERE x.supplier_id=s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."ServiceSchedule" x WHERE x.supplier_id=s.supplier_id)
  AND NOT EXISTS (SELECT 1 FROM public."OperationalSeedTour" x WHERE x.verified_supplier_id=s.supplier_id);

-- Retire clearly marked demo master records without deleting their relational history or snapshots.
UPDATE public."Service"
SET status = 'INACTIVE', can_sell_independently = false, can_buy_onboard = false,
    can_buy_pre_cruise = false, updated_at = now()
WHERE service_code LIKE 'DEMO-%' AND status = 'ACTIVE';

UPDATE public."ServiceSchedule" schedule
SET status = 'CANCELLED', updated_at = now()
FROM public."Service" service
WHERE schedule.service_id = service.service_id AND service.service_code LIKE 'DEMO-%'
  AND schedule.cruise_id IS NULL AND schedule.cruise_stop_id IS NULL
  AND schedule.status IN ('OPEN', 'FULL', 'CLOSED');

UPDATE public."Product"
SET status = 'INACTIVE', updated_at = now()
WHERE product_code LIKE 'DEMO-%' AND status = 'ACTIVE';

UPDATE public."TourPackage"
SET status = 'INACTIVE', updated_at = now()
WHERE package_code LIKE 'DEMO-%' AND status = 'ACTIVE';

UPDATE public."Ship" ship
SET status = 'RETIRED', updated_at = now()
WHERE ship_code = 'DEMO-CATALOG-SHIP' AND status IN ('READY', 'IN_SERVICE')
  AND NOT EXISTS (
      SELECT 1 FROM public."Cruise" cruise
      WHERE cruise.ship_id = ship.ship_id AND cruise.status NOT IN ('COMPLETED', 'CANCELLED')
  );

-- MD-EX-003 is a Ha Long Bay definition incorrectly attached to the cargo-focused Cai Lan code.
-- Remap only when the official cruise terminal is active, the existing destination access is present,
-- and no tour-group or booking history depends on the old port assignment.
UPDATE public."ShoreExcursion" x
SET port_id=canonical.port_id,
    notes=concat_ws(E'\n',NULLIF(x.notes,''),
        'Cảng danh mục đã đối chiếu: Cảng tàu khách quốc tế Hạ Long; xác nhận cầu theo từng chuyến.'),
    updated_at=now()
FROM public."Port" original, public."Port" canonical
WHERE x.excursion_code='MD-EX-003' AND x.cruise_stop_id IS NULL
  AND original.port_id=x.port_id AND original.port_code='VNQNH'
  AND canonical.port_code='VNHLG' AND canonical.status='ACTIVE'
  AND EXISTS (SELECT 1 FROM public."PortDestinationAccess" a
      WHERE a.port_id=canonical.port_id AND a.destination_id=x.destination_id)
  AND NOT EXISTS (SELECT 1 FROM public."TourGroup" g WHERE g.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."Registration" r WHERE r.shore_excursion_id=x.shore_excursion_id)
  AND NOT EXISTS (SELECT 1 FROM public."Participation" r WHERE r.shore_excursion_id=x.shore_excursion_id);

-- If references block the remap, the excursion stays closed for manual data review.
UPDATE public."ShoreExcursion" x
SET definition_status='INACTIVE',
    notes=concat_ws(E'\n',NULLIF(x.notes,''),
        'Chưa mở danh mục: cần xác nhận lại cảng; Cái Lân chưa được xác nhận là bến đón tàu du lịch.'),
    updated_at=now()
FROM public."Port" p
WHERE x.excursion_code='MD-EX-003' AND x.cruise_stop_id IS NULL
  AND p.port_id=x.port_id AND p.port_code='VNQNH';

-- Link missing destinations to a uniquely identified, active destination served by the selected port.
WITH candidates AS (
    SELECT x.shore_excursion_id, d.destination_id,
           count(*) OVER (PARTITION BY x.shore_excursion_id) AS matches
    FROM casms_sim_shore_design seed
    JOIN public."ShoreExcursion" x ON x.excursion_code = seed.code AND x.cruise_stop_id IS NULL
    JOIN public."PortDestinationAccess" a ON a.port_id = x.port_id
    JOIN public."Destination" d ON d.destination_id = a.destination_id AND d.status = 'ACTIVE'
    WHERE x.destination_id IS NULL AND lower(d.destination_name) = lower(seed.destination_name)
)
UPDATE public."ShoreExcursion" x
SET destination_id = candidates.destination_id, updated_at = now()
FROM candidates
WHERE candidates.matches = 1 AND candidates.shore_excursion_id = x.shore_excursion_id;

UPDATE public."ShoreExcursion" x
SET description = COALESCE(NULLIF(btrim(x.description), ''), seed.description_vi),
    meeting_point = CASE WHEN NULLIF(btrim(x.meeting_point), '') IS NULL
                          OR btrim(x.meeting_point) = 'Chưa xác nhận điểm tập trung'
                         THEN 'Điểm tập trung sẽ được xác nhận với điều phối cảng và nhà cung cấp trước chuyến.'
                         ELSE x.meeting_point END,
    estimated_duration_minutes = CASE WHEN schedule.data_origin = 'INDICATIVE_NOT_APPROVED'
                          THEN seed.duration_minutes ELSE COALESCE(x.estimated_duration_minutes, seed.duration_minutes) END,
    minimum_participants = COALESCE(x.minimum_participants, 6),
    maximum_capacity = COALESCE(x.maximum_capacity, 24),
    required_staff_count = GREATEST(x.required_staff_count, 2),
    price = CASE WHEN x.price IS NULL OR x.currency_code IS DISTINCT FROM 'VND' AND x.excursion_code LIKE 'EX-%'
                 THEN seed.price_vnd ELSE x.price END,
    currency_code = CASE WHEN x.price IS NULL OR x.currency_code IS DISTINCT FROM 'VND' AND x.excursion_code LIKE 'EX-%'
                         THEN 'VND' ELSE x.currency_code END,
    updated_at = now()
FROM casms_sim_shore_design seed
JOIN public."ShoreExcursion" source ON source.excursion_code = seed.code AND source.cruise_stop_id IS NULL
JOIN public."Port" p ON p.port_id = source.port_id
LEFT JOIN public."ShoreExcursionScheduleTemplate" schedule ON schedule.shore_excursion_id = source.shore_excursion_id
WHERE x.shore_excursion_id = source.shore_excursion_id
  AND (NULLIF(btrim(x.description), '') IS NULL OR NULLIF(btrim(x.meeting_point), '') IS NULL
       OR btrim(x.meeting_point) = 'Chưa xác nhận điểm tập trung' OR x.estimated_duration_minutes IS NULL
       OR schedule.data_origin = 'INDICATIVE_NOT_APPROVED');

INSERT INTO public."ShoreExcursionScheduleTemplate" (shore_excursion_id, duration_minutes, return_buffer_minutes, data_origin)
SELECT x.shore_excursion_id, x.estimated_duration_minutes, 60, 'INDICATIVE_NOT_APPROVED'
FROM casms_sim_shore_design seed
JOIN public."ShoreExcursion" x ON x.excursion_code = seed.code AND x.cruise_stop_id IS NULL
WHERE x.estimated_duration_minutes > 0
ON CONFLICT (shore_excursion_id) DO UPDATE
SET duration_minutes = EXCLUDED.duration_minutes,
    return_buffer_minutes = GREATEST(public."ShoreExcursionScheduleTemplate".return_buffer_minutes, 60),
    data_origin = 'INDICATIVE_NOT_APPROVED'
WHERE public."ShoreExcursionScheduleTemplate".data_origin = 'INDICATIVE_NOT_APPROVED';

UPDATE public."ShoreExcursion" x
SET definition_status = 'ACTIVE', updated_at = now()
FROM casms_sim_shore_design seed, public."PortDestinationAccess" a, public."Port" p,
     public."Destination" d, public."Supplier" s
WHERE x.excursion_code = seed.code AND x.cruise_stop_id IS NULL
  AND x.definition_status = 'DRAFT' AND x.status = 'PLANNED'
  AND a.port_id = x.port_id AND a.destination_id = x.destination_id
  AND p.port_id = a.port_id AND p.status = 'ACTIVE' AND d.destination_id = a.destination_id AND d.status = 'ACTIVE'
  AND s.supplier_id = x.supplier_id AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED'
  AND x.estimated_duration_minutes > 60 AND NULLIF(btrim(x.meeting_point), '') IS NOT NULL
  AND x.maximum_capacity >= x.minimum_participants AND x.price >= 0;

-- Mark project-reference values as proposals, including supplier confirmation and terminal meeting rules.
UPDATE public."ShoreExcursion" x
SET notes=concat_ws(E'\n',NULLIF(x.notes,''),
    'CATALOG_PROPOSAL: Giá, thời lượng, sức chứa và nhân sự theo bộ tham chiếu đồ án; điểm tập trung chờ cảng/nhà cung cấp xác nhận. Chưa duyệt điều kiện thương mại.'),
    updated_at=now()
FROM casms_sim_shore_design seed
WHERE x.excursion_code=seed.code AND x.cruise_stop_id IS NULL
  AND COALESCE(x.notes,'') NOT LIKE '%CATALOG_PROPOSAL:%';

-- Keep an enriched tour in draft review until its real supplier, port access, destination,
-- and operational data pass the existing approval gate.
UPDATE public."ShoreExcursion" x
SET definition_status='DRAFT',
    notes = concat_ws(E'\n', NULLIF(x.notes, ''),
        'Chưa mở danh mục: nhà cung cấp chưa duyệt; giá, sức chứa, điểm tập trung và điều kiện cảng cần xác nhận.'),
    updated_at=now()
FROM casms_sim_shore_design seed
JOIN public."ShoreExcursion" source ON source.excursion_code=seed.code AND source.cruise_stop_id IS NULL
LEFT JOIN public."Port" p ON p.port_id=source.port_id
LEFT JOIN public."Destination" d ON d.destination_id=source.destination_id
LEFT JOIN public."Supplier" s ON s.supplier_id=source.supplier_id
WHERE x.shore_excursion_id=source.shore_excursion_id AND x.definition_status='ACTIVE'
  AND (p.status IS DISTINCT FROM 'ACTIVE' OR d.status IS DISTINCT FROM 'ACTIVE'
       OR s.status IS DISTINCT FROM 'ACTIVE' OR s.verification_status IS DISTINCT FROM 'VERIFIED'
       OR NOT EXISTS (SELECT 1 FROM public."PortDestinationAccess" a WHERE a.port_id=x.port_id AND a.destination_id=x.destination_id)
       OR x.estimated_duration_minutes IS NULL OR x.maximum_capacity IS NULL
       OR x.minimum_participants IS NULL OR x.meeting_point IS NULL OR x.price IS NULL);

INSERT INTO public."CatalogTranslation" (entity_kind, entity_code, locale, display_name, description)
SELECT 'SHORE_TOUR', x.excursion_code, localized.locale, localized.title, localized.description
FROM casms_sim_shore_design seed
JOIN public."ShoreExcursion" x ON x.excursion_code = seed.code AND x.cruise_stop_id IS NULL
CROSS JOIN LATERAL (VALUES ('vi', x.excursion_name, seed.description_vi),
                           ('en', seed.title_en, seed.description_en)) localized(locale, title, description)
ON CONFLICT (entity_kind, entity_code, locale) DO UPDATE
SET description = EXCLUDED.description, updated_at = now()
WHERE NULLIF(btrim(public."CatalogTranslation".description), '') IS NULL;

-- Positive-price retail-like services. Scheduling, area and permission checks remain in the normal API.
UPDATE public."Service"
SET can_sell_independently = true, can_buy_onboard = true,
    can_buy_pre_cruise = service_code IN ('MD-SVC-019', 'OP-SVC-020'),
    updated_at = now()
WHERE service_code IN ('MD-SVC-006','MD-SVC-007','MD-SVC-008','MD-SVC-009','MD-SVC-010',
    'MD-SVC-013','MD-SVC-014','MD-SVC-019','MD-SVC-028',
    'OP-SVC-006','OP-SVC-007','OP-SVC-008','OP-SVC-009','OP-SVC-010','OP-SVC-011','OP-SVC-012',
    'OP-SVC-020','OP-SVC-022','OP-SVC-029','OP-SVC-031','OP-SVC-032','OP-SVC-033','OP-SVC-034','OP-SVC-035','OP-SVC-036')
  AND status = 'ACTIVE' AND price > 0
  AND can_sell_independently = false AND can_buy_onboard = false AND can_buy_pre_cruise = false
  AND (description LIKE '% | Giá và năng lực đề xuất nội bộ; chưa duyệt mở bán.'
       OR description LIKE '% | Giá đề xuất; chưa duyệt mở bán.');
