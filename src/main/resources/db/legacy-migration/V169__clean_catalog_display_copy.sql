-- Row-specific copy for the identified V3/V4 catalog. Only exact seed descriptions or
-- their complete V15/V16 derivatives qualify for replacement. Preserve custom copy,
-- scheduling fields, operational policies, and every existing identifier.
CREATE TEMP TABLE casms_catalog_copy (
    entity_kind text NOT NULL,
    entity_code text NOT NULL,
    vi_name text NOT NULL,
    en_name text NOT NULL,
    seed_minutes integer,
    seed_capacity integer,
    seed_staff integer,
    seed_unit text,
    vi_description text NOT NULL,
    en_description text NOT NULL,
    PRIMARY KEY (entity_kind, entity_code)
) ON COMMIT DROP;

INSERT INTO casms_catalog_copy VALUES
    ('ACTIVITY', 'MD-ACT-001', 'Nhạc acoustic', 'Acoustic music', 60, 80, 1, NULL, 'Nhạc acoustic biểu diễn trực tiếp với nhạc cụ mộc, tạo không gian để khách thưởng thức âm nhạc trên tàu.', 'Live acoustic music with unplugged instruments for guests to enjoy onboard.'),
    ('ACTIVITY', 'MD-ACT-002', 'Biểu diễn nhạc dân tộc', 'Traditional music performance', 60, 100, 1, NULL, 'Chương trình giới thiệu âm nhạc truyền thống qua các tiết mục biểu diễn và âm sắc nhạc cụ dân tộc.', 'A performance introducing traditional music and the sounds of its instruments.'),
    ('ACTIVITY', 'MD-ACT-003', 'Đố vui văn hóa Việt Nam', 'Vietnamese culture quiz', 45, 40, 1, NULL, 'Các câu hỏi tương tác giúp khách tìm hiểu phong tục, ẩm thực và đời sống Việt Nam.', 'An interactive quiz exploring Vietnamese customs, food and everyday life.'),
    ('ACTIVITY', 'MD-ACT-004', 'Chiếu phim', 'Movie screening', 120, 80, 1, NULL, 'Buổi chiếu phim theo lịch giải trí trên tàu. Tựa phim được thông báo cùng chương trình của chuyến.', 'A screening on the onboard entertainment schedule. The film title is announced with the cruise programme.'),
    ('ACTIVITY', 'MD-ACT-005', 'Workshop nấu món Việt', 'Vietnamese cooking workshop', 90, 20, 1, NULL, 'Buổi trải nghiệm làm món Việt, từ nhận biết nguyên liệu đến thực hành các bước chế biến theo hướng dẫn.', 'A hands-on introduction to Vietnamese cooking, from recognizing ingredients to following preparation steps.'),
    ('ACTIVITY', 'MD-ACT-006', 'Lớp khiêu vũ', 'Dance class', 60, 30, 1, NULL, 'Lớp giới thiệu nhịp nhạc và các bước khiêu vũ cơ bản để khách luyện tập theo hướng dẫn.', 'A class introducing rhythm and basic dance steps for guests to practise with guidance.'),
    ('ACTIVITY', 'MD-ACT-007', 'Yoga bình minh', 'Sunrise yoga', 45, 25, 1, NULL, 'Buổi yoga đầu ngày kết hợp nhịp thở và các động tác nhẹ theo hướng dẫn.', 'An early yoga session combining guided breathing with gentle movements.'),
    ('ACTIVITY', 'MD-ACT-008', 'Thiền thư giãn', 'Relaxation meditation', 30, 25, 1, NULL, 'Buổi thực hành chú ý vào hơi thở và thả lỏng cơ thể trong không gian yên tĩnh.', 'A quiet guided session focused on breathing and relaxing the body.'),
    ('ACTIVITY', 'MD-ACT-009', 'Thể dục buổi sáng', 'Morning exercise', 45, 35, 1, NULL, 'Buổi vận động nhẹ đầu ngày với các động tác khởi động và giãn cơ theo hướng dẫn.', 'A gentle morning exercise session with guided warm-up and stretching.'),
    ('ACTIVITY', 'MD-ACT-010', 'Giãn cơ', 'Stretching', 30, 25, 1, NULL, 'Buổi tập các động tác kéo giãn chậm, chú ý biên độ vận động thoải mái của từng người.', 'A slow stretching session focused on each participant''s comfortable range of movement.'),
    ('ACTIVITY', 'MD-ACT-011', 'Hướng dẫn sơ cứu cơ bản', 'Basic first-aid orientation', 45, 30, 1, NULL, 'Giới thiệu các bước ứng phó ban đầu và cách gọi hỗ trợ khi gặp tình huống cần sơ cứu trên tàu.', 'An introduction to initial responses and how to call for help in a first-aid situation onboard.'),
    ('ACTIVITY', 'MD-ACT-012', 'Gấp giấy', 'Origami', 45, 20, 1, NULL, 'Buổi học gấp giấy theo từng nếp để tạo thành hình, với mẫu hướng dẫn cho từng bước.', 'A step-by-step paper-folding session that turns simple folds into finished shapes.'),
    ('ACTIVITY', 'MD-ACT-013', 'Vẽ tranh', 'Painting', 60, 20, 1, NULL, 'Buổi thực hành lựa chọn màu, bố cục và thể hiện ý tưởng qua một bức tranh riêng.', 'A painting session for exploring colour, composition and personal ideas.'),
    ('ACTIVITY', 'MD-ACT-014', 'Trò chơi gia đình', 'Family games', 60, 40, 1, NULL, 'Các trò chơi theo nhóm để thành viên gia đình cùng phối hợp, trao đổi và giải thử thách.', 'Team games where family members cooperate, communicate and tackle challenges together.'),
    ('ACTIVITY', 'MD-ACT-015', 'Kể chuyện biển đảo', 'Island storytelling', 45, 30, 1, NULL, 'Buổi kể chuyện giới thiệu đời sống, cảnh quan và những câu chuyện gắn với biển đảo.', 'A storytelling session about island life, coastal landscapes and their stories.'),
    ('ACTIVITY', 'MD-ACT-016', 'Workshop thủ công', 'Craft workshop', 60, 20, 1, NULL, 'Buổi thực hành làm đồ thủ công theo mẫu, từ chọn vật liệu đến hoàn thiện sản phẩm.', 'A hands-on craft session from selecting materials to completing a piece.'),
    ('ACTIVITY', 'MD-ACT-017', 'Chào đón hành khách', 'Welcome event', 45, 100, 1, NULL, 'Chương trình chào mừng giới thiệu các bộ phận hỗ trợ và cách theo dõi lịch sinh hoạt trên tàu.', 'A welcome event that introduces guest support teams and how to follow the onboard programme.'),
    ('ACTIVITY', 'MD-ACT-018', 'Hướng dẫn an toàn', 'Safety briefing', 30, 100, 1, NULL, 'Buổi hướng dẫn cách nhận biết tín hiệu khẩn cấp, điểm tập trung và cách làm theo chỉ dẫn của thuyền viên.', 'A briefing on emergency signals, muster locations and how to follow crew instructions.'),
    ('ACTIVITY', 'MD-ACT-019', 'Gala chào mừng', 'Welcome gala', 90, 100, 1, NULL, 'Buổi gala mở đầu hành trình để hành khách làm quen và tham gia chương trình chào mừng.', 'A gala marking the start of the cruise, where guests meet and join the welcome programme.'),
    ('ACTIVITY', 'MD-ACT-020', 'Tiệc chia tay', 'Farewell party', 90, 100, 1, NULL, 'Buổi gặp mặt cuối chuyến để hành khách cùng nhìn lại những trải nghiệm trong hành trình.', 'An end-of-cruise gathering to reflect on the experiences shared during the voyage.'),
    ('ACTIVITY', 'OP-ACT-001', 'Trình diễn pha cà phê', 'Coffee brewing demonstration', 45, 25, 2, NULL, 'Buổi trình diễn cách chuẩn bị và pha cà phê, giúp khách quan sát từng bước từ nguyên liệu đến đồ uống hoàn chỉnh.', 'A coffee demonstration showing the preparation steps from ingredients to the finished drink.'),
    ('ACTIVITY', 'OP-ACT-002', 'Đêm karaoke', 'Karaoke night', 90, 50, 2, NULL, 'Hoạt động hát karaoke theo lượt, nơi khách có thể chọn bài và tham gia cùng những người khác.', 'A turn-taking karaoke session where guests choose songs and sing with others.'),
    ('ACTIVITY', 'OP-ACT-003', 'Bingo trên tàu', 'Cruise bingo (no wagering)', 45, 50, 2, NULL, 'Trò chơi đánh dấu các số được xướng để hoàn thành mẫu trên thẻ. Hoạt động không cá cược.', 'A game of marking called numbers to complete a pattern on a card. No wagering is involved.'),
    ('ACTIVITY', 'OP-ACT-004', 'Câu lạc bộ đọc sách', 'Book club', 45, 20, 2, NULL, 'Buổi gặp gỡ để trao đổi về sách, chia sẻ đoạn yêu thích và thảo luận cảm nhận khi đọc.', 'A gathering to discuss books, share favourite passages and compare reading impressions.'),
    ('ACTIVITY', 'OP-ACT-005', 'Thi ảnh phong cảnh', 'Scenery photo contest', 60, 30, 2, NULL, 'Hoạt động chụp và chia sẻ ảnh phong cảnh để khách thử các góc nhìn và bố cục khác nhau.', 'A scenery photography contest encouraging guests to explore different viewpoints and compositions.'),
    ('ACTIVITY', 'OP-ACT-006', 'Lớp nhảy salsa', 'Salsa class', 60, 30, 2, NULL, 'Lớp làm quen nhịp salsa và các bước cơ bản, với thời gian luyện tập theo nhạc.', 'An introduction to salsa rhythm and basic steps, with time to practise to music.'),
    ('ACTIVITY', 'OP-ACT-007', 'Pilates cơ bản', 'Beginner Pilates', 45, 20, 2, NULL, 'Buổi Pilates nhập môn chú trọng tư thế, nhịp thở và các động tác kiểm soát có hướng dẫn.', 'An introductory Pilates session focused on posture, breathing and guided controlled movement.'),
    ('ACTIVITY', 'OP-ACT-008', 'Thái cực quyền', 'Tai chi', 45, 25, 2, NULL, 'Buổi thực hành chuỗi động tác thái cực quyền chậm, kết hợp chuyển trọng tâm với nhịp thở.', 'A session practising slow tai chi sequences and coordinating weight shifts with breathing.'),
    ('ACTIVITY', 'OP-ACT-009', 'Tập thở thư giãn', 'Breathing relaxation', 30, 20, 2, NULL, 'Buổi hướng dẫn hít thở chậm và theo dõi nhịp thở để thư giãn.', 'A guided relaxation session using slow breathing and attention to the breath.'),
    ('ACTIVITY', 'OP-ACT-010', 'Đi bộ boong có hướng dẫn', 'Guided deck walk', 30, 20, 2, NULL, 'Buổi đi bộ theo nhóm trên boong, di chuyển theo lộ trình và chỉ dẫn an toàn của người hướng dẫn.', 'A guided deck walk where the group follows the route and the guide''s safety instructions.'),
    ('ACTIVITY', 'OP-ACT-011', 'Làm thiệp biển', 'Ocean postcard craft', 60, 20, 2, NULL, 'Buổi làm thiệp với chủ đề biển, để khách tự chọn bố cục, trang trí và hoàn thiện tấm thiệp.', 'A sea-themed postcard craft session where guests design, decorate and finish a card.'),
    ('ACTIVITY', 'OP-ACT-012', 'Kể chuyện gia đình', 'Family storytelling', 45, 25, 2, NULL, 'Buổi kể chuyện có sự tham gia của các thành viên gia đình, khuyến khích lắng nghe và tiếp nối câu chuyện.', 'A family storytelling session that encourages listening and building on one another''s stories.'),
    ('ACTIVITY', 'OP-ACT-013', 'Vẽ tranh cát', 'Sand art', 60, 20, 2, NULL, 'Buổi làm tranh cát màu hướng dẫn khách phối màu và tạo hình theo bố cục của riêng mình.', 'A coloured-sand art session guiding guests to combine colours and create their own designs.'),
    ('ACTIVITY', 'OP-ACT-014', 'Thử thách xếp hình', 'Puzzle challenge', 45, 24, 2, NULL, 'Thử thách ghép các mảnh thành hình hoàn chỉnh, có thể thực hiện cá nhân hoặc phối hợp theo nhóm.', 'A challenge to assemble pieces into a complete picture, individually or as a team.'),
    ('ACTIVITY', 'OP-ACT-015', 'Giới thiệu điểm đến', 'Destination briefing', 45, 80, 2, NULL, 'Buổi giới thiệu thông tin về các điểm đến của hành trình và những lưu ý trước khi lên bờ.', 'A briefing on the cruise destinations and practical points to consider before going ashore.'),
    ('ACTIVITY', 'OP-ACT-016', 'Ngắm hoàng hôn có hướng dẫn', 'Guided sunset viewing', 45, 40, 2, NULL, 'Buổi quan sát hoàng hôn theo hướng dẫn tại khu vực tập trung được thông báo cho khách.', 'A guided sunset viewing session at the gathering area announced to guests.'),
    ('SERVICE', 'MD-SVC-001', 'Buffet sáng', 'Breakfast buffet', NULL, NULL, NULL, NULL, 'Bữa sáng tự chọn tại nhà hàng trên tàu. Khách chọn các món đang phục vụ tại quầy buffet.', 'A self-service breakfast in the onboard restaurant with a choice of dishes from the buffet.'),
    ('SERVICE', 'MD-SVC-002', 'Buffet trưa', 'Lunch buffet', NULL, NULL, NULL, NULL, 'Bữa trưa tự chọn để hành khách dùng bữa tại nhà hàng theo giờ phục vụ của chuyến.', 'A lunch buffet served in the restaurant during the cruise''s dining hours.'),
    ('SERVICE', 'MD-SVC-003', 'Bữa tối gọi món', 'À la carte dinner', NULL, NULL, NULL, NULL, 'Bữa tối tại nhà hàng, nơi khách chọn từng món từ thực đơn gọi món đang phục vụ.', 'A restaurant dinner where guests select individual dishes from the available à la carte menu.'),
    ('SERVICE', 'MD-SVC-004', 'Thực đơn chay', 'Vegetarian meal', NULL, NULL, NULL, NULL, 'Suất ăn chay được chuẩn bị theo lựa chọn phù hợp trong thực đơn của nhà hàng.', 'A vegetarian meal prepared from the restaurant''s available menu options.'),
    ('SERVICE', 'MD-SVC-005', 'Bữa sáng tại phòng', 'In-room breakfast', NULL, NULL, NULL, NULL, 'Bữa sáng được phục vụ tại cabin theo yêu cầu đã xác nhận với bộ phận phụ trách.', 'Breakfast served in the cabin after the request is confirmed with the relevant team.'),
    ('SERVICE', 'MD-SVC-006', 'Cà phê', 'Coffee', NULL, NULL, NULL, NULL, 'Cà phê phục vụ theo từng cốc. Khách chọn loại đồ uống từ danh mục đang có tại quầy.', 'Coffee served by the cup, selected from the options available at the counter.'),
    ('SERVICE', 'MD-SVC-007', 'Trà Việt', 'Vietnamese tea', NULL, NULL, NULL, NULL, 'Trà Việt được phục vụ theo từng cốc để khách thưởng thức tại khu vực đồ uống.', 'Vietnamese tea served by the cup for guests to enjoy at the beverage area.'),
    ('SERVICE', 'MD-SVC-008', 'Nước ép trái cây', 'Fruit juice', NULL, NULL, NULL, NULL, 'Nước ép trái cây phục vụ theo ly, với loại trái cây tùy vào lựa chọn hiện có.', 'Fruit juice served by the glass, with flavours depending on what is available.'),
    ('SERVICE', 'MD-SVC-009', 'Mocktail', 'Mocktail', NULL, NULL, NULL, NULL, 'Đồ uống pha chế không cồn phục vụ theo từng ly tại quầy bar.', 'A non-alcoholic mixed drink served by the glass at the bar.'),
    ('SERVICE', 'MD-SVC-010', 'Nước uống đóng chai', 'Bottled water', NULL, NULL, NULL, NULL, 'Nước uống đóng chai để dùng tại cabin hoặc mang theo khi di chuyển trên tàu.', 'Bottled drinking water for use in the cabin or while moving around the ship.'),
    ('SERVICE', 'MD-SVC-011', 'Dọn phòng hằng ngày', 'Daily housekeeping', NULL, NULL, NULL, NULL, 'Dọn và sắp xếp cabin trong ngày theo lịch của bộ phận buồng phòng.', 'Daytime cabin cleaning and tidying according to the housekeeping team''s schedule.'),
    ('SERVICE', 'MD-SVC-012', 'Thay khăn', 'Towel replacement', NULL, NULL, NULL, NULL, 'Thay khăn đã sử dụng trong cabin khi khách gửi yêu cầu cho buồng phòng.', 'Replacement of used cabin towels on request to housekeeping.'),
    ('SERVICE', 'MD-SVC-013', 'Giặt ủi', 'Laundry', NULL, NULL, NULL, NULL, 'Dịch vụ giặt quần áo theo từng món, có quy trình giao nhận với bộ phận buồng phòng.', 'Garment laundering by item, with collection and return arranged through housekeeping.'),
    ('SERVICE', 'MD-SVC-014', 'Ủi quần áo', 'Ironing', NULL, NULL, NULL, NULL, 'Dịch vụ là phẳng quần áo theo từng món để khách chuẩn bị trang phục trong chuyến.', 'Pressing of individual garments so guests can prepare their clothing during the cruise.'),
    ('SERVICE', 'MD-SVC-015', 'Massage thư giãn', 'Relaxation massage', NULL, NULL, NULL, NULL, 'Buổi massage với các động tác thư giãn cơ thể. Khách trao đổi trước với nhân viên về nhu cầu và lưu ý sức khỏe.', 'A massage session focused on relaxation. Guests can discuss their needs and health considerations beforehand.'),
    ('SERVICE', 'MD-SVC-016', 'Chăm sóc da mặt', 'Facial treatment', NULL, NULL, NULL, NULL, 'Buổi chăm sóc da mặt theo lịch, với nội dung và sản phẩm phù hợp được trao đổi trước khi thực hiện.', 'A scheduled facial treatment. The approach and suitable products are discussed before it begins.'),
    ('SERVICE', 'MD-SVC-017', 'Xông hơi', 'Sauna', NULL, NULL, NULL, NULL, 'Quyền sử dụng khu xông hơi theo giờ và điều kiện vận hành của khu chăm sóc sức khỏe.', 'Access to the sauna during the wellness area''s operating hours and subject to its conditions.'),
    ('SERVICE', 'MD-SVC-018', 'Huấn luyện thể hình', 'Fitness coaching', NULL, NULL, NULL, NULL, 'Buổi hướng dẫn tập thể hình với các động tác được điều chỉnh theo khả năng vận động của khách.', 'A fitness coaching session with exercises adjusted to the guest''s physical ability.'),
    ('SERVICE', 'MD-SVC-019', 'Wi-Fi tiêu chuẩn', 'Standard Wi-Fi', NULL, NULL, NULL, NULL, 'Gói kết nối Wi-Fi tiêu chuẩn để sử dụng mạng trên tàu theo thời hạn đã đăng ký.', 'Standard Wi-Fi access for using the onboard network during the registered access period.'),
    ('SERVICE', 'MD-SVC-020', 'Hỗ trợ kết nối thiết bị', 'Device connection assistance', NULL, NULL, NULL, NULL, 'Hỗ trợ thao tác kết nối điện thoại hoặc thiết bị cá nhân vào mạng Wi-Fi trên tàu.', 'Help connecting a phone or another personal device to the ship''s Wi-Fi network.'),
    ('SERVICE', 'MD-SVC-021', 'Hỗ trợ hành lý', 'Luggage assistance', NULL, NULL, NULL, NULL, 'Nhân viên hỗ trợ khách di chuyển hành lý trong những chặng phục vụ của chuyến.', 'Crew assistance with moving guest luggage during the relevant stages of the cruise.'),
    ('SERVICE', 'MD-SVC-022', 'Hỗ trợ khách cần trợ giúp', 'Guest assistance', NULL, NULL, NULL, NULL, 'Hỗ trợ hành khách cần trợ giúp để xác định nhu cầu và liên hệ đúng bộ phận trên tàu.', 'Assistance in identifying a guest''s needs and contacting the relevant onboard team.'),
    ('SERVICE', 'MD-SVC-023', 'Dịch vụ lễ tân', 'Reception service', NULL, NULL, NULL, NULL, 'Lễ tân tiếp nhận câu hỏi về chuyến đi và hướng dẫn khách đến bộ phận phụ trách.', 'Reception handles cruise-related questions and directs guests to the appropriate team.'),
    ('SERVICE', 'MD-SVC-024', 'Hỗ trợ đặt tour', 'Tour booking assistance', NULL, NULL, NULL, NULL, 'Nhân viên hỗ trợ tìm hiểu các tour hiện có và hướng dẫn các bước đăng ký theo chương trình của chuyến.', 'Help finding available excursions and understanding how to register within the cruise programme.'),
    ('SERVICE', 'MD-SVC-025', 'Câu lạc bộ trẻ em', 'Kids club', NULL, NULL, NULL, NULL, 'Các hoạt động dành cho trẻ tại câu lạc bộ trên tàu, theo lịch và điều kiện tham gia của từng buổi.', 'Children''s activities at the onboard club, subject to each session''s schedule and participation requirements.'),
    ('SERVICE', 'MD-SVC-026', 'Workshop thủ công', 'Craft workshop', NULL, NULL, NULL, NULL, 'Buổi thực hành làm vật phẩm thủ công, nơi khách có thể thử kỹ thuật và hoàn thiện sản phẩm của mình.', 'A hands-on workshop where guests practise a craft technique and complete a piece of their own.'),
    ('SERVICE', 'MD-SVC-027', 'Chụp ảnh chân dung', 'Portrait photography', NULL, NULL, NULL, NULL, 'Buổi chụp ảnh tập trung vào chân dung của khách, với thời gian và địa điểm được thống nhất khi đặt.', 'A portrait photography session with the time and venue agreed at booking.'),
    ('SERVICE', 'MD-SVC-028', 'In ảnh lưu niệm', 'Souvenir photo print', NULL, NULL, NULL, NULL, 'Dịch vụ in ảnh đã chọn để tạo bản lưu niệm hữu hình sau khi chụp.', 'A printing service for turning a selected photograph into a physical keepsake.'),
    ('SERVICE', 'MD-SVC-029', 'Bữa tối gọi món', 'À la carte dinner', NULL, NULL, NULL, NULL, 'Suất bữa tối chọn từng món theo thực đơn phục vụ tại nhà hàng trên tàu.', 'An onboard restaurant dinner with dishes selected individually from the menu being served.'),
    ('SERVICE', 'MD-SVC-030', 'Bữa ăn chay theo yêu cầu', 'Vegetarian meal on request', NULL, NULL, NULL, NULL, 'Suất ăn chay chuẩn bị theo yêu cầu đã trao đổi với nhà hàng để xác nhận lựa chọn phù hợp.', 'A vegetarian meal prepared on request after suitable options are confirmed with the restaurant.'),
    ('SERVICE', 'MD-SVC-031', 'Bữa ăn theo dị ứng thực phẩm', 'Allergy-aware meal', NULL, NULL, NULL, NULL, 'Dịch vụ tiếp nhận thông tin dị ứng và xác nhận với nhà hàng khả năng chuẩn bị suất ăn phù hợp.', 'A service for communicating food allergies and checking whether the restaurant can prepare a suitable meal.'),
    ('SERVICE', 'MD-SVC-032', 'Bữa ăn trẻ em', 'Kids meal', NULL, NULL, NULL, NULL, 'Suất ăn dành cho trẻ, với lựa chọn món được xác nhận theo thực đơn hiện có.', 'A children''s meal with dishes selected from the options currently available.'),
    ('SERVICE', 'MD-SVC-033', 'Hỗ trợ khách hạn chế vận động', 'Accessibility assistance', NULL, NULL, NULL, NULL, 'Hỗ trợ hành khách hạn chế vận động trao đổi nhu cầu di chuyển và sử dụng các khu vực trên tàu.', 'Help for guests with reduced mobility in discussing access needs and getting around the ship.'),
    ('SERVICE', 'MD-SVC-034', 'Hỗ trợ thất lạc hành lý', 'Lost luggage assistance', NULL, NULL, NULL, NULL, 'Tiếp nhận thông tin về hành lý thất lạc và hướng dẫn khách liên hệ bộ phận xử lý của chuyến.', 'Help reporting lost luggage and contacting the team responsible for follow-up on the cruise.'),
    ('SERVICE', 'MD-SVC-035', 'Thông tin điểm đến', 'Destination information', NULL, NULL, NULL, NULL, 'Cung cấp thông tin về điểm dừng, chương trình lên bờ và các lưu ý thực tế cho khách.', 'Information about ports of call, the shore programme and practical considerations for guests.'),
    ('SERVICE', 'OP-SVC-001', 'Bữa tối hải sản', 'Seafood dinner', NULL, NULL, NULL, NULL, 'Bữa tối có món hải sản trong thực đơn của nhà hàng. Khách nên báo trước các lưu ý về dị ứng.', 'A restaurant dinner featuring seafood dishes. Guests should mention any allergies in advance.'),
    ('SERVICE', 'OP-SVC-002', 'Bữa tối món Việt', 'Vietnamese set dinner', NULL, NULL, NULL, NULL, 'Bữa tối theo suất gồm các món Việt được phục vụ theo thực đơn của chuyến.', 'A set dinner of Vietnamese dishes served according to the cruise menu.'),
    ('SERVICE', 'OP-SVC-003', 'Trà chiều', 'Afternoon tea', NULL, NULL, NULL, NULL, 'Set trà chiều phục vụ theo lịch nhà hàng, phù hợp cho khoảng nghỉ giữa các hoạt động trong ngày.', 'An afternoon tea set served on the restaurant schedule, offering a break between daytime activities.'),
    ('SERVICE', 'OP-SVC-004', 'Bữa sáng mang đi', 'Packed breakfast', NULL, NULL, NULL, NULL, 'Suất sáng đóng gói để khách mang theo khi có lịch di chuyển hoặc lên bờ.', 'A packed breakfast to take along when travelling or going ashore.'),
    ('SERVICE', 'OP-SVC-005', 'Suất ăn không gluten theo yêu cầu', 'Gluten-free meal on request', NULL, NULL, NULL, NULL, 'Tiếp nhận yêu cầu bữa ăn không gluten để nhà hàng xác nhận thực đơn có thể phục vụ.', 'A gluten-free meal request that allows the restaurant to confirm suitable menu options.'),
    ('SERVICE', 'OP-SVC-006', 'Sinh tố trái cây', 'Fruit smoothie', NULL, NULL, NULL, NULL, 'Đồ uống pha từ trái cây xay và phục vụ theo ly, với hương vị theo lựa chọn tại quầy.', 'A blended fruit drink served by the glass in the flavours available at the counter.'),
    ('SERVICE', 'OP-SVC-007', 'Cà phê pha máy', 'Espresso bar coffee', NULL, NULL, NULL, NULL, 'Cà phê pha máy tại quầy, với các lựa chọn từ thực đơn đồ uống hiện có.', 'Machine-brewed coffee from the counter''s available drinks menu.'),
    ('SERVICE', 'OP-SVC-008', 'Nước dừa tươi', 'Fresh coconut water', NULL, NULL, NULL, NULL, 'Nước dừa tươi phục vụ theo suất đồ uống, tùy nguồn cung tại quầy.', 'Fresh coconut water served as a drink, subject to availability at the counter.'),
    ('SERVICE', 'OP-SVC-009', 'Trà thảo mộc', 'Herbal tea', NULL, NULL, NULL, NULL, 'Trà pha từ thảo mộc, với loại trà được chọn theo danh mục phục vụ trên tàu.', 'Herbal infusions selected from the varieties served onboard.'),
    ('SERVICE', 'OP-SVC-010', 'Nước khoáng có ga', 'Sparkling water', NULL, NULL, NULL, NULL, 'Nước khoáng có ga đóng chai, phục vụ theo từng chai.', 'Bottled sparkling mineral water served by the bottle.'),
    ('SERVICE', 'OP-SVC-011', 'Giặt nhanh', 'Express laundry', NULL, NULL, NULL, NULL, 'Dịch vụ giặt ưu tiên theo từng món, với thời gian trả được xác nhận khi nhận đồ.', 'Priority laundry by item, with return timing confirmed at collection.'),
    ('SERVICE', 'OP-SVC-012', 'Giặt khô áo khoác', 'Jacket dry cleaning', NULL, NULL, NULL, NULL, 'Giặt khô áo khoác theo từng món sau khi nhân viên kiểm tra cách chăm sóc phù hợp.', 'Dry cleaning for individual jackets after staff check suitable garment care.'),
    ('SERVICE', 'OP-SVC-013', 'Dọn phòng buổi tối', 'Evening turndown', NULL, NULL, NULL, NULL, 'Dịch vụ sắp xếp cabin vào buổi tối để chuẩn bị không gian nghỉ ngơi cho khách.', 'Evening cabin turndown to prepare the room for the guest''s night.'),
    ('SERVICE', 'OP-SVC-014', 'Bổ sung vật dụng phòng', 'Cabin amenities refill', NULL, NULL, NULL, NULL, 'Bổ sung các vật dụng dùng trong cabin theo nhu cầu và danh mục của buồng phòng.', 'Replenishment of cabin supplies according to guest requests and housekeeping stock.'),
    ('SERVICE', 'OP-SVC-015', 'Massage chân', 'Foot massage', NULL, NULL, NULL, NULL, 'Buổi massage chân tập trung vào các động tác thư giãn bàn chân.', 'A foot massage session focused on relaxing the feet.'),
    ('SERVICE', 'OP-SVC-016', 'Massage đá nóng', 'Hot stone massage', NULL, NULL, NULL, NULL, 'Buổi massage sử dụng đá ấm. Khách nên trao đổi các lưu ý sức khỏe trước khi thực hiện.', 'A massage using warmed stones. Guests should discuss health considerations before the session.'),
    ('SERVICE', 'OP-SVC-017', 'Chăm sóc móng tay', 'Manicure', NULL, NULL, NULL, NULL, 'Dịch vụ chăm sóc móng tay, gồm trao đổi lựa chọn và làm gọn móng theo yêu cầu đã thống nhất.', 'A manicure that includes discussing available options and grooming the nails as agreed.'),
    ('SERVICE', 'OP-SVC-018', 'Chăm sóc móng chân', 'Pedicure', NULL, NULL, NULL, NULL, 'Dịch vụ chăm sóc móng chân theo lịch, với nội dung phù hợp được thống nhất trước buổi thực hiện.', 'A scheduled pedicure with the treatment options agreed before the session.'),
    ('SERVICE', 'OP-SVC-019', 'Lớp thể hình nhóm', 'Group fitness class', NULL, NULL, NULL, NULL, 'Lớp tập thể hình theo nhóm với các động tác được hướng dẫn từng bước.', 'A group fitness class with exercises taught step by step.'),
    ('SERVICE', 'OP-SVC-020', 'Wi-Fi cao cấp', 'Premium Wi-Fi', NULL, NULL, NULL, NULL, 'Gói Wi-Fi cao cấp dành cho khách chọn hạng truy cập này theo điều kiện của gói.', 'Premium Wi-Fi for guests who choose this access tier under the plan''s terms.'),
    ('SERVICE', 'OP-SVC-021', 'Wi-Fi theo giờ', 'Hourly Wi-Fi', NULL, NULL, NULL, NULL, 'Quyền truy cập Wi-Fi trong khoảng thời gian tính theo giờ đã đăng ký.', 'Wi-Fi access for the period registered in hourly units.'),
    ('SERVICE', 'OP-SVC-022', 'Hỗ trợ in tài liệu', 'Document printing', NULL, NULL, NULL, NULL, 'Hỗ trợ in tài liệu theo số trang từ tệp khách cung cấp.', 'Help printing guest-supplied documents, calculated by the page.'),
    ('SERVICE', 'OP-SVC-023', 'Hỗ trợ đặt nhà hàng', 'Restaurant reservation assistance', NULL, NULL, NULL, NULL, 'Nhân viên hỗ trợ gửi yêu cầu đặt bàn và xác nhận tình trạng chỗ với nhà hàng.', 'Help submitting a table reservation request and checking availability with the restaurant.'),
    ('SERVICE', 'OP-SVC-024', 'Hỗ trợ dịp kỷ niệm', 'Celebration arrangement', NULL, NULL, NULL, NULL, 'Hỗ trợ trao đổi nhu cầu tổ chức một dịp kỷ niệm và xác nhận các lựa chọn có thể bố trí trên tàu.', 'Help discussing a celebration and confirming arrangements that can be made onboard.'),
    ('SERVICE', 'OP-SVC-025', 'Giữ hành lý tạm thời', 'Temporary luggage storage', NULL, NULL, NULL, NULL, 'Nhận giữ hành lý trong thời gian ngắn theo quy trình bàn giao của bộ phận phụ trách.', 'Short-term luggage storage using the relevant team''s handover procedure.'),
    ('SERVICE', 'OP-SVC-026', 'Hỗ trợ liên hệ bờ', 'Shore contact assistance', NULL, NULL, NULL, NULL, 'Hỗ trợ khách tìm kênh liên hệ phù hợp tại bờ khi hành trình có hoạt động liên quan.', 'Help finding an appropriate shore contact when needed during the cruise.'),
    ('SERVICE', 'OP-SVC-027', 'Góc trò chơi trẻ em có giám sát', 'Supervised kids play', NULL, NULL, NULL, NULL, 'Khu vực trò chơi dành cho trẻ với nhân viên giám sát theo điều kiện tham gia của từng buổi.', 'A children''s play area with staff supervision, subject to each session''s participation requirements.'),
    ('SERVICE', 'OP-SVC-028', 'Workshop gia đình', 'Family workshop', NULL, NULL, NULL, NULL, 'Buổi thực hành dành cho gia đình, trong đó các thành viên cùng làm một hoạt động theo hướng dẫn.', 'A guided hands-on workshop where family members take part in an activity together.'),
    ('SERVICE', 'OP-SVC-029', 'Bộ trò chơi gia đình', 'Family game kit', NULL, NULL, NULL, NULL, 'Bộ trò chơi để các thành viên gia đình cùng chơi, sử dụng theo hướng dẫn kèm theo.', 'A kit of games for family members to play together using the included instructions.'),
    ('SERVICE', 'OP-SVC-030', 'Chụp ảnh gia đình', 'Family photography', NULL, NULL, NULL, NULL, 'Buổi chụp ảnh chung cho gia đình, với thời gian và địa điểm được xác nhận khi đặt.', 'A group photography session for families, with time and venue confirmed at booking.'),
    ('SERVICE', 'OP-SVC-031', 'Ảnh kỹ thuật số', 'Digital photo', NULL, NULL, NULL, NULL, 'Bản ảnh lưu niệm ở định dạng kỹ thuật số để khách lưu giữ và xem trên thiết bị cá nhân.', 'A keepsake photograph in digital format for guests to keep and view on personal devices.'),
    ('SERVICE', 'OP-SVC-032', 'Album ảnh hành trình', 'Voyage photo album', NULL, NULL, NULL, NULL, 'Album tập hợp các ảnh được chọn trong chuyến thành một bộ ảnh lưu niệm.', 'An album assembling selected photographs from the cruise into a keepsake collection.'),
    ('SERVICE', 'OP-SVC-033', 'Quà lưu niệm', 'Souvenir retail', NULL, NULL, NULL, NULL, 'Các mặt hàng lưu niệm để khách chọn mua theo danh mục và tình trạng tồn tại quầy.', 'Souvenirs available for guests to purchase according to the counter''s current stock.'),
    ('SERVICE', 'OP-SVC-034', 'Bộ đồ dùng du lịch', 'Travel essentials kit', NULL, NULL, NULL, NULL, 'Bộ vật dụng thiết yếu để khách chuẩn bị cho sinh hoạt và di chuyển trong chuyến.', 'A kit of essentials for daily needs and travel during the cruise.'),
    ('SERVICE', 'OP-SVC-035', 'Phụ kiện đi biển', 'Beach accessories', NULL, NULL, NULL, NULL, 'Phụ kiện dành cho các hoạt động ở bãi biển, với mặt hàng cụ thể theo danh mục đang có.', 'Accessories for beach activities, with specific items depending on current stock.'),
    ('SERVICE', 'OP-SVC-036', 'Đồ dùng cá nhân', 'Personal care retail', NULL, NULL, NULL, NULL, 'Các mặt hàng chăm sóc cá nhân phục vụ nhu cầu sinh hoạt trong hành trình.', 'Personal care items for everyday needs during the voyage.'),
    ('SERVICE', 'OP-SVC-037', 'Thuê trò chơi bàn', 'Board game rental', NULL, NULL, NULL, NULL, 'Thuê trò chơi bàn theo lượt để khách chơi tại khu vực được bố trí trên tàu.', 'Board games available to rent by session for play in the designated onboard area.'),
    ('SERVICE', 'OP-SVC-038', 'Thuê phòng karaoke', 'Karaoke room rental', NULL, NULL, NULL, NULL, 'Đặt phòng karaoke theo khung giờ để nhóm khách hát và giải trí trên tàu.', 'An onboard karaoke room reserved for a time slot for group singing and entertainment.'),
    ('SERVICE', 'OP-SVC-039', 'Workshop pha mocktail', 'Mocktail workshop', NULL, NULL, NULL, NULL, 'Buổi thực hành phối hợp nguyên liệu để pha một đồ uống không cồn theo hướng dẫn.', 'A guided workshop for combining ingredients to make a non-alcoholic mixed drink.'),
    ('SERVICE', 'OP-SVC-040', 'Workshop cà phê Việt', 'Vietnamese coffee workshop', NULL, NULL, NULL, NULL, 'Buổi thực hành pha cà phê theo cách Việt Nam, với phần hướng dẫn về cách chuẩn bị và chiết xuất.', 'A hands-on Vietnamese coffee workshop covering preparation and extraction.');

WITH old_activity_copy AS (
    SELECT c.*,
           c.en_name || ' | Thời lượng đề xuất: ' || c.seed_minutes || ' phút; chưa duyệt.' AS draft_copy,
           c.en_name || ' | Thời lượng đề xuất: ' || c.seed_minutes
               || ' phút; Mô phỏng được phê duyệt cho môi trường đồ án.'
               || E'\n\n' || 'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; lịch cụ thể được tạo theo chuyến.' AS generated_copy
    FROM casms_catalog_copy c
    WHERE c.entity_kind='ACTIVITY'
), scoped_activity AS (
    SELECT a.onboard_activity_id,c.vi_description
    FROM public."OnboardActivity" a
    LEFT JOIN public."OnboardActivity" source ON source.onboard_activity_id=a.source_activity_id
    JOIN old_activity_copy c ON
        (c.entity_code=CASE WHEN a.catalog_entry THEN a.activity_code ELSE source.activity_code END
         OR (NOT a.catalog_entry AND a.source_activity_id IS NULL
             AND (a.activity_name IN (c.vi_name,c.en_name)
                  OR (a.activity_code='AC-0006' AND c.entity_code='MD-ACT-009'))
             AND a.description=c.generated_copy))
    WHERE a.description IN (c.draft_copy,c.generated_copy)
       OR (c.entity_code LIKE 'MD-ACT-%'
           AND a.description IN (
               'Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',
               'Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.'
               || E'\n\n' || 'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; lịch cụ thể được tạo theo chuyến.'))
)
UPDATE public."OnboardActivity" a SET description=c.vi_description
FROM scoped_activity c
WHERE a.onboard_activity_id=c.onboard_activity_id AND a.description IS DISTINCT FROM c.vi_description;

WITH old_service_copy AS (
    SELECT c.*,
           c.en_name
               || CASE WHEN c.entity_code LIKE 'MD-SVC-%' THEN ' | Giá và năng lực đề xuất nội bộ; '
                       ELSE ' | Giá đề xuất; ' END AS seed_prefix
    FROM casms_catalog_copy c
    WHERE c.entity_kind='SERVICE'
), scoped_service AS (
    SELECT s.service_id,c.vi_description
           || CASE WHEN s.description=c.seed_prefix || 'chưa duyệt mở bán.'
                   THEN ' Điều kiện mở bán cần được xác nhận.'
                   WHEN s.description LIKE '%[SIMULATION_ONLY] Giá và điều kiện mô phỏng cho đồ án CASMS; không phải báo giá thương mại.'
                   THEN E'\n\n' || 'Không phải báo giá thương mại.'
                   ELSE '' END AS description
    FROM public."Service" s JOIN old_service_copy c ON c.entity_code=s.service_code
    WHERE s.description IN (
        c.seed_prefix || 'chưa duyệt mở bán.',
        c.seed_prefix || 'Mô phỏng được phê duyệt cho môi trường đồ án.'
            || E'\n\n' || '[SIMULATION_ONLY] Giá và điều kiện mô phỏng cho đồ án CASMS; không phải báo giá thương mại.',
        'Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',
        'Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.'
            || E'\n\n' || '[SIMULATION_ONLY] Giá và điều kiện mô phỏng cho đồ án CASMS; không phải báo giá thương mại.')
)
UPDATE public."Service" s SET description=c.description
FROM scoped_service c
WHERE s.service_id=c.service_id AND s.description IS DISTINCT FROM c.description;

WITH localized AS (
    SELECT c.*,l.locale,
           CASE WHEN l.locale='vi' THEN vi_name ELSE en_name END AS display_name,
           CASE WHEN l.locale='vi' THEN vi_description ELSE en_description END AS description
    FROM casms_catalog_copy c CROSS JOIN (VALUES ('vi'),('en')) l(locale)
    WHERE (c.entity_kind='ACTIVITY' AND EXISTS (
        SELECT 1 FROM public."OnboardActivity" a WHERE a.activity_code=c.entity_code AND a.catalog_entry))
       OR (c.entity_kind='SERVICE' AND EXISTS (
        SELECT 1 FROM public."Service" s WHERE s.service_code=c.entity_code))
), supported_copy AS (
    SELECT c.*,
           CASE WHEN c.entity_kind='ACTIVITY' AND c.locale='vi' THEN format(
               '%s là hoạt động trên tàu; thời lượng đề xuất %s phút, sức chứa tối đa %s khách và cần %s nhân sự mỗi phiên. Hành khách đăng ký theo phiên cụ thể của chuyến; thời gian và địa điểm theo lịch chuyến đã mở. Phí (nếu có) áp dụng theo giá danh mục bằng %s.',
               t.display_name,c.seed_minutes,c.seed_capacity,c.seed_staff,'VND')
               WHEN c.entity_kind='ACTIVITY' THEN format(
               '%s is an onboard activity with a suggested duration of %s minutes, a maximum capacity of %s guests and %s required staff per session. Passengers register for a scheduled cruise occurrence; its published time and venue apply. Any fee follows the current catalog price in %s.',
               t.display_name,c.seed_minutes,c.seed_capacity,c.seed_staff,'VND')
           END AS rendered_seed,
           t.description AS existing_description,
           CASE WHEN c.entity_kind='SERVICE' AND c.locale='vi' THEN
               'Dữ liệu mô phỏng cho đồ án CASMS; không phải chào bán thương mại.'
                WHEN c.entity_kind='SERVICE' THEN 'Simulation data for the CASMS academic environment; not a commercial offer.'
                WHEN c.locale='vi' THEN 'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; thời gian được lập theo từng chuyến.'
                ELSE 'Simulated activity catalog for CASMS; schedules are created per cruise.' END AS synthetic_copy
    FROM localized c LEFT JOIN public."CatalogTranslation" t USING (entity_kind,entity_code,locale)
)
INSERT INTO public."CatalogTranslation" AS t (entity_kind,entity_code,locale,display_name,description)
SELECT c.entity_kind,c.entity_code,c.locale,c.display_name,c.description
       || CASE WHEN c.entity_kind='SERVICE' AND c.existing_description=c.synthetic_copy
               THEN E'\n\n' || CASE WHEN c.locale='vi' THEN 'Không phải chào bán thương mại.' ELSE 'Not a commercial offer.' END
               ELSE '' END
FROM supported_copy c
WHERE c.existing_description IS NULL OR c.existing_description='' OR c.existing_description=c.synthetic_copy
   OR (c.entity_kind='ACTIVITY' AND c.existing_description=c.rendered_seed)
ON CONFLICT (entity_kind,entity_code,locale) DO UPDATE
SET description=EXCLUDED.description
WHERE t.description IS DISTINCT FROM EXCLUDED.description;


-- Products use a single description field. CatalogTranslation does not support this entity kind.
WITH product_copy(product_code,english_seed,seed_unit,description) AS (VALUES
    ('OP-PROD-001', 'Water 500ml', 'ITEM', 'Chai nước suối dung tích 500 ml, thuận tiện mang theo khi di chuyển.'),
    ('OP-PROD-002', 'Water 1.5L', 'ITEM', 'Chai nước suối dung tích 1,5 lít để dùng trong cabin hoặc trong ngày.'),
    ('OP-PROD-003', 'Sparkling water 330ml', 'ITEM', 'Nước khoáng có ga dung tích 330 ml.'),
    ('OP-PROD-004', 'Coconut water 330ml', 'ITEM', 'Nước dừa đóng gói dung tích 330 ml.'),
    ('OP-PROD-005', 'Orange juice 250ml', 'ITEM', 'Nước cam đóng gói dung tích 250 ml.'),
    ('OP-PROD-006', 'Apple juice 250ml', 'ITEM', 'Nước táo đóng gói dung tích 250 ml.'),
    ('OP-PROD-007', 'Green tea 450ml', 'ITEM', 'Trà xanh đóng chai dung tích 450 ml.'),
    ('OP-PROD-008', 'Peach tea 330ml', 'ITEM', 'Trà vị đào đóng gói dung tích 330 ml.'),
    ('OP-PROD-009', 'Lemon drink 330ml', 'ITEM', 'Đồ uống vị chanh dung tích 330 ml.'),
    ('OP-PROD-010', 'Milk 180ml', 'ITEM', 'Sữa tươi đóng hộp dung tích 180 ml.'),
    ('OP-PROD-011', 'Espresso', 'ITEM', 'Cà phê chiết xuất đậm, phục vụ theo một tách espresso.'),
    ('OP-PROD-012', 'Americano', 'ITEM', 'Espresso pha cùng nước để có hương vị cà phê nhẹ hơn.'),
    ('OP-PROD-013', 'Cappuccino', 'ITEM', 'Cà phê espresso kết hợp sữa nóng và lớp bọt sữa.'),
    ('OP-PROD-014', 'Latte', 'ITEM', 'Cà phê espresso pha với sữa, có lớp bọt mỏng.'),
    ('OP-PROD-015', 'Vietnamese milk coffee', 'ITEM', 'Cà phê với nhiều sữa theo cách uống bạc xỉu của Việt Nam.'),
    ('OP-PROD-016', 'Vietnamese iced coffee', 'ITEM', 'Cà phê Việt Nam pha với sữa đặc và phục vụ cùng đá.'),
    ('OP-PROD-017', 'Cold brew', 'ITEM', 'Cà phê được ngâm chiết xuất bằng nước lạnh.'),
    ('OP-PROD-018', 'Lotus tea', 'ITEM', 'Trà ướp hương sen dùng như đồ uống nóng.'),
    ('OP-PROD-019', 'Ginger tea', 'ITEM', 'Trà hương gừng, có vị cay ấm đặc trưng.'),
    ('OP-PROD-020', 'Hot chocolate', 'ITEM', 'Đồ uống sô-cô-la phục vụ nóng.'),
    ('OP-PROD-021', 'Cashews 50g', 'ITEM', 'Gói hạt điều 50 g dùng làm món ăn nhẹ.'),
    ('OP-PROD-022', 'Almonds 50g', 'ITEM', 'Gói hạnh nhân 50 g để dùng giữa các bữa.'),
    ('OP-PROD-023', 'Dried mango 60g', 'ITEM', 'Phần xoài sấy 60 g mang theo khi di chuyển.'),
    ('OP-PROD-024', 'Dried banana 60g', 'ITEM', 'Chuối sấy đóng phần 60 g dùng làm món ăn nhẹ.'),
    ('OP-PROD-025', 'Butter cookies 80g', 'ITEM', 'Bánh quy vị bơ đóng gói 80 g.'),
    ('OP-PROD-026', 'Rice crackers 60g', 'ITEM', 'Bánh gạo đóng gói 60 g dùng cho bữa phụ.'),
    ('OP-PROD-027', 'Potato chips 60g', 'ITEM', 'Khoai tây cắt lát đóng phần 60 g.'),
    ('OP-PROD-028', 'Dark chocolate 40g', 'ITEM', 'Thanh sô-cô-la đen khối lượng 40 g.'),
    ('OP-PROD-029', 'Granola bar 30g', 'ITEM', 'Thanh ngũ cốc 30 g dùng giữa các hoạt động.'),
    ('OP-PROD-030', 'Cut fruit cup', 'ITEM', 'Một phần trái cây đã cắt, đựng trong cốc.'),
    ('OP-PROD-031', 'Butter croissant', 'ITEM', 'Bánh sừng bò nhiều lớp có vị bơ.'),
    ('OP-PROD-032', 'Chocolate pastry', 'ITEM', 'Bánh nướng vị sô-cô-la dùng cho bữa nhẹ.'),
    ('OP-PROD-033', 'Blueberry muffin', 'ITEM', 'Bánh muffin vị việt quất, phục vụ theo chiếc.'),
    ('OP-PROD-034', 'Banana muffin', 'ITEM', 'Bánh muffin vị chuối, dùng cho bữa phụ.'),
    ('OP-PROD-035', 'Chicken sandwich', 'ITEM', 'Bánh mì kẹp nhân gà, phục vụ theo phần.'),
    ('OP-PROD-036', 'Vegetable sandwich', 'ITEM', 'Bánh mì kẹp nhân rau củ, phục vụ theo phần.'),
    ('OP-PROD-037', 'Sponge cake', 'ITEM', 'Bánh bông lan mềm dùng cùng trà hoặc cà phê.'),
    ('OP-PROD-038', 'Egg tart', 'ITEM', 'Bánh tart với phần nhân trứng.'),
    ('OP-PROD-039', 'Fruit tart', 'ITEM', 'Bánh tart dùng với trái cây.'),
    ('OP-PROD-040', 'Cinnamon roll', 'ITEM', 'Bánh nướng cuộn có hương quế.'),
    ('MD-PROD-001', 'Voyage notebook', 'ITEM', 'Sổ tay để ghi chép lịch trình, điểm đến và những kỷ niệm trong chuyến đi.'),
    ('OP-PROD-042', 'Ha Long magnet', 'ITEM', 'Nam châm lưu niệm mang chủ đề Hạ Long.'),
    ('OP-PROD-043', 'Hoi An magnet', 'ITEM', 'Nam châm lưu niệm mang chủ đề Hội An.'),
    ('OP-PROD-044', 'Sea postcard', 'ITEM', 'Bưu thiếp chủ đề biển để viết lời nhắn hoặc lưu niệm.'),
    ('OP-PROD-045', 'Anchor keyring', 'ITEM', 'Móc khóa trang trí hình mỏ neo.'),
    ('OP-PROD-046', 'Mini ship model', 'ITEM', 'Mô hình tàu cỡ nhỏ để trưng bày hoặc làm quà lưu niệm.'),
    ('OP-PROD-047', 'Travel tote', 'ITEM', 'Túi vải dùng để đựng đồ khi di chuyển.'),
    ('OP-PROD-048', 'Souvenir bottle', 'ITEM', 'Bình đựng nước làm quà lưu niệm của hành trình.'),
    ('OP-PROD-049', 'Cruise pin', 'ITEM', 'Huy hiệu chủ đề du thuyền để gắn lên áo hoặc túi.'),
    ('OP-PROD-050', 'Souvenir frame', 'ITEM', 'Khung dùng để trưng bày ảnh lưu niệm.'),
    ('OP-PROD-051', 'Waterproof phone pouch', 'ITEM', 'Túi bảo vệ điện thoại khi ở gần nước, sử dụng theo hướng dẫn của sản phẩm.'),
    ('OP-PROD-052', 'Luggage tag', 'ITEM', 'Thẻ gắn ngoài để giúp nhận diện hành lý.'),
    ('OP-PROD-053', 'Luggage lock', 'ITEM', 'Khóa dùng để giữ kín khóa kéo hoặc ngăn phù hợp của vali.'),
    ('OP-PROD-054', 'Travel neck pillow', 'ITEM', 'Gối đỡ cổ khi ngồi nghỉ hoặc di chuyển.'),
    ('OP-PROD-055', 'Sleep mask', 'ITEM', 'Bịt mắt giúp giảm ánh sáng khi nghỉ ngơi.'),
    ('OP-PROD-056', 'Earplugs', 'ITEM', 'Nút tai dùng khi cần giảm tiếng ồn xung quanh.'),
    ('OP-PROD-057', 'Passport holder', 'ITEM', 'Bao đựng hộ chiếu để cất giấy tờ khi di chuyển.'),
    ('OP-PROD-058', 'Toiletry bag', 'ITEM', 'Túi gom các vật dụng vệ sinh và mỹ phẩm cá nhân.'),
    ('OP-PROD-059', 'Packable raincoat', 'ITEM', 'Áo mưa có thể gấp gọn để mang theo khi xuống bờ.'),
    ('OP-PROD-060', 'Compact umbrella', 'ITEM', 'Ô xếp gọn dùng khi di chuyển ngoài trời.'),
    ('OP-PROD-061', 'Sun hat', 'ITEM', 'Nón có vành rộng để che nắng cho vùng mặt.'),
    ('OP-PROD-062', 'Cap', 'ITEM', 'Nón có lưỡi trai dùng cho các hoạt động ngoài trời.'),
    ('OP-PROD-063', 'Sunglasses', 'ITEM', 'Kính râm dùng khi ở nơi có ánh sáng mạnh.'),
    ('OP-PROD-064', 'Beach towel', 'ITEM', 'Khăn dùng khi đi bãi biển hoặc khu vực bơi.'),
    ('OP-PROD-065', 'Beach sandals', 'ITEM', 'Dép phù hợp để mang khi đi biển.'),
    ('OP-PROD-066', 'Beach bag', 'ITEM', 'Túi dùng để mang khăn và vật dụng khi đi biển.'),
    ('OP-PROD-067', 'Dry bag 5L', 'ITEM', 'Túi khô dung tích 5 lít để đựng đồ nhỏ khi hoạt động gần nước.'),
    ('OP-PROD-068', 'Dry bag 10L', 'ITEM', 'Túi khô dung tích 10 lít để mang thêm vật dụng khi ra ngoài.'),
    ('OP-PROD-069', 'Swim goggles', 'ITEM', 'Kính bơi dùng để che mắt khi bơi.'),
    ('OP-PROD-070', 'Swim cap', 'ITEM', 'Mũ dùng để giữ tóc gọn khi bơi.'),
    ('OP-PROD-071', 'Travel toothbrush', 'ITEM', 'Bàn chải đánh răng thuận tiện mang theo trong chuyến đi.'),
    ('OP-PROD-072', 'Toothpaste 30g', 'ITEM', 'Tuýp kem đánh răng khối lượng 30 g.'),
    ('OP-PROD-073', 'Shampoo 50ml', 'ITEM', 'Dầu gội dung tích 50 ml để dùng trong chuyến.'),
    ('OP-PROD-074', 'Body wash 50ml', 'ITEM', 'Sữa tắm dung tích 50 ml để mang theo khi đi xa.'),
    ('OP-PROD-075', 'Hand cream 30ml', 'ITEM', 'Kem chăm sóc da tay dung tích 30 ml.'),
    ('OP-PROD-076', 'Lip balm', 'ITEM', 'Son dưỡng dùng cho môi khô.'),
    ('OP-PROD-077', 'Sunscreen 50ml', 'ITEM', 'Kem chống nắng dung tích 50 ml, dùng theo hướng dẫn trên bao bì.'),
    ('OP-PROD-078', 'Pocket tissues', 'ITEM', 'Khăn giấy đóng gói nhỏ để mang theo.'),
    ('OP-PROD-079', 'Wet wipes 10 pack', 'ITEM', 'Gói 10 khăn ướt dùng để lau tay hoặc bề mặt phù hợp.'),
    ('OP-PROD-080', 'Folding comb', 'ITEM', 'Lược có thể gập lại để cất trong túi.'),
    ('OP-PROD-081', 'Colored pencils 12 pack', 'ITEM', 'Bộ 12 bút chì màu dùng để tô và vẽ.'),
    ('OP-PROD-082', 'Ocean coloring book', 'ITEM', 'Sách tô màu với tranh chủ đề biển.'),
    ('OP-PROD-083', '100-piece puzzle', 'ITEM', 'Bộ ghép tranh gồm 100 mảnh.'),
    ('OP-PROD-084', 'Color card game', 'ITEM', 'Bộ bài màu để chơi theo lượt với bạn bè hoặc gia đình.'),
    ('OP-PROD-085', 'Ludo set', 'ITEM', 'Bộ cờ cá ngựa để chơi cùng nhóm.'),
    ('OP-PROD-086', 'Domino set', 'ITEM', 'Bộ quân domino dùng trong các trò xếp hoặc nối quân.'),
    ('OP-PROD-087', 'Origami paper', 'ITEM', 'Tập giấy dùng để gấp các mẫu origami.'),
    ('OP-PROD-088', 'A5 sketchbook', 'ITEM', 'Sổ khổ A5 dùng để vẽ phác họa.'),
    ('OP-PROD-089', 'Ocean sticker set', 'ITEM', 'Bộ hình dán chủ đề biển để trang trí sổ hoặc đồ cá nhân.'),
    ('OP-PROD-090', 'Dolphin plush', 'ITEM', 'Thú nhồi bông hình cá heo dùng làm quà.'),
    ('OP-PROD-091', 'Photo print 10x15', 'ITEM', 'Bản in ảnh kích thước 10 × 15 cm.'),
    ('OP-PROD-092', 'Photo print 13x18', 'ITEM', 'Bản in ảnh kích thước 13 × 18 cm.'),
    ('OP-PROD-093', 'Photo print 20x30', 'ITEM', 'Bản in ảnh kích thước 20 × 30 cm.'),
    ('OP-PROD-094', 'Photo frame 10x15', 'ITEM', 'Khung dùng cho ảnh kích thước 10 × 15 cm.'),
    ('OP-PROD-095', 'Photo frame 13x18', 'ITEM', 'Khung dùng cho ảnh kích thước 13 × 18 cm.'),
    ('OP-PROD-096', '20-photo album', 'ITEM', 'Album để lưu giữ tối đa 20 ảnh.'),
    ('OP-PROD-097', '40-photo album', 'ITEM', 'Album để lưu giữ tối đa 40 ảnh.'),
    ('OP-PROD-098', 'Single digital photo', 'ITEM', 'Một ảnh được cung cấp dưới dạng tệp kỹ thuật số.'),
    ('OP-PROD-099', '5 digital photos', 'ITEM', 'Bộ 5 ảnh được cung cấp dưới dạng tệp kỹ thuật số.'),
    ('OP-PROD-100', '10 digital photos', 'ITEM', 'Bộ 10 ảnh được cung cấp dưới dạng tệp kỹ thuật số.'),
    ('OP-PROD-101', 'Hydrating face mask', 'ITEM', 'Mặt nạ dùng trong bước dưỡng ẩm da mặt.'),
    ('OP-PROD-102', 'Massage oil 30ml', 'ITEM', 'Dầu dùng khi massage, dung tích 30 ml.'),
    ('OP-PROD-103', 'Bath salt 100g', 'ITEM', 'Muối tắm đóng gói 100 g.'),
    ('OP-PROD-104', 'Bath sponge', 'ITEM', 'Bọt biển dùng khi tắm.'),
    ('OP-PROD-105', 'Spa headband', 'ITEM', 'Băng đô giúp giữ tóc gọn khi chăm sóc da mặt.'),
    ('OP-PROD-106', 'Cotton face towel', 'ITEM', 'Khăn mặt bằng cotton để lau mặt sau khi vệ sinh.'),
    ('OP-PROD-107', 'Massage ball', 'ITEM', 'Bóng dùng để tự massage theo hướng dẫn sử dụng.'),
    ('OP-PROD-108', 'Light resistance band', 'ITEM', 'Dây tập có lực cản nhẹ cho các bài vận động.'),
    ('OP-PROD-109', 'Medium resistance band', 'ITEM', 'Dây tập có lực cản vừa cho các bài vận động.'),
    ('OP-PROD-110', 'Sports shaker bottle', 'ITEM', 'Bình lắc dùng để pha và mang theo đồ uống khi tập.'),
    ('OP-PROD-111', 'USB-C cable 1m', 'ITEM', 'Cáp kết nối USB-C dài 1 m, dùng với thiết bị tương thích.'),
    ('OP-PROD-112', 'USB-A to C cable', 'ITEM', 'Cáp nối cổng USB-A với thiết bị dùng USB-C.'),
    ('OP-PROD-113', 'USB-C charger 20W', 'ITEM', 'Bộ sạc cổng USB-C có công suất danh định 20 W.'),
    ('OP-PROD-114', 'Travel plug adapter', 'ITEM', 'Đầu chuyển phích cắm dùng khi du lịch, kiểm tra chuẩn tương thích trước khi sử dụng.'),
    ('OP-PROD-115', 'Cable organizer', 'ITEM', 'Túi để gom cáp và phụ kiện sạc khi di chuyển.'),
    ('OP-PROD-116', 'Phone stand', 'ITEM', 'Giá đỡ để đặt điện thoại khi xem nội dung.'),
    ('OP-PROD-117', 'Phone lanyard', 'ITEM', 'Dây để đeo điện thoại với phụ kiện gắn phù hợp.'),
    ('OP-PROD-118', 'Glasses pouch', 'ITEM', 'Túi dùng để cất kính khi không sử dụng.'),
    ('OP-PROD-119', 'Card pouch', 'ITEM', 'Túi nhỏ để đựng và sắp xếp thẻ.'),
    ('OP-PROD-120', 'Travel pen', 'ITEM', 'Bút bi dùng để ghi chép khi đi xa.')
)
UPDATE public."Product" p SET description=c.description
FROM product_copy c
WHERE p.product_code=c.product_code
  AND (p.description=c.english_seed || ' | Đơn vị: ' || c.seed_unit || '; giá đề xuất, chưa mở bán.'
    OR (p.product_code='MD-PROD-001' AND p.description IN (
        'Voyage notebook | Giá đề xuất nội bộ; chưa mở bán.',
        'Đề xuất danh mục bán lẻ; chưa có giá được duyệt.')));

-- Clean only seeded display copy. Preserve source classifications, operational fields,
-- approval/availability gates and purchased snapshots.
WITH activity_targets AS (
    SELECT a.onboard_activity_id, a.description
    FROM public."OnboardActivity" a
    LEFT JOIN public."OnboardActivity" source ON source.onboard_activity_id=a.source_activity_id
    WHERE a.catalog_entry OR source.catalog_entry
       OR (a.activity_code='AC-0006'
           AND a.description='Morning exercise | Thời lượng đề xuất: 45 phút; Mô phỏng được phê duyệt cho môi trường đồ án.'
               || E'\n\n' || 'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; lịch cụ thể được tạo theo chuyến.')
), cleaned_activity AS (
    SELECT onboard_activity_id,
           NULLIF(btrim(replace(replace(replace(description,
               'Morning exercise | Thời lượng đề xuất: 45 phút; Mô phỏng được phê duyệt cho môi trường đồ án.',
               'Thể dục buổi sáng. Thời lượng đề xuất: 45 phút.'),
               '; Mô phỏng được phê duyệt cho môi trường đồ án.', '.'),
               'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; lịch cụ thể được tạo theo chuyến.', ''),
               E' \n\r\t'), '') AS description
    FROM activity_targets
    WHERE strpos(description, 'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; lịch cụ thể được tạo theo chuyến.') > 0
       OR strpos(description, '; Mô phỏng được phê duyệt cho môi trường đồ án.') > 0
)
UPDATE public."OnboardActivity" a
SET description=c.description
FROM cleaned_activity c
WHERE a.onboard_activity_id=c.onboard_activity_id AND a.description IS DISTINCT FROM c.description;

WITH service_copy AS (
    SELECT s.service_id,
           replace(replace(replace(replace(s.description,
               '[SIMULATION_ONLY] Giá và điều kiện mô phỏng cho đồ án CASMS; không phải báo giá thương mại.',
               'Không phải báo giá thương mại.'),
               '[SIMULATION_ONLY] Catalog values for the CASMS academic environment; not a verified commercial offer.',
               'Not a verified commercial offer.'),
               'Mô phỏng được phê duyệt cho môi trường đồ án', 'Cần xác nhận điều kiện mở bán'),
               'Approved simulation data for the academic environment', 'Sale terms require confirmation') AS description,
           replace(s.usage_terms, ' Dữ liệu mô phỏng, không đại diện cho cam kết thương mại.',
               ' Không đại diện cho cam kết thương mại.') AS usage_terms,
           replace(replace(replace(replace(s.cancellation_terms,
               ' Điều kiện này là mô phỏng nội bộ.', ' Không phải điều khoản thương mại.'),
               'không được hoàn trong mô phỏng.', 'không được hoàn.'),
               'phụ thuộc quyền lợi mô phỏng của gói.', 'phụ thuộc quyền lợi của gói.'),
               'chính sách mô phỏng; hàng đã sử dụng', 'chính sách đổi trả; hàng đã sử dụng') AS cancellation_terms
    FROM public."Service" s
    WHERE s.service_code LIKE 'MD-SVC-%' OR s.service_code LIKE 'OP-SVC-%'
)
UPDATE public."Service" s
SET description=c.description, usage_terms=c.usage_terms, cancellation_terms=c.cancellation_terms
FROM service_copy c
WHERE s.service_id=c.service_id
  AND (s.description,s.usage_terms,s.cancellation_terms)
      IS DISTINCT FROM (c.description,c.usage_terms,c.cancellation_terms);

WITH legacy_copy(service_code, old_description, new_description) AS (VALUES
    ('SRV-BAR-01','Dịch vụ đồ uống theo món tại khu vực bar. Giá và điều kiện là dữ liệu mô phỏng nội bộ.',
                 'Dịch vụ đồ uống theo món tại khu vực bar. Mức giá và điều kiện chỉ để tham khảo.'),
    ('SRV-BF-01','Suất buffet sáng theo chương trình hải trình; đã gồm trong dịch vụ lưu trú mô phỏng, không bán riêng.',
                'Suất buffet sáng theo chương trình hải trình, đã gồm trong dịch vụ lưu trú và không bán riêng.'),
    ('SRV-DN-01','Bữa tối chọn món mô phỏng; cần xác nhận chỗ và giờ phục vụ theo chuyến.',
                'Bữa tối chọn món. Cần xác nhận chỗ và giờ phục vụ theo chuyến.'),
    ('SRV-FIT-01','Quyền sử dụng phòng tập trên tàu trong giờ mở cửa; dịch vụ mô phỏng miễn phí, không bán riêng.',
                 'Sử dụng phòng tập trên tàu miễn phí trong giờ mở cửa. Dịch vụ không bán riêng.'),
    ('SRV-LU-01','Suất buffet trưa theo chương trình hải trình; đã gồm trong dịch vụ lưu trú mô phỏng, không bán riêng.',
                'Suất buffet trưa theo chương trình hải trình, đã gồm trong dịch vụ lưu trú và không bán riêng.')
), cleaned_service AS (
    SELECT s.service_id,
           CASE WHEN s.description=c.old_description THEN c.new_description ELSE s.description END AS description,
           CASE WHEN s.service_code='SRV-BAR-01'
                  AND s.usage_terms='Đơn giá mô phỏng cho một phần đồ uống; xác nhận món, thời gian phục vụ và tổng tiền trước khi ghi nhận.'
                THEN 'Đơn giá tham khảo cho một phần đồ uống. Xác nhận món, thời gian phục vụ và tổng tiền trước khi ghi nhận.'
                ELSE s.usage_terms END AS usage_terms,
           CASE
               WHEN s.service_code='SRV-BAR-01'
                 AND s.cancellation_terms='Hủy trước khi quầy bắt đầu pha chế; món đã pha chế không được hoàn tiền trong mô phỏng.'
               THEN 'Hủy trước khi quầy bắt đầu pha chế. Món đã pha chế không được hoàn tiền.'
               WHEN s.service_code IN ('SRV-BF-01','SRV-LU-01')
                 AND s.cancellation_terms='Suất ăn đã nằm trong quyền lợi mô phỏng của hải trình; điều chỉnh theo chính sách gói, không quy đổi tiền mặt.'
               THEN 'Suất ăn đã nằm trong quyền lợi của hải trình. Việc điều chỉnh theo chính sách gói, không quy đổi tiền mặt.'
               ELSE s.cancellation_terms
           END AS cancellation_terms
    FROM public."Service" s JOIN legacy_copy c USING (service_code)
)
UPDATE public."Service" s
SET description=c.description, usage_terms=c.usage_terms, cancellation_terms=c.cancellation_terms
FROM cleaned_service c
WHERE s.service_id=c.service_id
  AND (s.description,s.usage_terms,s.cancellation_terms)
      IS DISTINCT FROM (c.description,c.usage_terms,c.cancellation_terms);

WITH cleaned_shore AS (
    SELECT e.shore_excursion_id,
           replace(replace(replace(e.notes,
               '[SIMULATION_ONLY] Giá, nhà cung cấp và cấu hình vận hành là dữ liệu mô phỏng cho đồ án CASMS; không phải báo giá hoặc hợp đồng thương mại.',
               'Không phải báo giá hoặc hợp đồng thương mại.'),
               '[SIMULATION_ONLY] Cảng đón, nhà cung cấp và giá phục vụ đồ án CASMS; không phải điều kiện thương mại.',
               'Thông tin cảng đón, nhà cung cấp và giá không phải điều kiện thương mại.'),
               'CATALOG_PROPOSAL: Giá, thời lượng, sức chứa và nhân sự theo bộ tham chiếu đồ án; điểm tập trung chờ cảng/nhà cung cấp xác nhận. Chưa duyệt điều kiện thương mại.',
               'Điểm tập trung chờ cảng hoặc nhà cung cấp xác nhận. Điều kiện thương mại chưa được duyệt.') AS notes
    FROM public."ShoreExcursion" e
    LEFT JOIN public."ShoreExcursion" source ON source.shore_excursion_id=e.source_excursion_id
    WHERE e.excursion_code LIKE 'MD-EX-%' OR source.excursion_code LIKE 'MD-EX-%'
)
UPDATE public."ShoreExcursion" e
SET notes=c.notes
FROM cleaned_shore c
WHERE e.shore_excursion_id=c.shore_excursion_id AND e.notes IS DISTINCT FROM c.notes;

WITH translated_copy AS (
    SELECT entity_kind, entity_code, locale,
           CASE entity_kind
               WHEN 'ACTIVITY' THEN NULLIF(btrim(replace(replace(description,
                   'Dữ liệu hoạt động mô phỏng cho đồ án CASMS; thời gian được lập theo từng chuyến.', ''),
                   'Simulated activity catalog for CASMS; schedules are created per cruise.', ''), E' \n\r\t'), '')
               WHEN 'SHORE_TOUR' THEN replace(replace(description,
                   'Dữ liệu tour mô phỏng được phê duyệt cho đồ án CASMS; không phải chào bán thương mại.',
                   'Không phải chào bán thương mại.'),
                   'Approved simulation data for the CASMS academic environment; not a commercial offer.',
                   'Not a commercial offer.')
               WHEN 'SERVICE' THEN replace(replace(replace(replace(description,
                   'Dữ liệu mô phỏng cho đồ án CASMS; không phải chào bán thương mại.',
                   'Không phải chào bán thương mại.'),
                   'Simulation data for the CASMS academic environment; not a commercial offer.',
                   'Not a commercial offer.'),
                   'Mô phỏng được phê duyệt cho môi trường đồ án', 'Cần xác nhận điều kiện mở bán'),
                   'Approved simulation data for the academic environment', 'Sale terms require confirmation')
           END AS description
    FROM public."CatalogTranslation"
    WHERE entity_kind='ACTIVITY'
       OR (entity_kind='SHORE_TOUR' AND entity_code LIKE 'MD-EX-%')
       OR (entity_kind='SERVICE' AND (entity_code LIKE 'MD-SVC-%' OR entity_code LIKE 'OP-SVC-%'))
)
UPDATE public."CatalogTranslation" t
SET description=c.description
FROM translated_copy c
WHERE (t.entity_kind,t.entity_code,t.locale)=(c.entity_kind,c.entity_code,c.locale)
  AND t.description IS DISTINCT FROM c.description;

WITH legacy_translations(service_code, locale, old_description, new_description) AS (VALUES
    ('SRV-BAR-01','vi','Giá mô phỏng: 180.000 VND/phần. Môi trường đồ án; không phải giá thương mại.',
                      'Mức giá tham khảo: 180.000 VND/phần. Không phải giá thương mại.'),
    ('SRV-BAR-01','en','Simulation price: VND 180,000 per drink. Academic environment; not a commercial price.',
                      'Indicative price: VND 180,000 per drink. Not a commercial price.'),
    ('SRV-BF-01','vi','Một suất theo quyền lợi hải trình mô phỏng; không bán riêng.',
                     'Một suất theo quyền lợi hải trình. Không bán riêng.'),
    ('SRV-BF-01','en','One meal under the simulated cruise entitlement; not sold separately.',
                     'One meal under the cruise entitlement. Not sold separately.'),
    ('SRV-DN-01','vi','Giá mô phỏng: 950.000 VND/suất; cần xác nhận giờ phục vụ.',
                     'Mức giá tham khảo: 950.000 VND/suất. Cần xác nhận giờ phục vụ.'),
    ('SRV-DN-01','en','Simulation price: VND 950,000 per meal; service time must be confirmed.',
                     'Indicative price: VND 950,000 per meal. Service time must be confirmed.'),
    ('SRV-FIT-01','vi','Quyền sử dụng mô phỏng miễn phí theo giờ mở cửa.',
                      'Sử dụng miễn phí trong giờ mở cửa.'),
    ('SRV-FIT-01','en','Free simulated access during operating hours.',
                      'Free access during operating hours.'),
    ('SRV-LU-01','vi','Một suất theo quyền lợi hải trình mô phỏng; không bán riêng.',
                     'Một suất theo quyền lợi hải trình. Không bán riêng.'),
    ('SRV-LU-01','en','One meal under the simulated cruise entitlement; not sold separately.',
                     'One meal under the cruise entitlement. Not sold separately.')
)
UPDATE public."CatalogTranslation" t
SET description=c.new_description
FROM legacy_translations c
WHERE t.entity_kind='SERVICE' AND t.entity_code=c.service_code AND t.locale=c.locale
  AND t.description=c.old_description;

UPDATE public."TourPackage"
SET description=replace(description, 'Gói mô phỏng tiện ích cơ bản gồm', 'Gói tiện ích cơ bản gồm')
WHERE package_code='MD-PKG-001' AND description LIKE 'Gói mô phỏng tiện ích cơ bản gồm%';

UPDATE public."CatalogTranslation"
SET description=CASE locale
    WHEN 'vi' THEN replace(description, 'Gói mô phỏng tiện ích cơ bản gồm', 'Gói tiện ích cơ bản gồm')
    WHEN 'en' THEN replace(description, 'Simulation package with breakfast buffet', 'Amenities package with breakfast buffet')
    END
WHERE entity_kind='PACKAGE' AND entity_code='MD-PKG-001'
  AND ((locale='vi' AND description LIKE 'Gói mô phỏng tiện ích cơ bản gồm%')
    OR (locale='en' AND description LIKE 'Simulation package with breakfast buffet%'));

-- Use the seeded site IDs and existing geographic names, without changing access or port status.
WITH destination_copy(destination_id,description) AS (VALUES
    ('02c4395f-f8ef-56b0-8647-dab82db88682'::uuid, 'Thắng cảnh vịnh với các đảo đá vôi, thường được khám phá từ mặt nước.'),
    ('0e182ea6-0eab-57d1-a1d4-2566b7ac9b65'::uuid, 'Hang động đá vôi trong khu vực vịnh Hạ Long. Lộ trình tham quan có các đoạn bậc thang.'),
    ('837cdb45-7aa3-5459-9886-4e858d9a3895'::uuid, 'Hòn đảo trong vịnh Hạ Long, có khu vực bãi biển và điểm ngắm vịnh.'),
    ('1ea0354d-c8aa-5d17-9c0c-7e227ad09197'::uuid, 'Điểm tham quan trên mặt nước trong vịnh Hạ Long, nơi du khách đi qua một vòm đá thấp.'),
    ('a272293b-9847-5c30-bfa3-8ae877e9e00f'::uuid, 'Bảo tàng trưng bày những chủ đề về thiên nhiên, lịch sử và đời sống của Quảng Ninh.'),
    ('0c5f22cc-b0ad-5232-a041-2ca84f5fc5a9'::uuid, 'Khu vực núi gắn với các điểm tham quan Phật giáo Yên Tử.'),
    ('90f65f01-3305-50dd-a59b-0f14a1213c73'::uuid, 'Đảo thuộc quần đảo Cát Bà, là điểm xuất phát để tìm hiểu cảnh quan biển và thiên nhiên của khu vực.'),
    ('def3b9c8-5a83-5203-8f64-08cf17b43395'::uuid, 'Vùng vịnh gần Cát Bà với cảnh quan đảo đá và vùng nước ven đảo.'),
    ('8ce74b5e-9484-56ef-bdc3-3df4308f65e6'::uuid, 'Khu vườn quốc gia trên đảo Cát Bà, dành cho các chương trình tìm hiểu sinh cảnh tự nhiên.'),
    ('91eb63f1-d275-5d94-8bc4-a3615d988668'::uuid, 'Khu vực ven biển của Hải Phòng, có các điểm tham quan và bãi biển.'),
    ('110e375c-1ddf-5d58-92eb-15911bbaad97'::uuid, 'Cụm núi đá ở Đà Nẵng với hang động, chùa và các điểm nhìn ra khu vực xung quanh.'),
    ('0b4a7361-ed58-5168-a4cf-7ce8bbf6d423'::uuid, 'Bán đảo ở Đà Nẵng có cảnh quan rừng và bờ biển, phù hợp với chương trình tham quan thiên nhiên.'),
    ('38d9d416-648f-593a-a7a0-9a07a834b569'::uuid, 'Bảo tàng tại Đà Nẵng giới thiệu các hiện vật thuộc nghệ thuật điêu khắc Chăm.'),
    ('29dd293f-ac0d-5353-8b0f-c6c7a322b28e'::uuid, 'Khu phố cổ với các dãy nhà, hội quán và không gian đi bộ ven sông.'),
    ('b260cd34-29b1-5834-8bbb-07237da43ee3'::uuid, 'Khu di tích đền tháp Chăm, tham quan theo các lối đi tại khu di tích.'),
    ('59ea08d2-40df-555c-a306-cacdb8cb1e2b'::uuid, 'Bãi biển ở Đà Nẵng dành cho chương trình tham quan và nghỉ ngơi ven biển.'),
    ('203f7940-6611-54fc-99fc-fd4d77f24595'::uuid, 'Khu cung điện lịch sử bên trong Kinh thành Huế, với các công trình và sân điện.'),
    ('9cf8cbed-9a59-5bfb-a4aa-0b537f73a14e'::uuid, 'Ngôi chùa ở Huế nằm bên sông Hương, thích hợp để tìm hiểu kiến trúc và không gian tôn giáo.'),
    ('515dfd87-0879-5752-8ff1-6fb165e4a33a'::uuid, 'Quần thể lăng của vua Minh Mạng tại Huế, có các công trình và cảnh quan được bố trí theo trục.'),
    ('46bd80fc-790e-5ff0-b740-ba17c0feffde'::uuid, 'Lăng của vua Khải Định tại Huế, được tham quan qua các sân, bậc thang và công trình lăng.'),
    ('e1efdaf8-9c02-5af9-b788-7dbb19560456'::uuid, 'Vùng vịnh ven biển gần Lăng Cô, có cảnh quan nhìn ra mặt nước và dải bờ.'),
    ('c469ecaa-9fab-5258-be6b-f02f39f81550'::uuid, 'Cụm tháp Chăm tại Nha Trang, giới thiệu kiến trúc và sinh hoạt tín ngưỡng tại di tích.'),
    ('660bd031-19f3-524c-a0c6-bdd2ab6e3424'::uuid, 'Điểm trưng bày ở Nha Trang dành cho người muốn tìm hiểu sinh vật và môi trường biển.'),
    ('ff82c4a6-ed69-5c58-90ee-f40d9d5f44e1'::uuid, 'Khu vực các khối đá ven biển tại Nha Trang, có điểm nhìn ra vịnh.'),
    ('45c0c918-bbcd-5a9d-b3c0-7be16c6005ed'::uuid, 'Ngôi chùa tại Nha Trang, nơi khách tham quan các công trình và không gian thờ tự.'),
    ('241b85b6-6d2f-59e1-9418-30ef0d8be880'::uuid, 'Đảo ven Nha Trang, được tham chiếu cho những chương trình tìm hiểu môi trường biển.'),
    ('30c4e8f2-8b98-5699-8701-c84a1372426c'::uuid, 'Di tích tại Thành phố Hồ Chí Minh với các không gian gắn với lịch sử của tòa nhà và thành phố.'),
    ('a9bb2a18-364a-515e-b1b3-2b3d1fa9dae9'::uuid, 'Bưu điện lịch sử ở trung tâm Thành phố Hồ Chí Minh, được tham quan cùng các điểm kiến trúc lân cận.'),
    ('acb36ad1-5ec5-54d9-a840-e41a31a68071'::uuid, 'Bảo tàng tại Thành phố Hồ Chí Minh trưng bày hiện vật và tư liệu về chiến tranh.'),
    ('d512d84f-78ae-51ff-a37e-47ad36f9dcc2'::uuid, 'Khu chợ ở trung tâm Thành phố Hồ Chí Minh, phù hợp cho chương trình tìm hiểu buôn bán và ẩm thực địa phương.'),
    ('5377f760-4d8c-5db2-ac14-79ded0263ca5'::uuid, 'Khu di tích đường hầm tại Củ Chi, nơi khách tìm hiểu lịch sử và điều kiện sinh hoạt dưới lòng đất.'),
    ('19368e41-988c-5890-9378-06dc69dba002'::uuid, 'Bãi biển Vũng Tàu hướng ra biển, thích hợp cho hoạt động ngắm cảnh và nghỉ ven bờ.'),
    ('8d4ee116-3773-5cf6-855e-07b01130dc53'::uuid, 'Biệt thự lịch sử tại Vũng Tàu, được tham quan cùng cảnh quan xung quanh.'),
    ('831154c1-3205-5a09-8f7d-4d3736750d6b'::uuid, 'Điểm tham quan ngọn hải đăng ở Vũng Tàu, với cảnh quan nhìn về thành phố và bờ biển.'),
    ('30c4e8f2-8b98-5699-8701-c84a1372426c'::uuid, 'Điểm tham quan lịch sử ở Thành phố Hồ Chí Minh được bố trí trong hành trình tiếp cận từ cảng liên kết.'),
    ('86472a94-c48e-556b-abe5-67de3693940c'::uuid, 'Điểm tham quan ven biển ở Phú Quốc, gắn với không gian tín ngưỡng tại Dinh Cậu.'),
    ('3c27eeab-6f7f-56de-887a-6f333a2fe79c'::uuid, 'Bãi biển Phú Quốc dành cho các chương trình tham quan và nghỉ ngơi ven bờ.'),
    ('373f7583-e978-5702-87fd-a5ab223dffc4'::uuid, 'Khu di tích ở Phú Quốc dành cho chương trình tìm hiểu lịch sử nhà tù trên đảo.'),
    ('c403a011-5078-5a7b-9ee3-9b7c9a6b9df9'::uuid, 'Khu vườn quốc gia trên đảo Phú Quốc, tham chiếu cho chương trình tìm hiểu rừng và môi trường tự nhiên.'),
    ('e3b9f902-c579-5162-b2d8-6b1c26f577ee'::uuid, 'Hòn đảo ở khu vực Phú Quốc, được đưa vào các tuyến tham quan vùng biển phía nam.'),
    ('50bfc143-6713-5745-b6d8-996802e3d1a6'::uuid, 'Khu vườn ở Singapore với các không gian trưng bày và tham quan thực vật.'),
    ('a02007c9-266b-55db-a501-6d61726e42ed'::uuid, 'Vườn thực vật ở Singapore, có các lối đi tham quan qua những khu trồng cây khác nhau.'),
    ('d5b18ca3-a905-5609-8ddd-0ba8096a1f59'::uuid, 'Không gian triển lãm nghệ thuật tại Singapore, phù hợp với chương trình tham quan văn hóa.'),
    ('dab35295-faff-5227-8971-206c650d3c56'::uuid, 'Đảo Sentosa ở Singapore, là khu vực có các điểm vui chơi và tham quan ven biển.'),
    ('7fe43210-3c0f-5579-81d2-ef292eb72cfa'::uuid, 'Quần thể cung điện ở Bangkok, nơi khách tìm hiểu các sân, công trình và kiến trúc cung đình.'),
    ('ddaa0a65-865f-5ab2-89ff-c13ecb640780'::uuid, 'Quần thể chùa tại Bangkok, tham quan theo quy định của khu tôn giáo.'),
    ('82252c44-6487-5177-9c81-e886b4766e06'::uuid, 'Điểm tham quan công trình gỗ tại Pattaya, dành cho chương trình tìm hiểu kiến trúc và chạm khắc.'),
    ('1735a85e-74e5-5834-91fa-c4e729314510'::uuid, 'Khu phố cũ của Phuket với các tuyến đường để tìm hiểu kiến trúc và sinh hoạt địa phương.'),
    ('4ebaac7f-86f1-5ef2-919f-744aeca76526'::uuid, 'Ngôi chùa ở Phuket, nơi khách tham quan kiến trúc và các không gian thờ tự.'),
    ('4f907153-9c03-5c0b-9fe7-fad37d4d63ee'::uuid, 'Bãi biển Phuket, phù hợp cho chương trình tham quan và nghỉ ven bờ.'),
    ('d95ecc07-5dcf-501a-9784-b3472f4e411c'::uuid, 'Khu hang động tại Malaysia, gắn với không gian thờ tự và lối đi tham quan.'),
    ('d7c548e7-0fe9-5920-871d-0f2baeead1fe'::uuid, 'Cụm tháp đôi ở Kuala Lumpur, dành cho chương trình tìm hiểu kiến trúc đô thị.'),
    ('6155beec-9b0c-58a3-bc2f-210769c3874c'::uuid, 'Quảng trường ở Kuala Lumpur, điểm dừng trong chương trình tham quan trung tâm thành phố.'),
    ('797075f2-f31f-5c83-9f47-642e908e3fb4'::uuid, 'Khu phố người Hoa ở Yokohama, có các tuyến đi bộ để tìm hiểu không gian ẩm thực và mua sắm.'),
    ('73daea12-b871-573c-b198-e3caecec5d68'::uuid, 'Khu vườn tại Yokohama, nơi khách tham quan cảnh quan, lối đi và các công trình trong vườn.'),
    ('3c1477fc-da06-5c29-8045-987118732d4b'::uuid, 'Ngôi chùa tại khu Asakusa của Tokyo, phù hợp cho chương trình tham quan văn hóa.'),
    ('583e3922-efc2-543f-9d6f-9cc9f43db6b8'::uuid, 'Đền Thần đạo tại Tokyo, nơi khách tham quan theo các lối đi và quy định của khu đền.'),
    ('7cc8a594-32e3-59b0-9d16-6e7fda25aff0'::uuid, 'Khu vực ven cảng Kobe, thích hợp để đi bộ và quan sát cảnh quan đô thị bên mặt nước.'),
    ('4bb7a3f1-7bac-5756-ba3d-4c2730a491e9'::uuid, 'Khu phố tại Kobe với các ngôi nhà phong cách phương Tây, được tham quan theo tuyến phố.'),
    ('0a84790e-d6b7-5256-a582-98c9dd60fb53'::uuid, 'Quần thể lâu đài tại Osaka, nằm trong chương trình tìm hiểu lịch sử và kiến trúc thành phố.'),
    ('2c3d0c5d-0e4b-59fe-858c-07403a17548a'::uuid, 'Khu phố Osaka nằm dọc kênh, phù hợp với tuyến đi bộ tìm hiểu ẩm thực và không gian đô thị.'),
    ('c1bf4af2-e1ca-5e0a-b12e-6e4c91927c9f'::uuid, 'Công viên tại Nagasaki dành cho hoạt động tưởng niệm và tìm hiểu lịch sử.'),
    ('97eabf7c-e941-550d-9902-fc8debfcee5a'::uuid, 'Khu vườn tại Nagasaki với các công trình lịch sử và tuyến đi bộ tham quan.'),
    ('489fa5d2-0e53-5ee5-9e6a-3519ab47921d'::uuid, 'Công viên ở Fukuoka có không gian đi bộ quanh hồ.'),
    ('299aa3c4-0e72-562e-886c-3ffb15c8c78f'::uuid, 'Đền Thần đạo ở Fukuoka, dành cho chương trình tìm hiểu sinh hoạt và không gian tín ngưỡng.')
)
UPDATE public."Destination" d
SET description=c.description || ' Cần xác nhận điều kiện tiếp cận trước khi lập lịch.'
FROM destination_copy c
WHERE d.destination_id=c.destination_id
  AND d.description='Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.';

WITH port_copy(port_id,description) AS (VALUES
    ('b1000000-0000-0000-0000-000000000006'::uuid, 'Bến tàu khách quốc tế ở Hakata, dùng để tham chiếu khi lập hành trình đến khu vực Fukuoka.'),
    ('b1000000-0000-0000-0000-000000000003'::uuid, 'Nhà ga cảng tại Kobe, dùng để tham chiếu cho các chương trình tham quan khu vực ven cảng.'),
    ('b1000000-0000-0000-0000-000000000005'::uuid, 'Cầu tàu Matsugae tại Nagasaki, dùng để tham chiếu các chương trình tham quan thành phố.'),
    ('b1000000-0000-0000-0000-000000000004'::uuid, 'Bến Tempozan tại Osaka, một điểm tham chiếu cho hành trình ghé Osaka.'),
    ('b1000000-0000-0000-0000-000000000002'::uuid, 'Nhà ga tàu khách quốc tế tại Tokyo, dùng để tham chiếu điều phối đón trả khách.'),
    ('b1000000-0000-0000-0000-000000000001'::uuid, 'Nhà ga Osanbashi tại Yokohama, dùng để tham chiếu chương trình tham quan khu vực Yokohama.'),
    ('b1000000-0000-0000-0000-000000000018'::uuid, 'Bến hành khách Boustead tại Port Klang, dùng để tham chiếu khi xây dựng chương trình đi bờ.'),
    ('b1000000-0000-0000-0000-000000000010'::uuid, 'Nhà ga du thuyền Marina Bay tại Singapore, dùng để tham chiếu cho các chuyến ghé Singapore.'),
    ('b1000000-0000-0000-0000-000000000016'::uuid, 'Nhà ga du thuyền tại Laem Chabang, dùng để tham chiếu hành trình có chương trình tại khu vực Bangkok.'),
    ('b1000000-0000-0000-0000-000000000017'::uuid, 'Cảng nước sâu Phuket, dùng để tham chiếu cho các chuyến ghé Phuket.'),
    ('b1000000-0000-0000-0000-000000000019'::uuid, 'Cảng quốc tế tại Cẩm Phả, dùng để tham chiếu các tuyến hoạt động ở vùng biển Quảng Ninh.'),
    ('b1000000-0000-0000-0000-000000000024'::uuid, 'Cảng Cửa Lò tại Nghệ An, là điểm tham chiếu cho hành trình tới khu vực Cửa Lò.'),
    ('b1000000-0000-0000-0000-000000000026'::uuid, 'Cảng Năm Căn ở Cà Mau, dùng khi tham khảo các điểm dừng thuộc vùng Nam Bộ.'),
    ('b1000000-0000-0000-0000-000000000022'::uuid, 'Cảng Cam Ranh tại Khánh Hòa, dùng để tham chiếu khi lập hành trình ghé Cam Ranh.'),
    ('b1000000-0000-0000-0000-000000000025'::uuid, 'Cảng hành khách Cần Thơ, dành cho việc tham chiếu chương trình tại khu vực Cần Thơ.'),
    ('b1000000-0000-0000-0000-000000000009'::uuid, 'Cảng Tiên Sa tại Đà Nẵng, dùng tham chiếu cho các chương trình tham quan từ khu vực Đà Nẵng.'),
    ('b1000000-0000-0000-0000-000000000023'::uuid, 'Cảng Hòn La ở Quảng Bình, dùng để tham chiếu hành trình ghé khu vực Hòn La.'),
    ('b1000000-0000-0000-0000-000000000007'::uuid, 'Cảng tàu khách tại Hạ Long, dùng tham chiếu các chương trình tại vịnh và khu vực phụ cận.'),
    ('b1000000-0000-0000-0000-000000000008'::uuid, 'Cảng Hải Phòng, dùng làm điểm tham chiếu cho hành trình đến khu vực Hải Phòng.'),
    ('b1000000-0000-0000-0000-000000000015'::uuid, 'Cảng Chân Mây tại khu vực Huế, dùng để tham chiếu các chương trình tham quan Huế và vùng lân cận.'),
    ('b1000000-0000-0000-0000-000000000014'::uuid, 'Cảng du lịch Nha Trang, dùng tham chiếu cho các hoạt động tham quan Nha Trang.'),
    ('b1000000-0000-0000-0000-000000000013'::uuid, 'Cảng hành khách quốc tế Phú Quốc, là điểm tham chiếu cho các hành trình có chương trình trên đảo.'),
    ('b1000000-0000-0000-0000-000000000020'::uuid, 'Cảng Cái Lân tại Quảng Ninh, dùng tham chiếu các điểm dừng tại khu vực Hạ Long.'),
    ('b1000000-0000-0000-0000-000000000011'::uuid, 'Cảng Hiệp Phước tại Thành phố Hồ Chí Minh, dùng khi tham khảo phương án tiếp cận khu vực phía nam thành phố.'),
    ('b1000000-0000-0000-0000-000000000021'::uuid, 'Cảng Quy Nhơn tại Bình Định, dùng để tham chiếu các chương trình tham quan khu vực Quy Nhơn.'),
    ('b1000000-0000-0000-0000-000000000012'::uuid, 'Cụm cảng Cái Mép và Phú Mỹ, dùng tham chiếu cho lộ trình từ khu vực cảng đến điểm tham quan.')
)
UPDATE public."Port" p
SET description=c.description || ' Cần xác nhận điều kiện khai thác trước khi bố trí chuyến.'
FROM port_copy c
WHERE p.port_id=c.port_id AND p.description='Reference facility; review before operational use.';

-- Identify these as internal coordinating entries without implying real vendors.
-- Keep supplier type and verification metadata as the authoritative provenance.
WITH coordinating_entries(supplier_id,country_seed,country_name) AS (VALUES
    ('e1650000-0000-4000-8000-000000000001'::uuid,'Vietnam','Việt Nam'),
    ('e1650000-0000-4000-8000-000000000002'::uuid,'Singapore','Singapore'),
    ('e1650000-0000-4000-8000-000000000003'::uuid,'Thailand','Thái Lan'),
    ('e1650000-0000-4000-8000-000000000004'::uuid,'Hong Kong','Hồng Kông'),
    ('e1650000-0000-4000-8000-000000000005'::uuid,'Indonesia','Indonesia'),
    ('e1650000-0000-4000-8000-000000000006'::uuid,'Japan','Nhật Bản'),
    ('e1650000-0000-4000-8000-000000000007'::uuid,'Cambodia','Campuchia'),
    ('e1650000-0000-4000-8000-000000000008'::uuid,'Malaysia','Malaysia'),
    ('e1650000-0000-4000-8000-000000000009'::uuid,'South Korea','Hàn Quốc')
)
UPDATE public."Supplier" s
SET supplier_name='Điều phối nội bộ tour bờ – ' || c.country_name,
    contact_name=CASE WHEN s.contact_name='Simulation identity - no real person'
                      THEN 'Không có đầu mối liên hệ thực tế' ELSE s.contact_name END,
    notes=CASE WHEN s.notes='Synthetic in-system operator for CASMS operational exercises; no real legal entity, contract, contact, or booking is represented.'
               THEN 'Đầu mục điều phối nội bộ. Không đại diện cho pháp nhân, hợp đồng, đầu mối liên hệ hoặc dịch vụ đã đặt.'
               ELSE s.notes END
FROM coordinating_entries c
WHERE s.supplier_id=c.supplier_id AND s.supplier_type='CASMS_SIMULATION_ONLY'
  AND s.supplier_name='CASMS simulation shore operator - ' || c.country_seed;
