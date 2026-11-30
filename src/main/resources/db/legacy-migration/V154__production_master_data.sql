-- Production master data with unapproved commercial items kept in review-only states.
-- Flyway controls the enclosing transaction. See docs/database/MASTER_DATA_SOURCES.md.

-- Legacy port references retained for the attachment's port/destination relations.
-- Berth availability and coordinates require facility-level evidence before activation.
INSERT INTO public."Port" (port_id, port_code, port_name, country_code, time_zone_id,
                           domestic_region, location_type, status, description, created_at, updated_at)
SELECT id::uuid, code, name, country, zone, region, location_type,
       'INACTIVE', 'Reference facility; review before operational use.', now(), now()
FROM (VALUES
('b1000000-0000-0000-0000-000000000006', 'JPHKT', 'Hakata International Cruise Port', 'JP', 'Asia/Tokyo', NULL, NULL),
('b1000000-0000-0000-0000-000000000003', 'JPKOB', 'Kobe Port Terminal', 'JP', 'Asia/Tokyo', NULL, NULL),
('b1000000-0000-0000-0000-000000000005', 'JPNGS', 'Nagasaki Matsugae Wharf', 'JP', 'Asia/Tokyo', NULL, NULL),
('b1000000-0000-0000-0000-000000000004', 'JPOSA', 'Osaka Tempozan Cruise Wharf', 'JP', 'Asia/Tokyo', NULL, NULL),
('b1000000-0000-0000-0000-000000000002', 'JPTYO', 'Tokyo International Cruise Terminal', 'JP', 'Asia/Tokyo', NULL, NULL),
('b1000000-0000-0000-0000-000000000001', 'JPYOK', 'Yokohama Osanbashi Terminal', 'JP', 'Asia/Tokyo', NULL, NULL),
('b1000000-0000-0000-0000-000000000018', 'MYPKG', 'Boustead Cruise Centre Port Klang', 'MY', 'Asia/Kuala_Lumpur', NULL, NULL),
('b1000000-0000-0000-0000-000000000010', 'SGSIN', 'Marina Bay Cruise Centre', 'SG', 'Asia/Singapore', NULL, NULL),
('b1000000-0000-0000-0000-000000000016', 'THBKK', 'Laem Chabang Cruise Terminal Bangkok', 'TH', 'Asia/Bangkok', NULL, NULL),
('b1000000-0000-0000-0000-000000000017', 'THHKT', 'Phuket Deep Sea Cruise Port', 'TH', 'Asia/Bangkok', NULL, NULL),
('b1000000-0000-0000-0000-000000000019', 'VNCAM', 'Cam Pha International Port', 'VN', 'Asia/Ho_Chi_Minh', 'BAC_BO', NULL),
('b1000000-0000-0000-0000-000000000024', 'VNCAN', 'Cua Lo Port Nghe An', 'VN', 'Asia/Ho_Chi_Minh', 'TRUNG_BO', NULL),
('b1000000-0000-0000-0000-000000000026', 'VNCMU', 'Nam Can Cruise Port Ca Mau', 'VN', 'Asia/Ho_Chi_Minh', 'NAM_BO', NULL),
('b1000000-0000-0000-0000-000000000022', 'VNCNA', 'Cam Ranh International Cruise Port', 'VN', 'Asia/Ho_Chi_Minh', 'TRUNG_BO', NULL),
('b1000000-0000-0000-0000-000000000025', 'VNCTO', 'Can Tho Passenger Port', 'VN', 'Asia/Ho_Chi_Minh', 'NAM_BO', NULL),
('b1000000-0000-0000-0000-000000000009', 'VNDAD', 'Tien Sa Port Da Nang', 'VN', 'Asia/Ho_Chi_Minh', 'TRUNG_BO', NULL),
('b1000000-0000-0000-0000-000000000023', 'VNDON', 'Hon La Port Quang Binh', 'VN', 'Asia/Ho_Chi_Minh', 'TRUNG_BO', NULL),
('b1000000-0000-0000-0000-000000000007', 'VNHLG', 'Ha Long International Cruise Port', 'VN', 'Asia/Ho_Chi_Minh', 'BAC_BO', NULL),
('b1000000-0000-0000-0000-000000000008', 'VNHPH', 'Hai Phong Port', 'VN', 'Asia/Ho_Chi_Minh', 'BAC_BO', NULL),
('b1000000-0000-0000-0000-000000000015', 'VNHUE', 'Chan May Port Thua Thien Hue', 'VN', 'Asia/Ho_Chi_Minh', 'TRUNG_BO', NULL),
('b1000000-0000-0000-0000-000000000014', 'VNNHA', 'Nha Trang Tourist Port', 'VN', 'Asia/Ho_Chi_Minh', 'TRUNG_BO', NULL),
('b1000000-0000-0000-0000-000000000013', 'VNPQC', 'Phu Quoc International Passenger Port', 'VN', 'Asia/Ho_Chi_Minh', 'NAM_BO', NULL),
('b1000000-0000-0000-0000-000000000020', 'VNQNH', 'Cai Lan Port Quang Ninh', 'VN', 'Asia/Ho_Chi_Minh', 'BAC_BO', NULL),
('b1000000-0000-0000-0000-000000000011', 'VNSGN', 'Saigon Hiep Phuoc Cruise Port', 'VN', 'Asia/Ho_Chi_Minh', 'NAM_BO', NULL),
('b1000000-0000-0000-0000-000000000021', 'VNUIH', 'Quy Nhon Port Binh Dinh', 'VN', 'Asia/Ho_Chi_Minh', 'TRUNG_BO', NULL),
('b1000000-0000-0000-0000-000000000012', 'VNVUT', 'Cai Mep - Phu My International Port', 'VN', 'Asia/Ho_Chi_Minh', 'NAM_BO', NULL)
) AS reference(id, code, name, country, zone, region, location_type)
ON CONFLICT (port_code) DO NOTHING;

INSERT INTO public.trip_geography_catalog (kind, code, label, description, display_order)
VALUES
    ('REGION', 'BAC_BO', 'Miền Bắc (Bắc Bộ)', 'Bao gồm các cảng Vịnh Hạ Long, Hải Phòng và phụ cận', 1),
    ('REGION', 'TRUNG_BO', 'Miền Trung (Trung Bộ)', 'Bao gồm các cảng Đà Nẵng, Nha Trang, Chân Mây Huế và phụ cận', 2),
    ('REGION', 'NAM_BO', 'Miền Nam (Nam Bộ)', 'Bao gồm các cảng Sài Gòn, Cái Mép - Phú Mỹ, Phú Quốc và phụ cận', 3)
ON CONFLICT (kind, code) DO NOTHING;

-- CASMS main: additive master data candidate; review on staging first.

-- No accounts, trips, ships, contracts or existing data modifications.

-- Countries: ISO 3166-1 from iso-codes; labels: Unicode CLDR (Babel).

-- Geography associations are planning references, not berth/transfer guarantees.

-- Commercial configuration is draft, not approved pricing.


SET LOCAL lock_timeout = '5s';

INSERT INTO trip_geography_catalog (kind,code,label,description,display_order,status) VALUES
('COUNTRY','AD','Andorra','Andorra',10,'ACTIVE'),
('COUNTRY','AE','Các Tiểu Vương quốc Ả Rập Thống nhất','United Arab Emirates',11,'ACTIVE'),
('COUNTRY','AF','Afghanistan','Afghanistan',12,'ACTIVE'),
('COUNTRY','AG','Antigua và Barbuda','Antigua & Barbuda',13,'ACTIVE'),
('COUNTRY','AI','Anguilla','Anguilla',14,'ACTIVE'),
('COUNTRY','AL','Albania','Albania',15,'ACTIVE'),
('COUNTRY','AM','Armenia','Armenia',16,'ACTIVE'),
('COUNTRY','AO','Angola','Angola',17,'ACTIVE'),
('COUNTRY','AQ','Nam Cực','Antarctica',18,'ACTIVE'),
('COUNTRY','AR','Argentina','Argentina',19,'ACTIVE'),
('COUNTRY','AS','Samoa thuộc Mỹ','American Samoa',20,'ACTIVE'),
('COUNTRY','AT','Áo','Austria',21,'ACTIVE'),
('COUNTRY','AU','Australia','Australia',22,'ACTIVE'),
('COUNTRY','AW','Aruba','Aruba',23,'ACTIVE'),
('COUNTRY','AX','Quần đảo Åland','Åland Islands',24,'ACTIVE'),
('COUNTRY','AZ','Azerbaijan','Azerbaijan',25,'ACTIVE'),
('COUNTRY','BA','Bosnia và Herzegovina','Bosnia & Herzegovina',26,'ACTIVE'),
('COUNTRY','BB','Barbados','Barbados',27,'ACTIVE'),
('COUNTRY','BD','Bangladesh','Bangladesh',28,'ACTIVE'),
('COUNTRY','BE','Bỉ','Belgium',29,'ACTIVE'),
('COUNTRY','BF','Burkina Faso','Burkina Faso',30,'ACTIVE'),
('COUNTRY','BG','Bulgaria','Bulgaria',31,'ACTIVE'),
('COUNTRY','BH','Bahrain','Bahrain',32,'ACTIVE'),
('COUNTRY','BI','Burundi','Burundi',33,'ACTIVE'),
('COUNTRY','BJ','Benin','Benin',34,'ACTIVE'),
('COUNTRY','BL','St. Barthélemy','St. Barthélemy',35,'ACTIVE'),
('COUNTRY','BM','Bermuda','Bermuda',36,'ACTIVE'),
('COUNTRY','BN','Brunei','Brunei',37,'ACTIVE'),
('COUNTRY','BO','Bolivia','Bolivia',38,'ACTIVE'),
('COUNTRY','BQ','Ca-ri-bê Hà Lan','Caribbean Netherlands',39,'ACTIVE'),
('COUNTRY','BR','Brazil','Brazil',40,'ACTIVE'),
('COUNTRY','BS','Bahamas','Bahamas',41,'ACTIVE'),
('COUNTRY','BT','Bhutan','Bhutan',42,'ACTIVE'),
('COUNTRY','BV','Đảo Bouvet','Bouvet Island',43,'ACTIVE'),
('COUNTRY','BW','Botswana','Botswana',44,'ACTIVE'),
('COUNTRY','BY','Belarus','Belarus',45,'ACTIVE'),
('COUNTRY','BZ','Belize','Belize',46,'ACTIVE'),
('COUNTRY','CA','Canada','Canada',47,'ACTIVE'),
('COUNTRY','CC','Quần đảo Cocos (Keeling)','Cocos (Keeling) Islands',48,'ACTIVE'),
('COUNTRY','CD','Congo - Kinshasa','Congo - Kinshasa',49,'ACTIVE'),
('COUNTRY','CF','Cộng hòa Trung Phi','Central African Republic',50,'ACTIVE'),
('COUNTRY','CG','Congo - Brazzaville','Congo - Brazzaville',51,'ACTIVE'),
('COUNTRY','CH','Thụy Sĩ','Switzerland',52,'ACTIVE'),
('COUNTRY','CI','Côte d’Ivoire','Côte d’Ivoire',53,'ACTIVE'),
('COUNTRY','CK','Quần đảo Cook','Cook Islands',54,'ACTIVE'),
('COUNTRY','CL','Chile','Chile',55,'ACTIVE'),
('COUNTRY','CM','Cameroon','Cameroon',56,'ACTIVE'),
('COUNTRY','CN','Trung Quốc','China',57,'ACTIVE'),
('COUNTRY','CO','Colombia','Colombia',58,'ACTIVE'),
('COUNTRY','CR','Costa Rica','Costa Rica',59,'ACTIVE'),
('COUNTRY','CU','Cuba','Cuba',60,'ACTIVE'),
('COUNTRY','CV','Cape Verde','Cape Verde',61,'ACTIVE'),
('COUNTRY','CW','Curaçao','Curaçao',62,'ACTIVE'),
('COUNTRY','CX','Đảo Giáng Sinh','Christmas Island',63,'ACTIVE'),
('COUNTRY','CY','Síp','Cyprus',64,'ACTIVE'),
('COUNTRY','CZ','Séc','Czechia',65,'ACTIVE'),
('COUNTRY','DE','Đức','Germany',66,'ACTIVE'),
('COUNTRY','DJ','Djibouti','Djibouti',67,'ACTIVE'),
('COUNTRY','DK','Đan Mạch','Denmark',68,'ACTIVE'),
('COUNTRY','DM','Dominica','Dominica',69,'ACTIVE'),
('COUNTRY','DO','Cộng hòa Dominica','Dominican Republic',70,'ACTIVE'),
('COUNTRY','DZ','Algeria','Algeria',71,'ACTIVE'),
('COUNTRY','EC','Ecuador','Ecuador',72,'ACTIVE'),
('COUNTRY','EE','Estonia','Estonia',73,'ACTIVE'),
('COUNTRY','EG','Ai Cập','Egypt',74,'ACTIVE'),
('COUNTRY','EH','Tây Sahara','Western Sahara',75,'ACTIVE'),
('COUNTRY','ER','Eritrea','Eritrea',76,'ACTIVE'),
('COUNTRY','ES','Tây Ban Nha','Spain',77,'ACTIVE'),
('COUNTRY','ET','Ethiopia','Ethiopia',78,'ACTIVE'),
('COUNTRY','FI','Phần Lan','Finland',79,'ACTIVE'),
('COUNTRY','FJ','Fiji','Fiji',80,'ACTIVE'),
('COUNTRY','FK','Quần đảo Falkland','Falkland Islands',81,'ACTIVE'),
('COUNTRY','FM','Micronesia','Micronesia',82,'ACTIVE'),
('COUNTRY','FO','Quần đảo Faroe','Faroe Islands',83,'ACTIVE'),
('COUNTRY','FR','Pháp','France',84,'ACTIVE'),
('COUNTRY','GA','Gabon','Gabon',85,'ACTIVE'),
('COUNTRY','GB','Vương quốc Anh','United Kingdom',86,'ACTIVE'),
('COUNTRY','GD','Grenada','Grenada',87,'ACTIVE'),
('COUNTRY','GE','Georgia','Georgia',88,'ACTIVE'),
('COUNTRY','GF','Guiana thuộc Pháp','French Guiana',89,'ACTIVE'),
('COUNTRY','GG','Guernsey','Guernsey',90,'ACTIVE'),
('COUNTRY','GH','Ghana','Ghana',91,'ACTIVE'),
('COUNTRY','GI','Gibraltar','Gibraltar',92,'ACTIVE'),
('COUNTRY','GL','Greenland','Greenland',93,'ACTIVE'),
('COUNTRY','GM','Gambia','Gambia',94,'ACTIVE'),
('COUNTRY','GN','Guinea','Guinea',95,'ACTIVE'),
('COUNTRY','GP','Guadeloupe','Guadeloupe',96,'ACTIVE'),
('COUNTRY','GQ','Guinea Xích Đạo','Equatorial Guinea',97,'ACTIVE'),
('COUNTRY','GR','Hy Lạp','Greece',98,'ACTIVE'),
('COUNTRY','GS','Nam Georgia & Quần đảo Nam Sandwich','South Georgia & South Sandwich Islands',99,'ACTIVE'),
('COUNTRY','GT','Guatemala','Guatemala',100,'ACTIVE'),
('COUNTRY','GU','Guam','Guam',101,'ACTIVE'),
('COUNTRY','GW','Guinea-Bissau','Guinea-Bissau',102,'ACTIVE'),
('COUNTRY','GY','Guyana','Guyana',103,'ACTIVE'),
('COUNTRY','HK','Đặc khu Hành chính Hồng Kông, Trung Quốc','Hong Kong SAR China',104,'ACTIVE'),
('COUNTRY','HM','Quần đảo Heard và McDonald','Heard & McDonald Islands',105,'ACTIVE'),
('COUNTRY','HN','Honduras','Honduras',106,'ACTIVE'),
('COUNTRY','HR','Croatia','Croatia',107,'ACTIVE'),
('COUNTRY','HT','Haiti','Haiti',108,'ACTIVE'),
('COUNTRY','HU','Hungary','Hungary',109,'ACTIVE'),
('COUNTRY','ID','Indonesia','Indonesia',110,'ACTIVE'),
('COUNTRY','IE','Ireland','Ireland',111,'ACTIVE'),
('COUNTRY','IL','Israel','Israel',112,'ACTIVE'),
('COUNTRY','IM','Đảo Man','Isle of Man',113,'ACTIVE'),
('COUNTRY','IN','Ấn Độ','India',114,'ACTIVE'),
('COUNTRY','IO','Lãnh thổ Ấn Độ Dương thuộc Anh','British Indian Ocean Territory',115,'ACTIVE'),
('COUNTRY','IQ','Iraq','Iraq',116,'ACTIVE'),
('COUNTRY','IR','Iran','Iran',117,'ACTIVE'),
('COUNTRY','IS','Iceland','Iceland',118,'ACTIVE'),
('COUNTRY','IT','Italy','Italy',119,'ACTIVE'),
('COUNTRY','JE','Jersey','Jersey',120,'ACTIVE'),
('COUNTRY','JM','Jamaica','Jamaica',121,'ACTIVE'),
('COUNTRY','JO','Jordan','Jordan',122,'ACTIVE'),
('COUNTRY','JP','Nhật Bản','Japan',123,'ACTIVE'),
('COUNTRY','KE','Kenya','Kenya',124,'ACTIVE'),
('COUNTRY','KG','Kyrgyzstan','Kyrgyzstan',125,'ACTIVE'),
('COUNTRY','KH','Campuchia','Cambodia',126,'ACTIVE'),
('COUNTRY','KI','Kiribati','Kiribati',127,'ACTIVE'),
('COUNTRY','KM','Comoros','Comoros',128,'ACTIVE'),
('COUNTRY','KN','St. Kitts và Nevis','St. Kitts & Nevis',129,'ACTIVE'),
('COUNTRY','KP','Triều Tiên','North Korea',130,'ACTIVE'),
('COUNTRY','KR','Hàn Quốc','South Korea',131,'ACTIVE'),
('COUNTRY','KW','Kuwait','Kuwait',132,'ACTIVE'),
('COUNTRY','KY','Quần đảo Cayman','Cayman Islands',133,'ACTIVE'),
('COUNTRY','KZ','Kazakhstan','Kazakhstan',134,'ACTIVE'),
('COUNTRY','LA','Lào','Laos',135,'ACTIVE'),
('COUNTRY','LB','Li-băng','Lebanon',136,'ACTIVE'),
('COUNTRY','LC','St. Lucia','St. Lucia',137,'ACTIVE'),
('COUNTRY','LI','Liechtenstein','Liechtenstein',138,'ACTIVE'),
('COUNTRY','LK','Sri Lanka','Sri Lanka',139,'ACTIVE'),
('COUNTRY','LR','Liberia','Liberia',140,'ACTIVE'),
('COUNTRY','LS','Lesotho','Lesotho',141,'ACTIVE'),
('COUNTRY','LT','Litva','Lithuania',142,'ACTIVE'),
('COUNTRY','LU','Luxembourg','Luxembourg',143,'ACTIVE'),
('COUNTRY','LV','Latvia','Latvia',144,'ACTIVE'),
('COUNTRY','LY','Libya','Libya',145,'ACTIVE'),
('COUNTRY','MA','Ma-rốc','Morocco',146,'ACTIVE'),
('COUNTRY','MC','Monaco','Monaco',147,'ACTIVE'),
('COUNTRY','MD','Moldova','Moldova',148,'ACTIVE'),
('COUNTRY','ME','Montenegro','Montenegro',149,'ACTIVE'),
('COUNTRY','MF','St. Martin','St. Martin',150,'ACTIVE'),
('COUNTRY','MG','Madagascar','Madagascar',151,'ACTIVE'),
('COUNTRY','MH','Quần đảo Marshall','Marshall Islands',152,'ACTIVE'),
('COUNTRY','MK','Bắc Macedonia','North Macedonia',153,'ACTIVE'),
('COUNTRY','ML','Mali','Mali',154,'ACTIVE'),
('COUNTRY','MM','Myanmar (Miến Điện)','Myanmar (Burma)',155,'ACTIVE'),
('COUNTRY','MN','Mông Cổ','Mongolia',156,'ACTIVE'),
('COUNTRY','MO','Đặc khu Hành chính Macao, Trung Quốc','Macao SAR China',157,'ACTIVE'),
('COUNTRY','MP','Quần đảo Bắc Mariana','Northern Mariana Islands',158,'ACTIVE'),
('COUNTRY','MQ','Martinique','Martinique',159,'ACTIVE'),
('COUNTRY','MR','Mauritania','Mauritania',160,'ACTIVE'),
('COUNTRY','MS','Montserrat','Montserrat',161,'ACTIVE'),
('COUNTRY','MT','Malta','Malta',162,'ACTIVE'),
('COUNTRY','MU','Mauritius','Mauritius',163,'ACTIVE'),
('COUNTRY','MV','Maldives','Maldives',164,'ACTIVE'),
('COUNTRY','MW','Malawi','Malawi',165,'ACTIVE'),
('COUNTRY','MX','Mexico','Mexico',166,'ACTIVE'),
('COUNTRY','MY','Malaysia','Malaysia',167,'ACTIVE'),
('COUNTRY','MZ','Mozambique','Mozambique',168,'ACTIVE'),
('COUNTRY','NA','Namibia','Namibia',169,'ACTIVE'),
('COUNTRY','NC','New Caledonia','New Caledonia',170,'ACTIVE'),
('COUNTRY','NE','Niger','Niger',171,'ACTIVE'),
('COUNTRY','NF','Đảo Norfolk','Norfolk Island',172,'ACTIVE'),
('COUNTRY','NG','Nigeria','Nigeria',173,'ACTIVE'),
('COUNTRY','NI','Nicaragua','Nicaragua',174,'ACTIVE'),
('COUNTRY','NL','Hà Lan','Netherlands',175,'ACTIVE'),
('COUNTRY','NO','Na Uy','Norway',176,'ACTIVE'),
('COUNTRY','NP','Nepal','Nepal',177,'ACTIVE'),
('COUNTRY','NR','Nauru','Nauru',178,'ACTIVE'),
('COUNTRY','NU','Niue','Niue',179,'ACTIVE'),
('COUNTRY','NZ','New Zealand','New Zealand',180,'ACTIVE'),
('COUNTRY','OM','Oman','Oman',181,'ACTIVE'),
('COUNTRY','PA','Panama','Panama',182,'ACTIVE'),
('COUNTRY','PE','Peru','Peru',183,'ACTIVE'),
('COUNTRY','PF','Polynesia thuộc Pháp','French Polynesia',184,'ACTIVE'),
('COUNTRY','PG','Papua New Guinea','Papua New Guinea',185,'ACTIVE'),
('COUNTRY','PH','Philippines','Philippines',186,'ACTIVE'),
('COUNTRY','PK','Pakistan','Pakistan',187,'ACTIVE'),
('COUNTRY','PL','Ba Lan','Poland',188,'ACTIVE'),
('COUNTRY','PM','Saint Pierre và Miquelon','St. Pierre & Miquelon',189,'ACTIVE'),
('COUNTRY','PN','Quần đảo Pitcairn','Pitcairn Islands',190,'ACTIVE'),
('COUNTRY','PR','Puerto Rico','Puerto Rico',191,'ACTIVE'),
('COUNTRY','PS','Lãnh thổ Palestine','Palestinian Territories',192,'ACTIVE'),
('COUNTRY','PT','Bồ Đào Nha','Portugal',193,'ACTIVE'),
('COUNTRY','PW','Palau','Palau',194,'ACTIVE'),
('COUNTRY','PY','Paraguay','Paraguay',195,'ACTIVE'),
('COUNTRY','QA','Qatar','Qatar',196,'ACTIVE'),
('COUNTRY','RE','Réunion','Réunion',197,'ACTIVE'),
('COUNTRY','RO','Romania','Romania',198,'ACTIVE'),
('COUNTRY','RS','Serbia','Serbia',199,'ACTIVE'),
('COUNTRY','RU','Nga','Russia',200,'ACTIVE'),
('COUNTRY','RW','Rwanda','Rwanda',201,'ACTIVE'),
('COUNTRY','SA','Ả Rập Xê-út','Saudi Arabia',202,'ACTIVE'),
('COUNTRY','SB','Quần đảo Solomon','Solomon Islands',203,'ACTIVE'),
('COUNTRY','SC','Seychelles','Seychelles',204,'ACTIVE'),
('COUNTRY','SD','Sudan','Sudan',205,'ACTIVE'),
('COUNTRY','SE','Thụy Điển','Sweden',206,'ACTIVE'),
('COUNTRY','SG','Singapore','Singapore',207,'ACTIVE'),
('COUNTRY','SH','St. Helena','St. Helena',208,'ACTIVE'),
('COUNTRY','SI','Slovenia','Slovenia',209,'ACTIVE'),
('COUNTRY','SJ','Svalbard và Jan Mayen','Svalbard & Jan Mayen',210,'ACTIVE'),
('COUNTRY','SK','Slovakia','Slovakia',211,'ACTIVE'),
('COUNTRY','SL','Sierra Leone','Sierra Leone',212,'ACTIVE'),
('COUNTRY','SM','San Marino','San Marino',213,'ACTIVE'),
('COUNTRY','SN','Senegal','Senegal',214,'ACTIVE'),
('COUNTRY','SO','Somalia','Somalia',215,'ACTIVE'),
('COUNTRY','SR','Suriname','Suriname',216,'ACTIVE'),
('COUNTRY','SS','Nam Sudan','South Sudan',217,'ACTIVE'),
('COUNTRY','ST','São Tomé và Príncipe','São Tomé & Príncipe',218,'ACTIVE'),
('COUNTRY','SV','El Salvador','El Salvador',219,'ACTIVE'),
('COUNTRY','SX','Sint Maarten','Sint Maarten',220,'ACTIVE'),
('COUNTRY','SY','Syria','Syria',221,'ACTIVE'),
('COUNTRY','SZ','Eswatini','Eswatini',222,'ACTIVE'),
('COUNTRY','TC','Quần đảo Turks và Caicos','Turks & Caicos Islands',223,'ACTIVE'),
('COUNTRY','TD','Chad','Chad',224,'ACTIVE'),
('COUNTRY','TF','Lãnh thổ phía Nam Thuộc Pháp','French Southern Territories',225,'ACTIVE'),
('COUNTRY','TG','Togo','Togo',226,'ACTIVE'),
('COUNTRY','TH','Thái Lan','Thailand',227,'ACTIVE'),
('COUNTRY','TJ','Tajikistan','Tajikistan',228,'ACTIVE'),
('COUNTRY','TK','Tokelau','Tokelau',229,'ACTIVE'),
('COUNTRY','TL','Timor-Leste','Timor-Leste',230,'ACTIVE'),
('COUNTRY','TM','Turkmenistan','Turkmenistan',231,'ACTIVE'),
('COUNTRY','TN','Tunisia','Tunisia',232,'ACTIVE'),
('COUNTRY','TO','Tonga','Tonga',233,'ACTIVE'),
('COUNTRY','TR','Thổ Nhĩ Kỳ','Türkiye',234,'ACTIVE'),
('COUNTRY','TT','Trinidad và Tobago','Trinidad & Tobago',235,'ACTIVE'),
('COUNTRY','TV','Tuvalu','Tuvalu',236,'ACTIVE'),
('COUNTRY','TW','Đài Loan','Taiwan',237,'ACTIVE'),
('COUNTRY','TZ','Tanzania','Tanzania',238,'ACTIVE'),
('COUNTRY','UA','Ukraina','Ukraine',239,'ACTIVE'),
('COUNTRY','UG','Uganda','Uganda',240,'ACTIVE'),
('COUNTRY','UM','Các tiểu đảo xa của Hoa Kỳ','U.S. Outlying Islands',241,'ACTIVE'),
('COUNTRY','US','Hoa Kỳ','United States',242,'ACTIVE'),
('COUNTRY','UY','Uruguay','Uruguay',243,'ACTIVE'),
('COUNTRY','UZ','Uzbekistan','Uzbekistan',244,'ACTIVE'),
('COUNTRY','VA','Thành Vatican','Vatican City',245,'ACTIVE'),
('COUNTRY','VC','St. Vincent và Grenadines','St. Vincent & Grenadines',246,'ACTIVE'),
('COUNTRY','VE','Venezuela','Venezuela',247,'ACTIVE'),
('COUNTRY','VG','Quần đảo Virgin thuộc Anh','British Virgin Islands',248,'ACTIVE'),
('COUNTRY','VI','Quần đảo Virgin thuộc Hoa Kỳ','U.S. Virgin Islands',249,'ACTIVE'),
('COUNTRY','VN','Việt Nam','Vietnam',250,'ACTIVE'),
('COUNTRY','VU','Vanuatu','Vanuatu',251,'ACTIVE'),
('COUNTRY','WF','Wallis và Futuna','Wallis & Futuna',252,'ACTIVE'),
('COUNTRY','WS','Samoa','Samoa',253,'ACTIVE'),
('COUNTRY','YE','Yemen','Yemen',254,'ACTIVE'),
('COUNTRY','YT','Mayotte','Mayotte',255,'ACTIVE'),
('COUNTRY','ZA','Nam Phi','South Africa',256,'ACTIVE'),
('COUNTRY','ZM','Zambia','Zambia',257,'ACTIVE'),
('COUNTRY','ZW','Zimbabwe','Zimbabwe',258,'ACTIVE')
ON CONFLICT (kind,code) DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '02c4395f-f8ef-56b0-8647-dab82db88682','Vịnh Hạ Long','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vịnh Hạ Long')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Vịnh Hạ Long' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '0e182ea6-0eab-57d1-a1d4-2566b7ac9b65','Hang Sửng Sốt','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hang Sửng Sốt')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Hang Sửng Sốt' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '837cdb45-7aa3-5459-9886-4e858d9a3895','Đảo Ti Tốp','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đảo Ti Tốp')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Đảo Ti Tốp' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '1ea0354d-c8aa-5d17-9c0c-7e227ad09197','Hang Luồn','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hang Luồn')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Hang Luồn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'a272293b-9847-5c30-bfa3-8ae877e9e00f','Bảo tàng Quảng Ninh','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bảo tàng Quảng Ninh')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Bảo tàng Quảng Ninh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '0c5f22cc-b0ad-5232-a041-2ca84f5fc5a9','Núi Yên Tử','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Núi Yên Tử')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Núi Yên Tử' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '90f65f01-3305-50dd-a59b-0f14a1213c73','Đảo Cát Bà','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đảo Cát Bà')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHPH' AND d.destination_name='Đảo Cát Bà' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'def3b9c8-5a83-5203-8f64-08cf17b43395','Vịnh Lan Hạ','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vịnh Lan Hạ')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHPH' AND d.destination_name='Vịnh Lan Hạ' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '8ce74b5e-9484-56ef-bdc3-3df4308f65e6','Vườn quốc gia Cát Bà','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vườn quốc gia Cát Bà')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHPH' AND d.destination_name='Vườn quốc gia Cát Bà' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '91eb63f1-d275-5d94-8bc4-a3615d988668','Đồ Sơn','VN','BAC_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đồ Sơn')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHPH' AND d.destination_name='Đồ Sơn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '110e375c-1ddf-5d58-92eb-15911bbaad97','Ngũ Hành Sơn','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Ngũ Hành Sơn')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Ngũ Hành Sơn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '0b4a7361-ed58-5168-a4cf-7ce8bbf6d423','Bán đảo Sơn Trà','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bán đảo Sơn Trà')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Bán đảo Sơn Trà' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '38d9d416-648f-593a-a7a0-9a07a834b569','Bảo tàng Điêu khắc Chăm','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bảo tàng Điêu khắc Chăm')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Bảo tàng Điêu khắc Chăm' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '29dd293f-ac0d-5353-8b0f-c6c7a322b28e','Phố cổ Hội An','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Phố cổ Hội An')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Phố cổ Hội An' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'b260cd34-29b1-5834-8bbb-07237da43ee3','Thánh địa Mỹ Sơn','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Thánh địa Mỹ Sơn')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Thánh địa Mỹ Sơn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '59ea08d2-40df-555c-a306-cacdb8cb1e2b','Bãi biển Mỹ Khê','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi biển Mỹ Khê')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Bãi biển Mỹ Khê' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '203f7940-6611-54fc-99fc-fd4d77f24595','Đại Nội Huế','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đại Nội Huế')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Đại Nội Huế' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '9cf8cbed-9a59-5bfb-a4aa-0b537f73a14e','Chùa Thiên Mụ','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chùa Thiên Mụ')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Chùa Thiên Mụ' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '515dfd87-0879-5752-8ff1-6fb165e4a33a','Lăng Minh Mạng','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Lăng Minh Mạng')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Lăng Minh Mạng' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '46bd80fc-790e-5ff0-b740-ba17c0feffde','Lăng Khải Định','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Lăng Khải Định')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Lăng Khải Định' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'e1efdaf8-9c02-5af9-b788-7dbb19560456','Vịnh Lăng Cô','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vịnh Lăng Cô')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Vịnh Lăng Cô' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'c469ecaa-9fab-5258-be6b-f02f39f81550','Tháp Bà Ponagar','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Tháp Bà Ponagar')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNNHA' AND d.destination_name='Tháp Bà Ponagar' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '660bd031-19f3-524c-a0c6-bdd2ab6e3424','Viện Hải dương học Nha Trang','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Viện Hải dương học Nha Trang')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNNHA' AND d.destination_name='Viện Hải dương học Nha Trang' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'ff82c4a6-ed69-5c58-90ee-f40d9d5f44e1','Hòn Chồng','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Chồng')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNNHA' AND d.destination_name='Hòn Chồng' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '45c0c918-bbcd-5a9d-b3c0-7be16c6005ed','Chùa Long Sơn','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chùa Long Sơn')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNNHA' AND d.destination_name='Chùa Long Sơn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '241b85b6-6d2f-59e1-9418-30ef0d8be880','Hòn Mun','VN','TRUNG_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Mun')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNNHA' AND d.destination_name='Hòn Mun' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '30c4e8f2-8b98-5699-8701-c84a1372426c','Dinh Độc Lập','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Dinh Độc Lập')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNSGN' AND d.destination_name='Dinh Độc Lập' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'a9bb2a18-364a-515e-b1b3-2b3d1fa9dae9','Bưu điện Trung tâm Sài Gòn','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bưu điện Trung tâm Sài Gòn')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNSGN' AND d.destination_name='Bưu điện Trung tâm Sài Gòn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'acb36ad1-5ec5-54d9-a840-e41a31a68071','Bảo tàng Chứng tích Chiến tranh','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bảo tàng Chứng tích Chiến tranh')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNSGN' AND d.destination_name='Bảo tàng Chứng tích Chiến tranh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'd512d84f-78ae-51ff-a37e-47ad36f9dcc2','Chợ Bến Thành','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chợ Bến Thành')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNSGN' AND d.destination_name='Chợ Bến Thành' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '5377f760-4d8c-5db2-ac14-79ded0263ca5','Địa đạo Củ Chi','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Địa đạo Củ Chi')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNSGN' AND d.destination_name='Địa đạo Củ Chi' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '19368e41-988c-5890-9378-06dc69dba002','Bãi Sau Vũng Tàu','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi Sau Vũng Tàu')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNVUT' AND d.destination_name='Bãi Sau Vũng Tàu' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '8d4ee116-3773-5cf6-855e-07b01130dc53','Bạch Dinh','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bạch Dinh')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNVUT' AND d.destination_name='Bạch Dinh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '831154c1-3205-5a09-8f7d-4d3736750d6b','Hải đăng Vũng Tàu','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hải đăng Vũng Tàu')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNVUT' AND d.destination_name='Hải đăng Vũng Tàu' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '30c4e8f2-8b98-5699-8701-c84a1372426c','Dinh Độc Lập','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Dinh Độc Lập')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNVUT' AND d.destination_name='Dinh Độc Lập' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '86472a94-c48e-556b-abe5-67de3693940c','Dinh Cậu','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Dinh Cậu')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Dinh Cậu' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '3c27eeab-6f7f-56de-887a-6f333a2fe79c','Bãi Sao','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi Sao')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Bãi Sao' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '373f7583-e978-5702-87fd-a5ab223dffc4','Nhà tù Phú Quốc','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Nhà tù Phú Quốc')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Nhà tù Phú Quốc' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'c403a011-5078-5a7b-9ee3-9b7c9a6b9df9','Vườn quốc gia Phú Quốc','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vườn quốc gia Phú Quốc')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Vườn quốc gia Phú Quốc' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'e3b9f902-c579-5162-b2d8-6b1c26f577ee','Hòn Thơm','VN','NAM_BO','Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Thơm')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Hòn Thơm' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '50bfc143-6713-5745-b6d8-996802e3d1a6','Gardens by the Bay','SG',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Gardens by the Bay')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='SGSIN' AND d.destination_name='Gardens by the Bay' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'a02007c9-266b-55db-a501-6d61726e42ed','Singapore Botanic Gardens','SG',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Singapore Botanic Gardens')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='SGSIN' AND d.destination_name='Singapore Botanic Gardens' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'd5b18ca3-a905-5609-8ddd-0ba8096a1f59','National Gallery Singapore','SG',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('National Gallery Singapore')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='SGSIN' AND d.destination_name='National Gallery Singapore' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'dab35295-faff-5227-8971-206c650d3c56','Sentosa','SG',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Sentosa')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='SGSIN' AND d.destination_name='Sentosa' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '7fe43210-3c0f-5579-81d2-ef292eb72cfa','Grand Palace Bangkok','TH',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Grand Palace Bangkok')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='THBKK' AND d.destination_name='Grand Palace Bangkok' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'ddaa0a65-865f-5ab2-89ff-c13ecb640780','Wat Pho','TH',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Wat Pho')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='THBKK' AND d.destination_name='Wat Pho' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '82252c44-6487-5177-9c81-e886b4766e06','Sanctuary of Truth Pattaya','TH',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Sanctuary of Truth Pattaya')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='THBKK' AND d.destination_name='Sanctuary of Truth Pattaya' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '1735a85e-74e5-5834-91fa-c4e729314510','Phuket Old Town','TH',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Phuket Old Town')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='THHKT' AND d.destination_name='Phuket Old Town' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '4ebaac7f-86f1-5ef2-919f-744aeca76526','Wat Chalong','TH',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Wat Chalong')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='THHKT' AND d.destination_name='Wat Chalong' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '4f907153-9c03-5c0b-9fe7-fad37d4d63ee','Patong Beach','TH',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Patong Beach')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='THHKT' AND d.destination_name='Patong Beach' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'd95ecc07-5dcf-501a-9784-b3472f4e411c','Batu Caves','MY',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Batu Caves')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='MYPKG' AND d.destination_name='Batu Caves' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'd7c548e7-0fe9-5920-871d-0f2baeead1fe','Petronas Twin Towers','MY',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Petronas Twin Towers')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='MYPKG' AND d.destination_name='Petronas Twin Towers' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '6155beec-9b0c-58a3-bc2f-210769c3874c','Merdeka Square','MY',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Merdeka Square')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='MYPKG' AND d.destination_name='Merdeka Square' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '797075f2-f31f-5c83-9f47-642e908e3fb4','Yokohama Chinatown','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Yokohama Chinatown')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPYOK' AND d.destination_name='Yokohama Chinatown' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '73daea12-b871-573c-b198-e3caecec5d68','Sankeien Garden','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Sankeien Garden')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPYOK' AND d.destination_name='Sankeien Garden' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '3c1477fc-da06-5c29-8045-987118732d4b','Sensō-ji','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Sensō-ji')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPTYO' AND d.destination_name='Sensō-ji' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '583e3922-efc2-543f-9d6f-9cc9f43db6b8','Meiji Jingū','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Meiji Jingū')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPTYO' AND d.destination_name='Meiji Jingū' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '7cc8a594-32e3-59b0-9d16-6e7fda25aff0','Kobe Harborland','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Kobe Harborland')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPKOB' AND d.destination_name='Kobe Harborland' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '4bb7a3f1-7bac-5756-ba3d-4c2730a491e9','Kitano Ijinkan','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Kitano Ijinkan')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPKOB' AND d.destination_name='Kitano Ijinkan' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '0a84790e-d6b7-5256-a582-98c9dd60fb53','Osaka Castle','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Osaka Castle')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPOSA' AND d.destination_name='Osaka Castle' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '2c3d0c5d-0e4b-59fe-858c-07403a17548a','Dōtonbori','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Dōtonbori')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPOSA' AND d.destination_name='Dōtonbori' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT 'c1bf4af2-e1ca-5e0a-b12e-6e4c91927c9f','Nagasaki Peace Park','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Nagasaki Peace Park')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPNGS' AND d.destination_name='Nagasaki Peace Park' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '97eabf7c-e941-550d-9902-fc8debfcee5a','Glover Garden','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Glover Garden')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPNGS' AND d.destination_name='Glover Garden' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '489fa5d2-0e53-5ee5-9e6a-3519ab47921d','Ōhori Park','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Ōhori Park')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPHKT' AND d.destination_name='Ōhori Park' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at)
SELECT '299aa3c4-0e72-562e-886c-3ffb15c8c78f','Kushida Shrine','JP',NULL,'Địa điểm tham quan; cần xác nhận điều kiện tiếp cận trước khi lập lịch.','ACTIVE',now(),now()
WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Kushida Shrine')) ON CONFLICT DO NOTHING;
INSERT INTO "PortDestinationAccess" (port_id,destination_id)
SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON d.country_code=p.country_code WHERE p.port_code='JPHKT' AND d.destination_name='Kushida Shrine' ON CONFLICT DO NOTHING;

INSERT INTO "ServiceCategory" (category_code,category_name) VALUES
('MD-DINING','Nhà hàng'),
('MD-BEVERAGE','Đồ uống'),
('MD-HOUSEKEEPING','Buồng phòng'),
('MD-WELLNESS','Chăm sóc sức khỏe'),
('MD-CONNECTIVITY','Kết nối'),
('MD-GUEST','Chăm sóc khách hàng'),
('MD-FAMILY','Gia đình'),
('MD-PHOTO','Nhiếp ảnh')
ON CONFLICT (category_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '530d944c-555d-513d-b04c-2108cb076d72','MD-SVC-001','Buffet sáng','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '25b7dc4b-8061-547d-9851-964651300c73','MD-SVC-002','Buffet trưa','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'ac89bb80-21bf-55cf-8075-aaa102b7df9d','MD-SVC-003','Bữa tối gọi món','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '8c6c54f3-e270-563c-a835-8609313d55dd','MD-SVC-004','Thực đơn chay','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'e34fbee4-36d6-5e7b-bceb-12d5ed692f87','MD-SVC-005','Bữa sáng tại phòng','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'eda1341d-b8ee-5747-9f1a-d35a8271d3cb','MD-SVC-006','Cà phê','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-BEVERAGE' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '2863a990-bdfd-530c-a53a-e0f7bf0c9847','MD-SVC-007','Trà Việt','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-BEVERAGE' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '8c3d3430-9028-5d34-879a-96aaac439cf1','MD-SVC-008','Nước ép trái cây','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-BEVERAGE' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '851216a7-410a-5eca-aa32-2e6ff48009b9','MD-SVC-009','Mocktail','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-BEVERAGE' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '9c05e8dc-a6ef-5e34-b72c-860182430ac3','MD-SVC-010','Nước uống đóng chai','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-BEVERAGE' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '3616525f-9f79-5b6f-a560-804cb1b1043e','MD-SVC-011','Dọn phòng hằng ngày','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-HOUSEKEEPING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '04dcb605-97b1-5441-9c4f-15f4f9ee954a','MD-SVC-012','Thay khăn','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-HOUSEKEEPING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '3ac92552-39bf-5b59-b219-18bec87c07bb','MD-SVC-013','Giặt ủi','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-HOUSEKEEPING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '35eb5d04-a65c-5c31-98e4-a6a8804d746c','MD-SVC-014','Ủi quần áo','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-HOUSEKEEPING' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '41f26055-e7c8-5409-963e-b87a12f9835a','MD-SVC-015','Massage thư giãn','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-WELLNESS' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'bde15985-f4e9-5e6d-8250-ca41fd57a2ac','MD-SVC-016','Chăm sóc da mặt','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-WELLNESS' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'd3c7f339-b2ad-570a-9102-2b4ea452ee32','MD-SVC-017','Xông hơi','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-WELLNESS' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'f460193a-5c0d-5655-829f-87289ec99674','MD-SVC-018','Huấn luyện thể hình','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-WELLNESS' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'f04ba571-9f38-5132-8ff5-dd739194d933','MD-SVC-019','Wi-Fi tiêu chuẩn','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-CONNECTIVITY' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '49000c8b-3e82-5a96-a774-28b309b7031d','MD-SVC-020','Hỗ trợ kết nối thiết bị','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-CONNECTIVITY' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '68496c5a-fa6f-51d9-916e-d60192c7b8fd','MD-SVC-021','Hỗ trợ hành lý','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-GUEST' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '767246f5-07fb-523b-9c04-d1ac69bf5f6a','MD-SVC-022','Hỗ trợ khách cần trợ giúp','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-GUEST' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'f19ed59c-dc45-54de-8c40-d273977cbc95','MD-SVC-023','Dịch vụ lễ tân','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-GUEST' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '6b1fd783-8e45-50bc-bb8c-6844f4d021d7','MD-SVC-024','Hỗ trợ đặt tour','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-GUEST' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'ff6a83d7-81b6-5a60-adaa-e05a8fb87349','MD-SVC-025','Câu lạc bộ trẻ em','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-FAMILY' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '9b71fbbb-951c-54ea-a8ca-c2c0e4000eca','MD-SVC-026','Workshop thủ công','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-FAMILY' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT '268f49e0-e978-5308-b4c6-61e1b29b801a','MD-SVC-027','Chụp ảnh chân dung','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-PHOTO' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at)
SELECT 'ee591fcb-d8a3-5477-97a0-37da840d1851','MD-SVC-028','In ảnh lưu niệm','Danh mục nghiệp vụ; chưa phê duyệt giá và năng lực cung cấp.',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-PHOTO' ON CONFLICT (service_code) DO NOTHING;

INSERT INTO "OnboardActivity" (onboard_activity_id,activity_code,activity_name,category,description,catalog_entry,status,currency_code,created_at,updated_at) VALUES
('49eb1bba-5b43-5954-8b3f-09fe4b078a87','MD-ACT-001','Nhạc acoustic','ENTERTAINMENT','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('fb31995f-853e-5fd2-a9e4-e36195e8cfc2','MD-ACT-002','Biểu diễn nhạc dân tộc','ENTERTAINMENT','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('97759043-ca69-5506-b9d3-58f7dbc06b0c','MD-ACT-003','Đố vui văn hóa Việt Nam','ENTERTAINMENT','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('4ee88c58-3f11-5af3-bb92-ec958361ff1c','MD-ACT-004','Chiếu phim','ENTERTAINMENT','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('2f1c8304-cc1d-526e-b9a9-dc2fd6b3f3e8','MD-ACT-005','Workshop nấu món Việt','ENTERTAINMENT','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('fef0abb4-1a32-5863-9bfb-582a37d748fe','MD-ACT-006','Lớp khiêu vũ','ENTERTAINMENT','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('c9fe2d34-f09d-5b15-8b45-dc6be36a6111','MD-ACT-007','Yoga bình minh','SPORTS_WELLNESS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('730bd8ea-36b9-5bd2-b364-847ba2018929','MD-ACT-008','Thiền thư giãn','SPORTS_WELLNESS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('fd78b956-e805-5eb3-aeaa-cf8ed03f0134','MD-ACT-009','Thể dục buổi sáng','SPORTS_WELLNESS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('70ac42dc-540f-5ba1-a071-04307fee342f','MD-ACT-010','Giãn cơ','SPORTS_WELLNESS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('973a69a1-c5c9-5294-aee5-a1b064385be3','MD-ACT-011','Hướng dẫn sơ cứu cơ bản','SPORTS_WELLNESS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('6fb17bce-4f15-5507-892f-de6d9aae131d','MD-ACT-012','Gấp giấy','FAMILY_KIDS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('cc957938-11a4-5288-b13b-e3d428f85ad4','MD-ACT-013','Vẽ tranh','FAMILY_KIDS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('2449519b-cbda-5354-b94b-1b1c897b0ed6','MD-ACT-014','Trò chơi gia đình','FAMILY_KIDS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('0e955c52-abc6-51cc-b78f-db297aa4bf35','MD-ACT-015','Kể chuyện biển đảo','FAMILY_KIDS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('9d56a274-9282-5658-accd-3880133985c3','MD-ACT-016','Workshop thủ công','FAMILY_KIDS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('7c704c76-bd41-5b81-b1f4-736d3f5f8732','MD-ACT-017','Chào đón hành khách','SPECIAL_EVENTS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('b03701c3-4899-5f93-9a94-dc8519720208','MD-ACT-018','Hướng dẫn an toàn','SPECIAL_EVENTS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('d8597ef1-edcc-5e84-bebb-501ccb7b8d59','MD-ACT-019','Gala chào mừng','SPECIAL_EVENTS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now()),
('0bef3c7f-9180-58f4-8601-497a13e5fc70','MD-ACT-020','Tiệc chia tay','SPECIAL_EVENTS','Mẫu chương trình; chưa có thời gian, giá và sức chứa được duyệt.',true,'PLANNED','VND',now(),now())
ON CONFLICT (activity_code) DO NOTHING;

INSERT INTO "CommercialPolicyCatalog" (policy_code,policy_name,policy_group,description,status) VALUES
('MD-POL-SAFETY','An toàn trước khởi hành','SAFETY','Phổ biến hướng dẫn an toàn và xác nhận năng lực cứu sinh trước khởi hành.','DRAFT'),
('MD-POL-SHORE','Quay về tàu đúng hạn','SHORE','Xác minh nhà cung cấp, thời gian di chuyển và khoảng đệm trước khi duyệt tour.','DRAFT'),
('MD-POL-STAFF','Phân công nhân sự','STAFF','HR xác minh nhân viên và không bố trí nhiều dịch vụ cho cùng nhân viên trên một chuyến.','DRAFT'),
('MD-POL-SALE','Phê duyệt giá và quyền lợi','SALE','Chỉ công bố giá và định mức sau khi người có thẩm quyền duyệt.','DRAFT'),
('MD-POL-ACCESS','Hỗ trợ tiếp cận','ACCESS','Xác minh điều kiện tiếp cận và khả năng hỗ trợ trước khi cam kết với khách.','DRAFT')
ON CONFLICT (policy_code) DO NOTHING;



-- V2: expanded master data. Existing records are preserved.
-- Port codes MD-PORT-* are INTERNAL facility identifiers, not UN/LOCODE.
-- New ports are INACTIVE until exact berth coordinates and suitability are confirmed.

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd136dfee-b1a5-5774-af4d-277206917c8e','Dinh Độc Lập','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Dinh Độc Lập')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '70d1c0f8-f7ef-5a2f-b32e-a9815752e472','Bưu điện Trung tâm Sài Gòn','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bưu điện Trung tâm Sài Gòn')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '73c694c0-5187-5cec-872a-e3d834421a26','Chợ Bến Thành','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chợ Bến Thành')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'c49376fb-95e9-5595-bad9-d45278cacb4f','Bảo tàng Chứng tích Chiến tranh','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bảo tàng Chứng tích Chiến tranh')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '7d0d6c4e-076d-583f-ae35-e9d3e199fa55','MD-PORT-VN-SAIGON','Cảng Sài Gòn (khu trung tâm)','VN','Asia/Ho_Chi_Minh','NAM_BO','PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='VN' AND d.destination_name='Dinh Độc Lập' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-SAIGON' AND d.destination_name='Dinh Độc Lập' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-SAIGON' AND d.destination_name='Bưu điện Trung tâm Sài Gòn' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-SAIGON' AND d.destination_name='Chợ Bến Thành' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-SAIGON' AND d.destination_name='Bảo tàng Chứng tích Chiến tranh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd136dfee-b1a5-5774-af4d-277206917c8e','Dinh Độc Lập','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Dinh Độc Lập')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'aceba62c-d386-5303-8acb-e8e3232b4047','Địa đạo Củ Chi','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Địa đạo Củ Chi')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '73c694c0-5187-5cec-872a-e3d834421a26','Chợ Bến Thành','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chợ Bến Thành')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '4d03850a-a5ab-54d0-9786-e717afe6f35a','MD-PORT-VN-PHUOCAN','Cảng Phước An','VN','Asia/Ho_Chi_Minh','NAM_BO','PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='VN' AND d.destination_name='Dinh Độc Lập' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-PHUOCAN' AND d.destination_name='Dinh Độc Lập' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-PHUOCAN' AND d.destination_name='Địa đạo Củ Chi' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-PHUOCAN' AND d.destination_name='Chợ Bến Thành' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '347790f4-4af5-55b4-952c-6b8c3ca6d845','Bảo tàng Côn Đảo','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bảo tàng Côn Đảo')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '50ed886e-5271-5d35-aa3b-44aab92e9a64','Nhà tù Côn Đảo','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Nhà tù Côn Đảo')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '156a693d-ea96-597c-b8ae-fb5593afb0a3','Nghĩa trang Hàng Dương','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Nghĩa trang Hàng Dương')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '3310c98b-ac67-5b07-b63e-eabfe7700b55','Bãi Đầm Trầu','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi Đầm Trầu')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd240dd6e-a17a-5afc-813a-40a4e90ce924','Vườn quốc gia Côn Đảo','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vườn quốc gia Côn Đảo')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '8c1b10ee-c9cc-5ae8-9960-8fc33c069ae6','MD-PORT-VN-BENDAM','Cảng Bến Đầm, Côn Đảo','VN','Asia/Ho_Chi_Minh','NAM_BO','PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='VN' AND d.destination_name='Bảo tàng Côn Đảo' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-BENDAM' AND d.destination_name='Bảo tàng Côn Đảo' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-BENDAM' AND d.destination_name='Nhà tù Côn Đảo' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-BENDAM' AND d.destination_name='Nghĩa trang Hàng Dương' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-BENDAM' AND d.destination_name='Bãi Đầm Trầu' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-BENDAM' AND d.destination_name='Vườn quốc gia Côn Đảo' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '2296c3fc-7896-594c-a34c-ce67c5cbe8de','Hòn Chồng','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Chồng')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '8a0681c5-c0c8-51ef-b481-131da5a0988e','Tháp Bà Ponagar','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Tháp Bà Ponagar')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'a546d1fa-dde6-5716-8a2c-e2d322d85252','Chùa Long Sơn','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chùa Long Sơn')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '99464508-0eff-5f62-99e7-8d6559545adf','Bãi biển Nha Trang','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi biển Nha Trang')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '345f596f-9625-5800-92b0-4a9ba5dab7b6','MD-PORT-VN-ANAMARIA','Bến Ana Marina, Nha Trang','VN','Asia/Ho_Chi_Minh','TRUNG_BO','PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='VN' AND d.destination_name='Hòn Chồng' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-ANAMARIA' AND d.destination_name='Hòn Chồng' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-ANAMARIA' AND d.destination_name='Tháp Bà Ponagar' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-ANAMARIA' AND d.destination_name='Chùa Long Sơn' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-VN-ANAMARIA' AND d.destination_name='Bãi biển Nha Trang' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '36fcb838-7967-5b4f-b7d4-7caf9b01c2ca','Grand Palace Bangkok','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Grand Palace Bangkok')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '4c57d67f-daf1-51eb-98fa-3a09e0c26ab3','Wat Pho','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Wat Pho')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'ac7f8870-366f-5250-896d-6c866f7d248b','Wat Arun','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Wat Arun')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '8a0448ce-b46f-5c99-807b-1d6628f46d25','Chinatown Bangkok','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Chinatown Bangkok')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '867496a8-418f-5c53-99a0-c19c291fd824','MD-PORT-TH-KLONGTOEY','Cảng Bangkok (Khlong Toei)','TH','Asia/Bangkok',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='TH' AND d.destination_name='Grand Palace Bangkok' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-KLONGTOEY' AND d.destination_name='Grand Palace Bangkok' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-KLONGTOEY' AND d.destination_name='Wat Pho' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-KLONGTOEY' AND d.destination_name='Wat Arun' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-KLONGTOEY' AND d.destination_name='Chinatown Bangkok' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '3d2c3824-9e05-5e24-b398-6adab834c069','Wat Phra Yai','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Wat Phra Yai')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '530ab012-a061-5461-8718-a6fff64bceff','Chaweng Beach','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Chaweng Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'abc6c687-bde6-5e9e-a315-bdc878f88996','Na Muang Waterfall','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Na Muang Waterfall')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '4ee4737b-3020-5995-bcbc-7ed331a4d1b7','Fisherman’s Village Bophut','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Fisherman’s Village Bophut')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '524e710b-fd60-5237-b9f9-037bc3a1fcf6','MD-PORT-TH-NATHON','Bến Nathon, Koh Samui','TH','Asia/Bangkok',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='TH' AND d.destination_name='Wat Phra Yai' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-NATHON' AND d.destination_name='Wat Phra Yai' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-NATHON' AND d.destination_name='Chaweng Beach' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-NATHON' AND d.destination_name='Na Muang Waterfall' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-NATHON' AND d.destination_name='Fisherman’s Village Bophut' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '65b86cfe-ec72-5b80-93f2-dc131a76e59a','Ao Nang','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Ao Nang')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd4bf0ff4-dc92-5556-92b9-aeab2b35346f','Noppharat Thara Beach','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Noppharat Thara Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '6db7b855-a8e5-5213-a71b-70e7192f697e','Railay Beach','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Railay Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT 'eef22131-2a1d-5708-b59b-dfe4b862afbf','MD-PORT-TH-KRABI','Bến Noppharat Thara, Krabi','TH','Asia/Bangkok',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='TH' AND d.destination_name='Ao Nang' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-KRABI' AND d.destination_name='Ao Nang' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-KRABI' AND d.destination_name='Noppharat Thara Beach' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-TH-KRABI' AND d.destination_name='Railay Beach' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '5db9bfa5-3bc9-52fe-8945-5de13431fb75','Sentosa','SG',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Sentosa')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '6b2c3969-5d06-5a92-8207-69994fc75703','Gardens by the Bay','SG',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Gardens by the Bay')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '18c30baf-1e23-5181-a23c-23adec0a7380','National Gallery Singapore','SG',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('National Gallery Singapore')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '8eb9e5cc-f42a-50ca-becb-43a9a5c60eb2','Singapore Botanic Gardens','SG',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Singapore Botanic Gardens')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '0d60482a-b75e-59f2-bd2a-8ef72027f398','MD-PORT-SG-HARBOURFRONT','Singapore Cruise Centre, HarbourFront','SG','Asia/Singapore',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='SG' AND d.destination_name='Sentosa' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-SG-HARBOURFRONT' AND d.destination_name='Sentosa' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-SG-HARBOURFRONT' AND d.destination_name='Gardens by the Bay' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-SG-HARBOURFRONT' AND d.destination_name='National Gallery Singapore' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-SG-HARBOURFRONT' AND d.destination_name='Singapore Botanic Gardens' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'a279807a-e48b-527b-9130-6ad6a689e2d7','George Town','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('George Town')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '646557fc-d2c9-5eea-9d46-98f58de75c8f','Kek Lok Si Temple','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Kek Lok Si Temple')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'fc18f635-5636-517c-a955-d43dd8d876e9','Penang Hill','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Penang Hill')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '08a3eecd-2ec5-56d1-bd63-8d149c908ec2','Khoo Kongsi','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Khoo Kongsi')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '5fad4af9-61d2-5a3a-b468-12921bef4bba','MD-PORT-MY-PENANG','Swettenham Pier Cruise Terminal','MY','Asia/Kuala_Lumpur',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='MY' AND d.destination_name='George Town' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-PENANG' AND d.destination_name='George Town' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-PENANG' AND d.destination_name='Kek Lok Si Temple' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-PENANG' AND d.destination_name='Penang Hill' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-PENANG' AND d.destination_name='Khoo Kongsi' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '052e84ca-e69d-582f-b99a-99a5c5bf235a','Eagle Square','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Eagle Square')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '62cc3e08-24cc-5d99-818f-73c9e2024d53','Langkawi Sky Bridge','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Langkawi Sky Bridge')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '11b7a0ab-4522-52b2-931d-de292bb8e36d','Pantai Cenang','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Pantai Cenang')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '1e0113c9-8032-52d7-88f0-1f3c95bbd606','Kilim Karst Geoforest Park','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Kilim Karst Geoforest Park')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT 'd0eeb73e-b810-5222-a584-81d61a921aec','MD-PORT-MY-LANGKAWI','Langkawi Cruise Terminal','MY','Asia/Kuala_Lumpur',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='MY' AND d.destination_name='Eagle Square' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-LANGKAWI' AND d.destination_name='Eagle Square' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-LANGKAWI' AND d.destination_name='Langkawi Sky Bridge' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-LANGKAWI' AND d.destination_name='Pantai Cenang' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-LANGKAWI' AND d.destination_name='Kilim Karst Geoforest Park' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '8c4f7968-c46e-5e34-81b9-8602effcaa26','Jonker Street','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Jonker Street')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'c70b04b4-9ded-51ad-9191-0470d3018dc6','Stadthuys','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Stadthuys')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '527a71ad-88cb-5c14-afee-a01a0bc77c38','A Famosa','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('A Famosa')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '13ea065c-51d2-5c04-bee8-fa05b71309ad','MD-PORT-MY-MELAKA','Bến ICQS Melaka','MY','Asia/Kuala_Lumpur',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='MY' AND d.destination_name='Jonker Street' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-MELAKA' AND d.destination_name='Jonker Street' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-MELAKA' AND d.destination_name='Stadthuys' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-MELAKA' AND d.destination_name='A Famosa' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '48b6ca0c-a7a6-5610-a343-54764e47244d','Kota Kinabalu City Mosque','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Kota Kinabalu City Mosque')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '60191fbd-b867-561c-90b0-09154fb6a94b','Tanjung Aru Beach','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Tanjung Aru Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '511f5479-3c51-5be2-aea9-1daa4544ba8e','Sabah State Museum','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Sabah State Museum')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '4a7ba5fd-5067-5776-819f-ff7deb63a932','MD-PORT-MY-KK','Cảng Kota Kinabalu','MY','Asia/Kuching',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='MY' AND d.destination_name='Kota Kinabalu City Mosque' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-KK' AND d.destination_name='Kota Kinabalu City Mosque' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-KK' AND d.destination_name='Tanjung Aru Beach' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-MY-KK' AND d.destination_name='Sabah State Museum' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'effe9071-81e1-5e74-8325-ae9ea0068d46','Ochheuteal Beach','KH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KH' AND lower(destination_name)=lower('Ochheuteal Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '326fc1d2-a213-550a-a48d-55d850f9b6cf','Wat Leu','KH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KH' AND lower(destination_name)=lower('Wat Leu')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '08e9dcd3-aa35-5f5d-bdce-8680bb8f71d4','Ream National Park','KH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KH' AND lower(destination_name)=lower('Ream National Park')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT 'db398fbb-082c-5212-8094-f5a7590bb078','MD-PORT-KH-SIHANOUK','Cảng Sihanoukville','KH','Asia/Phnom_Penh',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='KH' AND d.destination_name='Ochheuteal Beach' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KH-SIHANOUK' AND d.destination_name='Ochheuteal Beach' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KH-SIHANOUK' AND d.destination_name='Wat Leu' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KH-SIHANOUK' AND d.destination_name='Ream National Park' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '6ebe5c17-dcb2-5f52-ae05-0c08d0377a8b','Victoria Peak','HK',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='HK' AND lower(destination_name)=lower('Victoria Peak')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'b687a789-bdc8-576d-819b-f24d6da216d4','Tsim Sha Tsui Promenade','HK',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='HK' AND lower(destination_name)=lower('Tsim Sha Tsui Promenade')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'f8f66d47-278e-5cbf-bfad-98c294ba55c2','Wong Tai Sin Temple','HK',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='HK' AND lower(destination_name)=lower('Wong Tai Sin Temple')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT 'c8f5dad4-cbb4-56ac-9953-04d40b48ddd5','MD-PORT-HK-KAITAK','Kai Tak Cruise Terminal','HK','Asia/Hong_Kong',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='HK' AND d.destination_name='Victoria Peak' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-HK-KAITAK' AND d.destination_name='Victoria Peak' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-HK-KAITAK' AND d.destination_name='Tsim Sha Tsui Promenade' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-HK-KAITAK' AND d.destination_name='Wong Tai Sin Temple' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'b687a789-bdc8-576d-819b-f24d6da216d4','Tsim Sha Tsui Promenade','HK',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='HK' AND lower(destination_name)=lower('Tsim Sha Tsui Promenade')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '6ebe5c17-dcb2-5f52-ae05-0c08d0377a8b','Victoria Peak','HK',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='HK' AND lower(destination_name)=lower('Victoria Peak')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'fd258aea-5d3e-5683-8dfe-89d5be8046f8','Hong Kong Museum of Art','HK',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='HK' AND lower(destination_name)=lower('Hong Kong Museum of Art')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '8eb25c13-1de5-5f78-b815-7d34ead565a5','MD-PORT-HK-OCEAN','Ocean Terminal, Hong Kong','HK','Asia/Hong_Kong',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='HK' AND d.destination_name='Tsim Sha Tsui Promenade' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-HK-OCEAN' AND d.destination_name='Tsim Sha Tsui Promenade' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-HK-OCEAN' AND d.destination_name='Victoria Peak' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-HK-OCEAN' AND d.destination_name='Hong Kong Museum of Art' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '0989bb13-ae7d-54f9-a3fa-c3da72529294','Sanur Beach','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Sanur Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '51ce4da7-7063-5ce1-9695-0e2c65e5dd04','Uluwatu Temple','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Uluwatu Temple')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '39deef27-6b25-5699-aff2-60d3076fcba1','Garuda Wisnu Kencana','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Garuda Wisnu Kencana')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT 'd007e692-18cf-5ad5-9b85-7b29978fee76','MD-PORT-ID-BENOA','Benoa Cruise Terminal','ID','Asia/Makassar',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='ID' AND d.destination_name='Sanur Beach' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-BENOA' AND d.destination_name='Sanur Beach' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-BENOA' AND d.destination_name='Uluwatu Temple' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-BENOA' AND d.destination_name='Garuda Wisnu Kencana' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '1f0f268f-3fff-5135-90e9-bd6bf31c2830','Lawang Sewu','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Lawang Sewu')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '3c4ddbdc-678b-5690-ba65-3fc70d46213d','Kota Lama Semarang','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Kota Lama Semarang')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '833f183b-9d73-5650-925f-81db17f36a13','Sam Poo Kong','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Sam Poo Kong')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT 'c8a73197-f293-5b33-aec7-50800776eb3e','MD-PORT-ID-SEMARANG','Cảng Tanjung Emas, Semarang','ID','Asia/Jakarta',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='ID' AND d.destination_name='Lawang Sewu' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-SEMARANG' AND d.destination_name='Lawang Sewu' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-SEMARANG' AND d.destination_name='Kota Lama Semarang' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-SEMARANG' AND d.destination_name='Sam Poo Kong' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '3ea04d1a-9556-5e75-9927-25e411ee620d','House of Sampoerna','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('House of Sampoerna')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd766ae36-9a12-55e2-8be4-35aa7e017da6','Heroes Monument Surabaya','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Heroes Monument Surabaya')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'bb440ffd-4a7e-5d5e-a3c6-fc4c0ed2bc31','Surabaya Submarine Monument','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Surabaya Submarine Monument')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '97fdb40a-6455-555a-9e0b-3a7390b08b81','MD-PORT-ID-SURABAYA','Cảng Tanjung Perak, Surabaya','ID','Asia/Jakarta',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='ID' AND d.destination_name='House of Sampoerna' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-SURABAYA' AND d.destination_name='House of Sampoerna' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-SURABAYA' AND d.destination_name='Heroes Monument Surabaya' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-SURABAYA' AND d.destination_name='Surabaya Submarine Monument' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '4937813f-3401-5932-85bd-b7cc6a772416','National Monument Jakarta','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('National Monument Jakarta')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd6f30a43-2d6f-5471-931d-a099c55ea565','Kota Tua Jakarta','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Kota Tua Jakarta')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '49a88125-d4eb-5e23-a1eb-9b36a8ed1e52','Istiqlal Mosque','ID',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='ID' AND lower(destination_name)=lower('Istiqlal Mosque')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '0bb9af93-01fb-5280-8f3c-8ce716518b3d','MD-PORT-ID-JAKARTA','Cảng Tanjung Priok, Jakarta','ID','Asia/Jakarta',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='ID' AND d.destination_name='National Monument Jakarta' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-JAKARTA' AND d.destination_name='National Monument Jakarta' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-JAKARTA' AND d.destination_name='Kota Tua Jakarta' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-ID-JAKARTA' AND d.destination_name='Istiqlal Mosque' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '0dad04ab-d043-5e3a-bfa5-b1098439b155','Gamcheon Culture Village','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Gamcheon Culture Village')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'f8b16395-7052-56fb-af52-bde3f7afe637','Jagalchi Market','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Jagalchi Market')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'f54c870a-b4e0-5b87-978c-99cb5b2e48fb','Haeundae Beach','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Haeundae Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '6093dd0d-6608-5fbb-9abb-271b80c760c2','Haedong Yonggungsa','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Haedong Yonggungsa')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '5e074473-7c26-5fd8-84a2-120015ec6d79','MD-PORT-KR-BUSAN','Cảng Busan','KR','Asia/Seoul',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='KR' AND d.destination_name='Gamcheon Culture Village' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-BUSAN' AND d.destination_name='Gamcheon Culture Village' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-BUSAN' AND d.destination_name='Jagalchi Market' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-BUSAN' AND d.destination_name='Haeundae Beach' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-BUSAN' AND d.destination_name='Haedong Yonggungsa' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '59440622-d352-5d82-8e01-70d60be04a54','Dongmun Market','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Dongmun Market')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '5d064a62-0d51-5e92-98c9-ff7dcab7d669','Yongduam Rock','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Yongduam Rock')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'efbfa071-2e88-52bb-b1f6-a076d1961d46','Jeju National Museum','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Jeju National Museum')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '8c5ec531-f3bc-5da2-8ef9-88f8a5403fa8','MD-PORT-KR-JEJU','Cảng Jeju','KR','Asia/Seoul',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='KR' AND d.destination_name='Dongmun Market' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-JEJU' AND d.destination_name='Dongmun Market' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-JEJU' AND d.destination_name='Yongduam Rock' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-JEJU' AND d.destination_name='Jeju National Museum' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '5a50466e-5a3b-5652-9963-3930e10d52ed','Incheon Chinatown','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Incheon Chinatown')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '94a41384-fb5a-5cde-9d0f-af620c80171a','Songdo Central Park','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Songdo Central Park')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '78abfe05-8dbd-50fd-b636-ffffa916402d','Wolmido','KR',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='KR' AND lower(destination_name)=lower('Wolmido')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT 'cf006e0d-95b7-5e20-94fc-7330ba0b7dd6','MD-PORT-KR-INCHEON','Cảng Incheon','KR','Asia/Seoul',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='KR' AND d.destination_name='Incheon Chinatown' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-INCHEON' AND d.destination_name='Incheon Chinatown' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-INCHEON' AND d.destination_name='Songdo Central Park' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-KR-INCHEON' AND d.destination_name='Wolmido' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '11dd2aba-1b34-58fb-8c7b-fbdcb6233cbd','Shuri Castle','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Shuri Castle')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'f009da07-de94-5de7-a702-b98f87854433','Kokusai Dori','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Kokusai Dori')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '91e82603-99c5-5e05-a555-062755d7d39d','Naminoue Shrine','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Naminoue Shrine')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '8f80a5a4-22e1-5b61-aa51-f66cfb4f700c','MD-PORT-JP-NAHA','Naha Cruise Terminal','JP','Asia/Tokyo',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='JP' AND d.destination_name='Shuri Castle' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-NAHA' AND d.destination_name='Shuri Castle' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-NAHA' AND d.destination_name='Kokusai Dori' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-NAHA' AND d.destination_name='Naminoue Shrine' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'a77b913b-1180-5046-bae9-21d5b08ed493','Hiroshima Peace Memorial Park','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Hiroshima Peace Memorial Park')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '65015fcc-90f0-5e4a-b0e9-3bb556a3b14e','Hiroshima Castle','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Hiroshima Castle')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'e755e3aa-3152-5255-8bbd-5bbe5dd34bd5','Shukkeien Garden','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Shukkeien Garden')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '07000143-cb6c-55fb-9f49-0cc5da54f6db','MD-PORT-JP-HIROSHIMA','Hiroshima Cruise Dock','JP','Asia/Tokyo',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='JP' AND d.destination_name='Hiroshima Peace Memorial Park' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-HIROSHIMA' AND d.destination_name='Hiroshima Peace Memorial Park' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-HIROSHIMA' AND d.destination_name='Hiroshima Castle' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-HIROSHIMA' AND d.destination_name='Shukkeien Garden' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'eca3ca82-8725-5198-affa-22dff9842e39','Mount Hakodate','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Mount Hakodate')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '233fa341-2a7e-55c9-b655-85d759126612','Goryokaku Park','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Goryokaku Park')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '97a01777-7848-58db-915d-5643c851a447','Hakodate Morning Market','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Hakodate Morning Market')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT 'eb8960f2-51a6-5fe3-8ac4-92b3d27f07a7','MD-PORT-JP-HAKODATE','Cảng Hakodate','JP','Asia/Tokyo',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='JP' AND d.destination_name='Mount Hakodate' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-HAKODATE' AND d.destination_name='Mount Hakodate' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-HAKODATE' AND d.destination_name='Goryokaku Park' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-HAKODATE' AND d.destination_name='Hakodate Morning Market' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'a162df9a-01e8-5102-aada-80276beefb42','Kenrokuen Garden','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Kenrokuen Garden')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '29c66d9d-fc9a-5203-82ac-c58abbfef138','Kanazawa Castle','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Kanazawa Castle')) ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '1deadc09-b073-553e-8279-3d22467197f0','Higashi Chaya District','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Higashi Chaya District')) ON CONFLICT DO NOTHING;

INSERT INTO "Port" (port_id,port_code,port_name,country_code,time_zone_id,domestic_region,location_type,status,destination_id,description,created_at,updated_at) SELECT '4ba7e0b8-6553-5bde-8da5-338b43e8e7aa','MD-PORT-JP-KANAZAWA','Cảng Kanazawa, Muryoji Pier','JP','Asia/Tokyo',NULL,'PORT','INACTIVE',d.destination_id,'Danh mục cảng/bến thực. Chưa xác minh tọa độ bến, mớn nước, quyền cập tàu. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/',now(),now() FROM "Destination" d WHERE d.country_code='JP' AND d.destination_name='Kenrokuen Garden' ORDER BY d.destination_id LIMIT 1 ON CONFLICT (port_code) DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-KANAZAWA' AND d.destination_name='Kenrokuen Garden' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-KANAZAWA' AND d.destination_name='Kanazawa Castle' ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MD-PORT-JP-KANAZAWA' AND d.destination_name='Higashi Chaya District' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '9f6b1191-9d0e-506c-849e-3118192b40a1','Vịnh Bái Tử Long','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vịnh Bái Tử Long')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCAM' AND d.destination_name='Vịnh Bái Tử Long' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '0c2946cf-c947-525f-8a25-6613969628c8','Đền Cửa Ông','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đền Cửa Ông')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCAM' AND d.destination_name='Đền Cửa Ông' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'b99692ee-985d-576f-829f-0b3aa8d27f30','Suối khoáng Quang Hanh','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Suối khoáng Quang Hanh')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCAM' AND d.destination_name='Suối khoáng Quang Hanh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '2a8f0193-d222-5df2-99a7-66078d8ec570','Vịnh Hạ Long','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vịnh Hạ Long')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNQNH' AND d.destination_name='Vịnh Hạ Long' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '15cddeb2-ba5a-557f-bcea-61d5ee7066e3','Hang Sửng Sốt','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hang Sửng Sốt')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNQNH' AND d.destination_name='Hang Sửng Sốt' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'e8262ed1-d140-5c07-a38b-86daecd0266d','Đảo Ti Tốp','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đảo Ti Tốp')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNQNH' AND d.destination_name='Đảo Ti Tốp' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '9adc1f47-04d4-5f2f-8728-240490c9b7a0','Bảo tàng Quảng Ninh','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bảo tàng Quảng Ninh')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNQNH' AND d.destination_name='Bảo tàng Quảng Ninh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '1d043b29-a9e3-574a-a689-72af59897fe3','Kỳ Co','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Kỳ Co')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNUIH' AND d.destination_name='Kỳ Co' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '6fa7754f-4677-5b5c-9bff-c35b81ca81ef','Eo Gió','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Eo Gió')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNUIH' AND d.destination_name='Eo Gió' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '37a08d36-c861-5523-8e6a-8827117b170a','Hòn Khô','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Khô')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNUIH' AND d.destination_name='Hòn Khô' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '0926990b-92d0-5153-b67f-5cff7890b74f','Tháp Đôi Quy Nhơn','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Tháp Đôi Quy Nhơn')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNUIH' AND d.destination_name='Tháp Đôi Quy Nhơn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '28b7fbee-4579-567e-aa4d-38b2e34b5093','Bãi biển Quy Nhơn','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi biển Quy Nhơn')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNUIH' AND d.destination_name='Bãi biển Quy Nhơn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '1e0251da-db5d-5df5-aab0-52b8544679ab','Ghềnh Ráng Tiên Sa','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Ghềnh Ráng Tiên Sa')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNUIH' AND d.destination_name='Ghềnh Ráng Tiên Sa' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '20e9ad13-f983-554a-b429-e07511ef2548','Bãi Dài Cam Ranh','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi Dài Cam Ranh')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCNA' AND d.destination_name='Bãi Dài Cam Ranh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd9edf015-9d08-542b-b5ad-0f5ad9298cc2','Chùa Từ Vân','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chùa Từ Vân')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCNA' AND d.destination_name='Chùa Từ Vân' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '8a0681c5-c0c8-51ef-b481-131da5a0988e','Tháp Bà Ponagar','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Tháp Bà Ponagar')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCNA' AND d.destination_name='Tháp Bà Ponagar' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '2296c3fc-7896-594c-a34c-ce67c5cbe8de','Hòn Chồng','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Chồng')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCNA' AND d.destination_name='Hòn Chồng' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'ec217f46-e8ee-5509-8445-5a020d321384','Động Phong Nha','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Động Phong Nha')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNDON' AND d.destination_name='Động Phong Nha' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '39b6ef73-bc0b-5a33-b68b-194c255f85be','Động Thiên Đường','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Động Thiên Đường')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNDON' AND d.destination_name='Động Thiên Đường' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '7bcea05a-c804-570f-9d42-93311715a507','Bãi biển Nhật Lệ','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi biển Nhật Lệ')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNDON' AND d.destination_name='Bãi biển Nhật Lệ' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'ce25882e-e608-5937-97e9-1a5f3804234f','Đèo Ngang','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đèo Ngang')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNDON' AND d.destination_name='Đèo Ngang' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '909c0bf7-de77-5bd6-9a29-7d8a0e4a5e81','Bãi biển Cửa Lò','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi biển Cửa Lò')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCAN' AND d.destination_name='Bãi biển Cửa Lò' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'e45aa9b7-627d-57d2-8772-8f1dee730929','Làng Sen','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Làng Sen')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCAN' AND d.destination_name='Làng Sen' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '48d3a92f-05e8-5c70-b4b4-74fc926ac9fa','Quảng trường Hồ Chí Minh Vinh','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Quảng trường Hồ Chí Minh Vinh')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCAN' AND d.destination_name='Quảng trường Hồ Chí Minh Vinh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '48748671-882d-5867-b432-8b2e3b553ff0','Chợ nổi Cái Răng','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chợ nổi Cái Răng')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCTO' AND d.destination_name='Chợ nổi Cái Răng' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'f98114b5-9088-5e85-ad97-a4a00cf22191','Bến Ninh Kiều','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bến Ninh Kiều')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCTO' AND d.destination_name='Bến Ninh Kiều' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '930b8893-6aa4-5a4a-863d-e40780d4d248','Nhà cổ Bình Thủy','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Nhà cổ Bình Thủy')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCTO' AND d.destination_name='Nhà cổ Bình Thủy' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '2a062432-8142-5bf6-a622-4a15e1887e3e','Thiền viện Trúc Lâm Phương Nam','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Thiền viện Trúc Lâm Phương Nam')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCTO' AND d.destination_name='Thiền viện Trúc Lâm Phương Nam' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '5e890ab5-36cf-53a0-9bf9-98ad388409a3','Đất Mũi Cà Mau','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đất Mũi Cà Mau')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCMU' AND d.destination_name='Đất Mũi Cà Mau' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'de0bc5ee-a8b5-560b-804a-2617593ef18a','Vườn quốc gia Mũi Cà Mau','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Vườn quốc gia Mũi Cà Mau')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNCMU' AND d.destination_name='Vườn quốc gia Mũi Cà Mau' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '8d3daa5d-3f7b-5b77-ac78-87a4cdc3c218','Làng Việt Hải','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Làng Việt Hải')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHPH' AND d.destination_name='Làng Việt Hải' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '4afc2d06-d52c-52c9-abb4-0972ea17e1c5','Hang Trung Trang','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hang Trung Trang')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHPH' AND d.destination_name='Hang Trung Trang' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '2360e39e-e84f-526a-8dbb-d70aabcd3289','Bảo tàng Hải Phòng','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bảo tàng Hải Phòng')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHPH' AND d.destination_name='Bảo tàng Hải Phòng' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '67d22ad1-fbdf-5d53-922b-c322077f4eb4','Động Thiên Cung','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Động Thiên Cung')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Động Thiên Cung' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '4298b118-1171-5981-8853-b3fc20d7d577','Làng chài Cửa Vạn','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Làng chài Cửa Vạn')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Làng chài Cửa Vạn' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'e5587017-9b06-58d4-9b9f-5efaf0ba1c28','Núi Bài Thơ','VN','BAC_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Núi Bài Thơ')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHLG' AND d.destination_name='Núi Bài Thơ' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'e26a9df3-f497-5a5f-8027-f3b3d14064d0','Bà Nà Hills','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bà Nà Hills')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Bà Nà Hills' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '77bcd025-8cc9-5619-b840-996f31253089','Cầu Rồng','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Cầu Rồng')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Cầu Rồng' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '212dfc3c-60d5-5a91-a309-0412bbf2fa62','Làng gốm Thanh Hà','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Làng gốm Thanh Hà')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Làng gốm Thanh Hà' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'be3ab71a-0735-5ed4-9ff0-d7375c6a3bcc','Rừng dừa Bảy Mẫu','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Rừng dừa Bảy Mẫu')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNDAD' AND d.destination_name='Rừng dừa Bảy Mẫu' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd1ceff23-ba11-5c7f-b6cc-cfa8be0c3f40','Lăng Tự Đức','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Lăng Tự Đức')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Lăng Tự Đức' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'bf31abe9-5e38-5c91-8ebc-3b45694bd0d7','Chợ Đông Ba','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chợ Đông Ba')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Chợ Đông Ba' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'a190874e-3580-5d11-b80f-d1b3d2353cd5','Đầm Lập An','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đầm Lập An')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Đầm Lập An' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '979e0456-2b50-5292-9ab6-65fe7da8e779','Làng hương Thủy Xuân','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Làng hương Thủy Xuân')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNHUE' AND d.destination_name='Làng hương Thủy Xuân' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '99464508-0eff-5f62-99e7-8d6559545adf','Bãi biển Nha Trang','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bãi biển Nha Trang')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNNHA' AND d.destination_name='Bãi biển Nha Trang' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '1fcf8548-b3d4-54bf-a052-aa40f9781614','Hòn Tằm','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Tằm')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNNHA' AND d.destination_name='Hòn Tằm' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '850f87ee-d283-5034-a26e-a35e4b549f41','Hòn Miễu','VN','TRUNG_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Miễu')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNNHA' AND d.destination_name='Hòn Miễu' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '660f971d-3cc4-5c5c-85ea-dce30c7ba9c1','Bến Nhà Rồng','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Bến Nhà Rồng')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNSGN' AND d.destination_name='Bến Nhà Rồng' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '3098ea7c-89a2-5c95-9b99-0ba5ddea8762','Phố đi bộ Nguyễn Huệ','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Phố đi bộ Nguyễn Huệ')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNSGN' AND d.destination_name='Phố đi bộ Nguyễn Huệ' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '4b9e3e02-bfa6-5a7a-96e6-327602612b48','Chợ Bình Tây','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chợ Bình Tây')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNSGN' AND d.destination_name='Chợ Bình Tây' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '4e2340a6-ed9d-5f2d-ada7-4556dcfe3e56','Tượng Chúa Kitô Vua','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Tượng Chúa Kitô Vua')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNVUT' AND d.destination_name='Tượng Chúa Kitô Vua' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '0c62633e-7df6-5733-ba8f-1f8fac739cff','Hồ Mây','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hồ Mây')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNVUT' AND d.destination_name='Hồ Mây' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '0f9af3ed-bafb-5af4-8ce0-565089cc029c','Đền Dinh Cô','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Đền Dinh Cô')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNVUT' AND d.destination_name='Đền Dinh Cô' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'e0211439-ef5e-5fd6-a152-d9ef075e829a','Hòn Gầm Ghì','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Gầm Ghì')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Hòn Gầm Ghì' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '49d4753c-efdb-5aca-9bf0-a870603ce94d','Hòn Mây Rút Trong','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Mây Rút Trong')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Hòn Mây Rút Trong' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'a178db4e-a9ee-57c0-b1ca-60902d33b1f9','Hòn Xưởng','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Hòn Xưởng')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Hòn Xưởng' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '4a5ac49e-767b-52e6-8cc9-8ce1bd0b653f','Chợ đêm Phú Quốc','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Chợ đêm Phú Quốc')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Chợ đêm Phú Quốc' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'cddc044a-3112-538b-9994-40ef04f953a7','Làng chài Hàm Ninh','VN','NAM_BO','Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://vietnam.travel/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='VN' AND lower(destination_name)=lower('Làng chài Hàm Ninh')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='VNPQC' AND d.destination_name='Làng chài Hàm Ninh' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '40fd09ce-8fca-5796-859a-f68476316a2a','Merlion Park','SG',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Merlion Park')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='SGSIN' AND d.destination_name='Merlion Park' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'b656af87-32c1-51f4-9c17-66405d3a206e','Chinatown Singapore','SG',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Chinatown Singapore')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='SGSIN' AND d.destination_name='Chinatown Singapore' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'b8eafe28-9390-5660-8b2b-4e91c6ae326b','Clarke Quay','SG',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='SG' AND lower(destination_name)=lower('Clarke Quay')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='SGSIN' AND d.destination_name='Clarke Quay' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'fb7d340b-caf8-5b0d-91fa-23365ff73ca6','Nong Nooch Tropical Garden','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Nong Nooch Tropical Garden')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='THBKK' AND d.destination_name='Nong Nooch Tropical Garden' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'f64bc5f3-0d7a-57dd-8214-7beaaab93adf','Pattaya Beach','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Pattaya Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='THBKK' AND d.destination_name='Pattaya Beach' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'ac7f8870-366f-5250-896d-6c866f7d248b','Wat Arun','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Wat Arun')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='THBKK' AND d.destination_name='Wat Arun' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '16808f00-eea5-5cfb-a486-6e08551bb56a','Kata Beach','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Kata Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='THHKT' AND d.destination_name='Kata Beach' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '0bd1e0e5-335a-5d3a-a42e-65a90cad2f79','Karon Beach','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Karon Beach')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='THHKT' AND d.destination_name='Karon Beach' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '0df2baf0-1211-57ce-9700-36128f8b389b','Promthep Cape','TH',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='TH' AND lower(destination_name)=lower('Promthep Cape')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='THHKT' AND d.destination_name='Promthep Cape' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd723a0f5-4c0a-565f-9be7-bb7d3f4a8f7a','Central Market Kuala Lumpur','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Central Market Kuala Lumpur')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MYPKG' AND d.destination_name='Central Market Kuala Lumpur' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '77459614-6282-5e26-a224-9d1c44e3122e','Thean Hou Temple','MY',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='MY' AND lower(destination_name)=lower('Thean Hou Temple')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='MYPKG' AND d.destination_name='Thean Hou Temple' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'b62241dc-46d3-51d6-a126-188fecd3e21a','Minato Mirai','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Minato Mirai')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPYOK' AND d.destination_name='Minato Mirai' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '2e0a6c33-9f82-5e52-9b41-f32dd7b54bcd','Yamashita Park','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Yamashita Park')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPYOK' AND d.destination_name='Yamashita Park' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'c3f6bbaf-8507-5b64-bf11-fed3a842c954','Tokyo Tower','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Tokyo Tower')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPTYO' AND d.destination_name='Tokyo Tower' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '40bc7143-b825-5987-9253-56d115727f3f','Tsukiji Outer Market','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Tsukiji Outer Market')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPTYO' AND d.destination_name='Tsukiji Outer Market' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '6c5dd2dd-8fc1-5e1f-9fa6-46c10328ef55','Nunobiki Herb Gardens','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Nunobiki Herb Gardens')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPKOB' AND d.destination_name='Nunobiki Herb Gardens' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'f54a274b-d507-58c4-bee6-2a01a4c71c6b','Nankinmachi','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Nankinmachi')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPKOB' AND d.destination_name='Nankinmachi' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '9bd80b26-1f85-5fa7-9204-c5f05856a7ee','Shinsekai','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Shinsekai')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPOSA' AND d.destination_name='Shinsekai' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'c935c704-4fff-5100-818e-fbf54afb32dc','Sumiyoshi Taisha','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Sumiyoshi Taisha')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPOSA' AND d.destination_name='Sumiyoshi Taisha' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'a8dbe05e-7b9b-5eb1-b5a3-e366047a62be','Dejima','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Dejima')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPNGS' AND d.destination_name='Dejima' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '41ee572e-1ad4-55e0-9765-c8cec15a1e72','Ōura Church','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Ōura Church')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPNGS' AND d.destination_name='Ōura Church' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT '558cc885-895c-5c1d-ba48-65182aed6408','Canal City Hakata','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Canal City Hakata')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPHKT' AND d.destination_name='Canal City Hakata' ON CONFLICT DO NOTHING;

INSERT INTO "Destination" (destination_id,destination_name,country_code,domestic_region,description,status,created_at,updated_at) SELECT 'd9dcc108-f463-56a9-adbd-e419b056e6e9','Dazaifu Tenmangu','JP',NULL,'Địa điểm tham quan; chưa xác nhận thời gian di chuyển và điều kiện tiếp cận. Nguồn tham khảo https://www.destination-asia.com/cruise/cruise-asia/','ACTIVE',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Destination" WHERE country_code='JP' AND lower(destination_name)=lower('Dazaifu Tenmangu')) ON CONFLICT DO NOTHING;

INSERT INTO "PortDestinationAccess" (port_id,destination_id) SELECT p.port_id,d.destination_id FROM "Port" p JOIN "Destination" d ON p.country_code=d.country_code WHERE p.port_code='JPHKT' AND d.destination_name='Dazaifu Tenmangu' ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'ebde0367-5cee-5f63-87c3-f9524b381a90','Saigontourist Travel','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Hạ Long, Cát Bà, Đà Nẵng, Quy Nhơn, Nha Trang, Côn Đảo, Phú Quốc, TP.HCM. Nguồn: https://www.saigontouristvietnam.com/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Saigontourist Travel')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'ba10051f-303c-5c79-9f31-22a9fc750990','Toan Vinh Tours','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Cái Lân, Chân Mây, Tiên Sa, Phú Mỹ. Nguồn: https://toanvinhtours.com/vietnam-shore-excurions. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Toan Vinh Tours')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'de491701-2a64-5cd8-8ee2-dcfce6248e22','Maika Tours','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Hạ Long, Huế, Đà Nẵng, Nha Trang, TP.HCM, Phú Quốc. Nguồn: https://maikatours.com/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Maika Tours')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'e7288282-5953-5e49-8a9d-54ff2ed0dc9a','Origin Vietnam','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Hạ Long, Huế, Đà Nẵng, Nha Trang, Vũng Tàu, TP.HCM. Nguồn: https://www.originvietnam.com/tours/vietnam-shore-excursions/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Origin Vietnam')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'ccd028f8-88fd-54e9-add7-f1d60db1529b','Go Today Travel','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Hạ Long, Cát Bà, Huế, Hội An, Nha Trang, Phú Mỹ. Nguồn: https://gotoday.com.vn/tour_cat/vietnam-shore-excursions/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Go Today Travel')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT '7e04981a-26cb-5807-9d9f-42c8908e8208','Dong DMC','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Hạ Long, Chân Mây, Tiên Sa, Nha Trang, Phú Mỹ, Phú Quốc. Nguồn: https://dongdmc.com/en/page/vietnam-shore-excursions. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Dong DMC')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'ebc1029f-2fec-556b-bcb0-50a1ceca16e1','365Aplus Travel','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Hạ Long, Chân Mây, Tiên Sa, Cam Ranh, Phú Mỹ. Nguồn: https://365aplustravel.com/vietnam-cruise-ports-shore-excursions-guide. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('365Aplus Travel')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'ea2c206b-fe86-5152-afcc-78e64525ae7e','Cat Ba Ventures','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Cát Bà, Lan Hạ, Việt Hải. Nguồn: https://www.catbaventures.com/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Cat Ba Ventures')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'b5f7380b-1256-5895-98d7-1b5dccda5639','Cat Ba Beyond','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Cát Bà, Vườn quốc gia Cát Bà. Nguồn: https://www.catbabeyond.vn/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Cat Ba Beyond')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT '176541ef-fdc7-5506-943c-dc86b37fee80','Quy Nhon Tourist','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Quy Nhơn, Kỳ Co, Eo Gió. Nguồn: https://quynhontourist.com.vn/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Quy Nhon Tourist')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT '86e7b364-dcd3-508b-83d3-653c6e2b51ba','Cỏ Travel','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Quy Nhơn, Kỳ Co, Eo Gió. Nguồn: https://www.cotravelquynhon.vn/tour/kyco-eogio. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Cỏ Travel')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT '5f4e9f64-547e-5213-9974-6c7a7b2c5448','John’s Tours Phú Quốc','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Phú Quốc, Hòn Gầm Ghì, Hòn Mây Rút Trong, Hòn Xưởng. Nguồn: https://phuquoctrip.com/en/daily-tour. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('John’s Tours Phú Quốc')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT '887f24a7-6f57-57f4-9045-7ae6473ee5c6','Con Dao Explorer','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Côn Đảo. Nguồn: https://condaoexplorer.com/en/contact. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Con Dao Explorer')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT '794c7856-872c-5211-98c1-6e0f241d6f42','Hue City Tour','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Huế. Nguồn: https://huecitytour.com/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Hue City Tour')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'f0290027-bcbb-5c9a-b020-4d7c44e0617f','Destination Asia','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Việt Nam, Thái Lan, Singapore, Malaysia, Nhật Bản, Hàn Quốc, Hong Kong, Indonesia, Campuchia. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Destination Asia')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT '5d7d5369-4e06-5351-9368-560019e67638','Oxalis Adventure','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Phong Nha - Kẻ Bàng, tour mạo hiểm; không mặc định phù hợp thời gian ghé cảng. Nguồn: https://oxalisadventure.com/vi/tour. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Oxalis Adventure')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT 'e8fe3faf-f3d5-539b-8524-dfd72a0984fc','Vietnam OpenTour','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Hạ Long, Cát Bà, Tuần Châu. Nguồn: https://www.vietnamopentour.com.vn/page/about-us Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Vietnam OpenTour')) ON CONFLICT DO NOTHING;

INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,contact_name,contact_phone,contact_email,notes,status,verification_status,created_at,updated_at) SELECT '2c5d2d12-959c-5812-b18a-7c8669af53e2','Vietnam Shore Excursions (vietnamshorex.com)','TOUR_OPERATOR','Chưa xác minh đầu mối',NULL,NULL,'Phạm vi công bố: Hạ Long, Đà Nẵng, Huế, Nha Trang, TP.HCM. Nguồn: https://vietnamshorex.com/. Chưa thẩm định pháp nhân, hợp đồng, năng lực hoặc đầu mối cá nhân.','INACTIVE','PENDING',now(),now() WHERE NOT EXISTS (SELECT 1 FROM "Supplier" WHERE lower(supplier_name)=lower('Vietnam Shore Excursions (vietnamshorex.com)')) ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '4d3570d4-d663-5483-9a25-77ad59807ce7','MD-EX-001','Tham quan vịnh bằng tàu địa phương',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Vịnh Hạ Long','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://toanvinhtours.com/vietnam-shore-excurions. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Toan Vinh Tours'
WHERE p.port_code='VNHLG' AND d.destination_name='Vịnh Hạ Long' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-001') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '097e9a7e-3d06-5f84-8be9-2c19fd27d41f','MD-EX-002','Khám phá hang động',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Hang Sửng Sốt','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://maikatours.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Maika Tours'
WHERE p.port_code='VNHLG' AND d.destination_name='Hang Sửng Sốt' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-002') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'fba6e897-0c8b-539b-b60e-76cd66e36bf0','MD-EX-003','Tham quan di sản vịnh Hạ Long',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Vịnh Hạ Long','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://toanvinhtours.com/vietnam-shore-excurions. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Toan Vinh Tours'
WHERE p.port_code='VNQNH' AND d.destination_name='Vịnh Hạ Long' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-003') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '93ea5d54-4d4b-55ac-b3e4-1e399d50b126','MD-EX-004','Chèo kayak và ngắm cảnh vịnh',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Vịnh Lan Hạ','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.catbaventures.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Cat Ba Ventures'
WHERE p.port_code='VNHPH' AND d.destination_name='Vịnh Lan Hạ' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-004') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '740cc764-a050-53d4-abe2-310136813397','MD-EX-005','Trải nghiệm làng Việt Hải',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Làng Việt Hải','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.catbaventures.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Cat Ba Ventures'
WHERE p.port_code='VNHPH' AND d.destination_name='Làng Việt Hải' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-005') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'f5ff3d1e-a2b6-5e29-b37b-8451d43c22f4','MD-EX-006','Trekking rừng quốc gia',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Vườn quốc gia Cát Bà','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.catbabeyond.vn/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Cat Ba Beyond'
WHERE p.port_code='VNHPH' AND d.destination_name='Vườn quốc gia Cát Bà' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-006') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '6f8ae1c6-872c-524f-b30e-25eafb87f91e','MD-EX-007','Đi bộ khám phá phố cổ',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Phố cổ Hội An','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://vietnamshorex.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Vietnam Shore Excursions (vietnamshorex.com)'
WHERE p.port_code='VNDAD' AND d.destination_name='Phố cổ Hội An' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-007') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '0716aec6-ce7f-53d3-9e95-7d030cea0b76','MD-EX-008','Tham quan danh thắng Ngũ Hành Sơn',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Ngũ Hành Sơn','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://toanvinhtours.com/vietnam-shore-excurions. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Toan Vinh Tours'
WHERE p.port_code='VNDAD' AND d.destination_name='Ngũ Hành Sơn' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-008') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'f505b57c-0e7b-5c49-b46f-489c5cfc9903','MD-EX-009','Tham quan Bà Nà và Cầu Vàng',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Bà Nà Hills','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.saigontouristvietnam.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Saigontourist Travel'
WHERE p.port_code='VNDAD' AND d.destination_name='Bà Nà Hills' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-009') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '16782865-c6c3-58cc-b30b-8217de828b54','MD-EX-010','Khám phá di sản cung đình',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Đại Nội Huế','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://huecitytour.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Hue City Tour'
WHERE p.port_code='VNHUE' AND d.destination_name='Đại Nội Huế' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-010') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'bb23ac26-3059-5d4e-ae5f-d0de8969800f','MD-EX-011','Tham quan chùa Thiên Mụ',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Chùa Thiên Mụ','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://maikatours.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Maika Tours'
WHERE p.port_code='VNHUE' AND d.destination_name='Chùa Thiên Mụ' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-011') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'd256c495-00e0-5eb7-bd61-768a57c6b8de','MD-EX-012','Tham quan lăng tẩm Huế',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Lăng Khải Định','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://huecitytour.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Hue City Tour'
WHERE p.port_code='VNHUE' AND d.destination_name='Lăng Khải Định' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-012') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'dc44b3f3-78f3-5385-92a0-7803c53fa18a','MD-EX-013','Tham quan bãi biển Kỳ Co',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Kỳ Co','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://quynhontourist.com.vn/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Quy Nhon Tourist'
WHERE p.port_code='VNUIH' AND d.destination_name='Kỳ Co' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-013') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'a2ff6d9d-9e9e-59bf-a593-584e41dd7a54','MD-EX-014','Ngắm cảnh Eo Gió',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Eo Gió','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.cotravelquynhon.vn/tour/kyco-eogio. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Cỏ Travel'
WHERE p.port_code='VNUIH' AND d.destination_name='Eo Gió' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-014') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'eaab5ca5-c1d4-559f-8a5c-474a672b75fc','MD-EX-015','Khám phá văn hóa Chăm',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Tháp Bà Ponagar','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://365aplustravel.com/vietnam-cruise-ports-shore-excursions-guide. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='365Aplus Travel'
WHERE p.port_code='VNCNA' AND d.destination_name='Tháp Bà Ponagar' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-015') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'a2bd84e9-ebd2-5557-82fa-144270fa811a','MD-EX-016','Khám phá biển đảo Nha Trang',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Hòn Mun','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://vietnamshorex.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Vietnam Shore Excursions (vietnamshorex.com)'
WHERE p.port_code='VNNHA' AND d.destination_name='Hòn Mun' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-016') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '4c395bca-1565-55c5-a00f-479afa644b5c','MD-EX-017','Tham quan tháp Chăm',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Tháp Bà Ponagar','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://maikatours.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Maika Tours'
WHERE p.port_code='VNNHA' AND d.destination_name='Tháp Bà Ponagar' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-017') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '385de189-5903-57da-ad7a-6229400e8938','MD-EX-018','Khám phá lịch sử thành phố',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Dinh Độc Lập','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.saigontouristvietnam.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Saigontourist Travel'
WHERE p.port_code='VNSGN' AND d.destination_name='Dinh Độc Lập' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-018') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'cbdd9411-9124-50c5-8f82-4c048b0a53f5','MD-EX-019','Tham quan địa đạo Củ Chi',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Địa đạo Củ Chi','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://maikatours.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Maika Tours'
WHERE p.port_code='VNSGN' AND d.destination_name='Địa đạo Củ Chi' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-019') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '4a583aad-a124-5f9f-b7dd-4c219268b060','MD-EX-020','Tham quan trung tâm TP.HCM',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Dinh Độc Lập','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://toanvinhtours.com/vietnam-shore-excurions. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Toan Vinh Tours'
WHERE p.port_code='VNVUT' AND d.destination_name='Dinh Độc Lập' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-020') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '6e703ac8-f240-5e89-9052-6e9e44633f29','MD-EX-021','Lặn ngắm san hô có hướng dẫn',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Hòn Gầm Ghì','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://phuquoctrip.com/en/daily-tour. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='John’s Tours Phú Quốc'
WHERE p.port_code='VNPQC' AND d.destination_name='Hòn Gầm Ghì' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-021') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'f7434f27-bca6-5e25-ba3f-46648e887592','MD-EX-022','Trải nghiệm biển đảo',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Hòn Mây Rút Trong','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://phuquoctrip.com/en/daily-tour. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='John’s Tours Phú Quốc'
WHERE p.port_code='VNPQC' AND d.destination_name='Hòn Mây Rút Trong' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-022') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '820340a6-d6c6-5ee2-8d19-96581cf3e2c6','MD-EX-023','Tham quan đảo và ngắm cảnh',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Hòn Xưởng','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://phuquoctrip.com/en/daily-tour. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='John’s Tours Phú Quốc'
WHERE p.port_code='VNPQC' AND d.destination_name='Hòn Xưởng' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-023') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '3e2cef92-d9b1-5b93-8ae3-aee48eeef1fc','MD-EX-024','Tham quan bãi biển Phú Quốc',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Bãi Sao','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://maikatours.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Maika Tours'
WHERE p.port_code='VNPQC' AND d.destination_name='Bãi Sao' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-024') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'afe13cbf-af99-55d3-b11d-6b85ba91b898','MD-EX-025','Khám phá lịch sử Côn Đảo',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Bảo tàng Côn Đảo','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://condaoexplorer.com/en/contact. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Con Dao Explorer'
WHERE p.port_code='MD-PORT-VN-BENDAM' AND d.destination_name='Bảo tàng Côn Đảo' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-025') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '1091c50d-7ea4-5e0a-99b3-c268b37ac84a','MD-EX-026','Trải nghiệm thiên nhiên Côn Đảo',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Vườn quốc gia Côn Đảo','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://condaoexplorer.com/en/contact. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Con Dao Explorer'
WHERE p.port_code='MD-PORT-VN-BENDAM' AND d.destination_name='Vườn quốc gia Côn Đảo' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-026') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '8a0bc5e3-f4f9-5662-9c9c-0f2c23fccfed','MD-EX-027','Khám phá chợ và ẩm thực địa phương',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Chợ Bến Thành','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.saigontouristvietnam.com/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Saigontourist Travel'
WHERE p.port_code='MD-PORT-VN-SAIGON' AND d.destination_name='Chợ Bến Thành' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-027') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '1ed50466-eba3-503f-a02d-a79a2524e965','MD-EX-028','Tham quan đảo Sentosa',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Sentosa','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Destination Asia'
WHERE p.port_code='MD-PORT-SG-HARBOURFRONT' AND d.destination_name='Sentosa' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-028') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'a7743cb7-03c0-576e-8bac-874fe65a8f6a','MD-EX-029','Đi bộ khám phá phố di sản',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','George Town','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Destination Asia'
WHERE p.port_code='MD-PORT-MY-PENANG' AND d.destination_name='George Town' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-029') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'ec244ce4-5f18-512c-80f5-2da1b5367a54','MD-EX-030','Tham quan chùa trên Koh Samui',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Wat Phra Yai','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Destination Asia'
WHERE p.port_code='MD-PORT-TH-NATHON' AND d.destination_name='Wat Phra Yai' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-030') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT 'ec079c28-a994-57dd-b0dd-f1b9c88a2a82','MD-EX-031','Khám phá Hong Kong',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Victoria Peak','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Destination Asia'
WHERE p.port_code='MD-PORT-HK-KAITAK' AND d.destination_name='Victoria Peak' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-031') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '56a74bde-9716-5fcb-8273-3cdb1730e9f0','MD-EX-032','Tham quan đền Uluwatu',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Uluwatu Temple','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Destination Asia'
WHERE p.port_code='MD-PORT-ID-BENOA' AND d.destination_name='Uluwatu Temple' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-032') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '4218131b-9dd8-58ab-9395-ee3a7b1eb650','MD-EX-033','Tham quan làng văn hóa',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Gamcheon Culture Village','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Destination Asia'
WHERE p.port_code='MD-PORT-KR-BUSAN' AND d.destination_name='Gamcheon Culture Village' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-033') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '611e0289-21fa-5f89-b78f-078264e13fca','MD-EX-034','Khám phá phố thương mại Naha',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Kokusai Dori','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Destination Asia'
WHERE p.port_code='MD-PORT-JP-NAHA' AND d.destination_name='Kokusai Dori' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-034') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,port_id,destination_id,supplier_id,meeting_point,location_text,notes,status,currency_code,created_at,updated_at)
SELECT '2b405f89-f9de-56af-bad4-88e56ef54cd7','MD-EX-035','Tham quan chùa Wat Leu',p.port_id,d.destination_id,s.supplier_id,'Chưa xác nhận điểm tập trung','Wat Leu','Ý tưởng chương trình dựa trên phạm vi công bố của nhà cung cấp, không phải tour đã đặt hoặc giá chào bán. Nguồn: https://www.destination-asia.com/cruise/cruise-asia/. Cần xác nhận lịch, điểm tập trung, giá, sức chứa và an toàn trước sử dụng.','PLANNED','VND',now(),now()
FROM "Port" p JOIN "PortDestinationAccess" a ON a.port_id=p.port_id JOIN "Destination" d ON d.destination_id=a.destination_id JOIN "Supplier" s ON s.supplier_name='Destination Asia'
WHERE p.port_code='MD-PORT-KH-SIHANOUK' AND d.destination_name='Wat Leu' AND NOT EXISTS(SELECT 1 FROM "ShoreExcursion" WHERE excursion_code='MD-EX-035') ORDER BY d.destination_id,s.supplier_id LIMIT 1 ON CONFLICT DO NOTHING;

-- Synthetic roster: not actual hired personnel; never use as credentials or assignments.
INSERT INTO "OperationalSeedEmployee" (employee_code,full_name,department,position,proposed_role,proposed_email,status) VALUES
('MD-EMP-0001','Nguyễn Quốc Nga','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0001@example.invalid','DRAFT'),
('MD-EMP-0002','Huỳnh Văn Sơn','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0002@example.invalid','DRAFT'),
('MD-EMP-0003','Đặng Hữu Hương','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0003@example.invalid','DRAFT'),
('MD-EMP-0004','Phan Anh Bình','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0004@example.invalid','DRAFT'),
('MD-EMP-0005','Lê Gia Hùng','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0005@example.invalid','DRAFT'),
('MD-EMP-0006','Trần Ngọc Quỳnh','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0006@example.invalid','DRAFT'),
('MD-EMP-0007','Lê Phương Thảo','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0007@example.invalid','DRAFT'),
('MD-EMP-0008','Nguyễn Hoài Dũng','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0008@example.invalid','DRAFT'),
('MD-EMP-0009','Vũ Hoài Trang','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0009@example.invalid','DRAFT'),
('MD-EMP-0010','Nguyễn Ngọc Tú','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0010@example.invalid','DRAFT'),
('MD-EMP-0011','Hồ Văn Bình','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0011@example.invalid','DRAFT'),
('MD-EMP-0012','Ngô Khánh An','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0012@example.invalid','DRAFT'),
('MD-EMP-0013','Lý Anh Yến','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0013@example.invalid','DRAFT'),
('MD-EMP-0014','Đặng Hoài Bình','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0014@example.invalid','DRAFT'),
('MD-EMP-0015','Phan Phương Chi','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0015@example.invalid','DRAFT'),
('MD-EMP-0016','Đỗ Gia Thảo','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0016@example.invalid','DRAFT'),
('MD-EMP-0017','Vũ Hoài Chi','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0017@example.invalid','DRAFT'),
('MD-EMP-0018','Nguyễn Phương Uyên','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0018@example.invalid','DRAFT'),
('MD-EMP-0019','Huỳnh Phương Thảo','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0019@example.invalid','DRAFT'),
('MD-EMP-0020','Bùi Hoài Hà','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0020@example.invalid','DRAFT'),
('MD-EMP-0021','Hồ Hữu Nam','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0021@example.invalid','DRAFT'),
('MD-EMP-0022','Võ Thanh An','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0022@example.invalid','DRAFT'),
('MD-EMP-0023','Trần Thanh Phong','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0023@example.invalid','DRAFT'),
('MD-EMP-0024','Hoàng Ngọc Bình','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0024@example.invalid','DRAFT'),
('MD-EMP-0025','Dương Anh Nhung','Nhà hàng','Nhân viên phục vụ','ONBOARD_STAFF','md-emp-0025@example.invalid','DRAFT'),
('MD-EMP-0026','Lý Minh Thảo','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0026@example.invalid','DRAFT'),
('MD-EMP-0027','Phan Gia Linh','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0027@example.invalid','DRAFT'),
('MD-EMP-0028','Phan Thanh Hạnh','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0028@example.invalid','DRAFT'),
('MD-EMP-0029','Ngô Hữu Mai','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0029@example.invalid','DRAFT'),
('MD-EMP-0030','Phan Anh An','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0030@example.invalid','DRAFT'),
('MD-EMP-0031','Huỳnh Đức Linh','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0031@example.invalid','DRAFT'),
('MD-EMP-0032','Vũ Khánh Chi','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0032@example.invalid','DRAFT'),
('MD-EMP-0033','Dương Đức Yến','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0033@example.invalid','DRAFT'),
('MD-EMP-0034','Bùi Minh Nga','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0034@example.invalid','DRAFT'),
('MD-EMP-0035','Nguyễn Đức Tú','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0035@example.invalid','DRAFT'),
('MD-EMP-0036','Hồ Khánh Nhung','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0036@example.invalid','DRAFT'),
('MD-EMP-0037','Huỳnh Ngọc Phong','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0037@example.invalid','DRAFT'),
('MD-EMP-0038','Ngô Thanh Khang','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0038@example.invalid','DRAFT'),
('MD-EMP-0039','Hoàng Thanh Sơn','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0039@example.invalid','DRAFT'),
('MD-EMP-0040','Huỳnh Quốc Trung','Bếp','Nhân viên bếp','ONBOARD_STAFF','md-emp-0040@example.invalid','DRAFT'),
('MD-EMP-0041','Hồ Thị Hiếu','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0041@example.invalid','DRAFT'),
('MD-EMP-0042','Trần Hữu Mai','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0042@example.invalid','DRAFT'),
('MD-EMP-0043','Hồ Thanh Trí','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0043@example.invalid','DRAFT'),
('MD-EMP-0044','Bùi Thanh Nga','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0044@example.invalid','DRAFT'),
('MD-EMP-0045','Đặng Thanh Nam','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0045@example.invalid','DRAFT'),
('MD-EMP-0046','Dương Thanh Nhung','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0046@example.invalid','DRAFT'),
('MD-EMP-0047','Ngô Hữu Hiếu','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0047@example.invalid','DRAFT'),
('MD-EMP-0048','Nguyễn Văn Hiếu','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0048@example.invalid','DRAFT'),
('MD-EMP-0049','Hoàng Gia Phong','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0049@example.invalid','DRAFT'),
('MD-EMP-0050','Dương Minh Nam','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0050@example.invalid','DRAFT'),
('MD-EMP-0051','Võ Quốc Hiếu','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0051@example.invalid','DRAFT'),
('MD-EMP-0052','Đỗ Quốc Thảo','Bar và đồ uống','Nhân viên pha chế','ONBOARD_STAFF','md-emp-0052@example.invalid','DRAFT'),
('MD-EMP-0053','Ngô Gia Sơn','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0053@example.invalid','DRAFT'),
('MD-EMP-0054','Huỳnh Văn Hương','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0054@example.invalid','DRAFT'),
('MD-EMP-0055','Vũ Thanh An','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0055@example.invalid','DRAFT'),
('MD-EMP-0056','Dương Ngọc An','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0056@example.invalid','DRAFT'),
('MD-EMP-0057','Lý Gia Thảo','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0057@example.invalid','DRAFT'),
('MD-EMP-0058','Hoàng Gia Bình','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0058@example.invalid','DRAFT'),
('MD-EMP-0059','Hồ Hoài Yến','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0059@example.invalid','DRAFT'),
('MD-EMP-0060','Trần Đức Trí','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0060@example.invalid','DRAFT'),
('MD-EMP-0061','Vũ Thị Mai','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0061@example.invalid','DRAFT'),
('MD-EMP-0062','Vũ Ngọc Việt','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0062@example.invalid','DRAFT'),
('MD-EMP-0063','Nguyễn Ngọc Vy','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0063@example.invalid','DRAFT'),
('MD-EMP-0064','Hồ Minh Trí','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0064@example.invalid','DRAFT'),
('MD-EMP-0065','Hoàng Hoài Linh','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0065@example.invalid','DRAFT'),
('MD-EMP-0066','Hồ Quốc Chi','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0066@example.invalid','DRAFT'),
('MD-EMP-0067','Phan Khánh Quỳnh','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0067@example.invalid','DRAFT'),
('MD-EMP-0068','Võ Gia Hiếu','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0068@example.invalid','DRAFT'),
('MD-EMP-0069','Dương Thị Vy','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0069@example.invalid','DRAFT'),
('MD-EMP-0070','Trần Hữu An','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0070@example.invalid','DRAFT'),
('MD-EMP-0071','Lê Văn Hải','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0071@example.invalid','DRAFT'),
('MD-EMP-0072','Võ Khánh Hải','Buồng phòng','Nhân viên buồng phòng','ONBOARD_STAFF','md-emp-0072@example.invalid','DRAFT'),
('MD-EMP-0073','Hồ Hoài Hạnh','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0073@example.invalid','DRAFT'),
('MD-EMP-0074','Hồ Minh Nhung','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0074@example.invalid','DRAFT'),
('MD-EMP-0075','Bùi Đức Dũng','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0075@example.invalid','DRAFT'),
('MD-EMP-0076','Nguyễn Gia Tâm','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0076@example.invalid','DRAFT'),
('MD-EMP-0077','Bùi Hoài Quỳnh','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0077@example.invalid','DRAFT'),
('MD-EMP-0078','Đỗ Phương Khôi','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0078@example.invalid','DRAFT'),
('MD-EMP-0079','Đỗ Hoài Linh','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0079@example.invalid','DRAFT'),
('MD-EMP-0080','Lý Ngọc An','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0080@example.invalid','DRAFT'),
('MD-EMP-0081','Vũ Gia Trung','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0081@example.invalid','DRAFT'),
('MD-EMP-0082','Hoàng Thị Giang','Lễ tân','Nhân viên lễ tân','ONBOARD_STAFF','md-emp-0082@example.invalid','DRAFT'),
('MD-EMP-0083','Lê Ngọc Thảo','Spa','Kỹ thuật viên spa','ONBOARD_STAFF','md-emp-0083@example.invalid','DRAFT'),
('MD-EMP-0084','Vũ Văn Uyên','Spa','Kỹ thuật viên spa','ONBOARD_STAFF','md-emp-0084@example.invalid','DRAFT'),
('MD-EMP-0085','Đặng Thị Hạnh','Spa','Kỹ thuật viên spa','ONBOARD_STAFF','md-emp-0085@example.invalid','DRAFT'),
('MD-EMP-0086','Đỗ Minh Trang','Spa','Kỹ thuật viên spa','ONBOARD_STAFF','md-emp-0086@example.invalid','DRAFT'),
('MD-EMP-0087','Nguyễn Khánh Tú','Spa','Kỹ thuật viên spa','ONBOARD_STAFF','md-emp-0087@example.invalid','DRAFT'),
('MD-EMP-0088','Phạm Hoài Trí','Spa','Kỹ thuật viên spa','ONBOARD_STAFF','md-emp-0088@example.invalid','DRAFT'),
('MD-EMP-0089','Vũ Quốc Nam','Spa','Kỹ thuật viên spa','ONBOARD_STAFF','md-emp-0089@example.invalid','DRAFT'),
('MD-EMP-0090','Dương Hoài Hiếu','Spa','Kỹ thuật viên spa','ONBOARD_STAFF','md-emp-0090@example.invalid','DRAFT'),
('MD-EMP-0091','Nguyễn Anh Linh','Giải trí','Điều phối hoạt động','ONBOARD_STAFF','md-emp-0091@example.invalid','DRAFT'),
('MD-EMP-0092','Trần Thị Phúc','Giải trí','Điều phối hoạt động','ONBOARD_STAFF','md-emp-0092@example.invalid','DRAFT'),
('MD-EMP-0093','Huỳnh Thanh Lan','Giải trí','Điều phối hoạt động','ONBOARD_STAFF','md-emp-0093@example.invalid','DRAFT'),
('MD-EMP-0094','Đỗ Khánh Nhung','Giải trí','Điều phối hoạt động','ONBOARD_STAFF','md-emp-0094@example.invalid','DRAFT'),
('MD-EMP-0095','Đặng Khánh Hạnh','Giải trí','Điều phối hoạt động','ONBOARD_STAFF','md-emp-0095@example.invalid','DRAFT'),
('MD-EMP-0096','Trần Anh Trung','Giải trí','Điều phối hoạt động','ONBOARD_STAFF','md-emp-0096@example.invalid','DRAFT'),
('MD-EMP-0097','Dương Thanh Linh','Giải trí','Điều phối hoạt động','ONBOARD_STAFF','md-emp-0097@example.invalid','DRAFT'),
('MD-EMP-0098','Dương Hữu Phong','Giải trí','Điều phối hoạt động','ONBOARD_STAFF','md-emp-0098@example.invalid','DRAFT'),
('MD-EMP-0099','Võ Quốc Nga','Kỹ thuật','Nhân viên kỹ thuật','ONBOARD_STAFF','md-emp-0099@example.invalid','DRAFT'),
('MD-EMP-0100','Nguyễn Quốc Nhung','Kỹ thuật','Nhân viên kỹ thuật','ONBOARD_STAFF','md-emp-0100@example.invalid','DRAFT'),
('MD-EMP-0101','Đỗ Văn Quỳnh','Kỹ thuật','Nhân viên kỹ thuật','ONBOARD_STAFF','md-emp-0101@example.invalid','DRAFT'),
('MD-EMP-0102','Ngô Hoài Hải','Kỹ thuật','Nhân viên kỹ thuật','ONBOARD_STAFF','md-emp-0102@example.invalid','DRAFT'),
('MD-EMP-0103','Nguyễn Phương Quỳnh','Kỹ thuật','Nhân viên kỹ thuật','ONBOARD_STAFF','md-emp-0103@example.invalid','DRAFT'),
('MD-EMP-0104','Lý Hoài Hải','Kỹ thuật','Nhân viên kỹ thuật','ONBOARD_STAFF','md-emp-0104@example.invalid','DRAFT'),
('MD-EMP-0105','Bùi Anh Uyên','Kỹ thuật','Nhân viên kỹ thuật','ONBOARD_STAFF','md-emp-0105@example.invalid','DRAFT'),
('MD-EMP-0106','Võ Minh Long','An toàn','Nhân viên an toàn','ONBOARD_STAFF','md-emp-0106@example.invalid','DRAFT'),
('MD-EMP-0107','Hoàng Gia Mai','An toàn','Nhân viên an toàn','ONBOARD_STAFF','md-emp-0107@example.invalid','DRAFT'),
('MD-EMP-0108','Lý Phương Hùng','An toàn','Nhân viên an toàn','ONBOARD_STAFF','md-emp-0108@example.invalid','DRAFT'),
('MD-EMP-0109','Đỗ Anh Khang','An toàn','Nhân viên an toàn','ONBOARD_STAFF','md-emp-0109@example.invalid','DRAFT'),
('MD-EMP-0110','Dương Thanh Việt','An toàn','Nhân viên an toàn','ONBOARD_STAFF','md-emp-0110@example.invalid','DRAFT'),
('MD-EMP-0111','Nguyễn Thị Hùng','Giặt ủi','Nhân viên giặt ủi','ONBOARD_STAFF','md-emp-0111@example.invalid','DRAFT'),
('MD-EMP-0112','Phan Văn Thảo','Giặt ủi','Nhân viên giặt ủi','ONBOARD_STAFF','md-emp-0112@example.invalid','DRAFT'),
('MD-EMP-0113','Dương Văn Lan','Giặt ủi','Nhân viên giặt ủi','ONBOARD_STAFF','md-emp-0113@example.invalid','DRAFT'),
('MD-EMP-0114','Huỳnh Hữu Phúc','Giặt ủi','Nhân viên giặt ủi','ONBOARD_STAFF','md-emp-0114@example.invalid','DRAFT'),
('MD-EMP-0115','Ngô Minh Mai','Giặt ủi','Nhân viên giặt ủi','ONBOARD_STAFF','md-emp-0115@example.invalid','DRAFT'),
('MD-EMP-0116','Nguyễn Quốc Trí','Điều phối tour','Nhân viên hỗ trợ tour','ONBOARD_STAFF','md-emp-0116@example.invalid','DRAFT'),
('MD-EMP-0117','Hoàng Minh Trí','Điều phối tour','Nhân viên hỗ trợ tour','ONBOARD_STAFF','md-emp-0117@example.invalid','DRAFT'),
('MD-EMP-0118','Võ Văn Quỳnh','Điều phối tour','Nhân viên hỗ trợ tour','ONBOARD_STAFF','md-emp-0118@example.invalid','DRAFT'),
('MD-EMP-0119','Phan Đức Phúc','Điều phối tour','Nhân viên hỗ trợ tour','ONBOARD_STAFF','md-emp-0119@example.invalid','DRAFT'),
('MD-EMP-0120','Võ Ngọc Trung','Điều phối tour','Nhân viên hỗ trợ tour','ONBOARD_STAFF','md-emp-0120@example.invalid','DRAFT')
ON CONFLICT (employee_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at) SELECT '968d1771-3b53-573f-bbf3-a3332c2dfe43','MD-SVC-029','Bữa tối gọi món','À la carte dinner — cần duyệt điều kiện cung cấp',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT(service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at) SELECT '8e3dc8a8-6708-5787-8033-a7a9cb2fab35','MD-SVC-030','Bữa ăn chay theo yêu cầu','Vegetarian meal — cần duyệt điều kiện cung cấp',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT(service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at) SELECT '57166f87-2f04-5c38-8137-901e49f5073a','MD-SVC-031','Bữa ăn theo dị ứng thực phẩm','Allergy-aware meal — cần duyệt điều kiện cung cấp',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT(service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at) SELECT '1a772e6e-6027-5f2c-8167-f880daa70982','MD-SVC-032','Bữa ăn trẻ em','Kids meal — cần duyệt điều kiện cung cấp',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-DINING' ON CONFLICT(service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at) SELECT 'e102a883-27e5-5adf-96ee-ec3944c4cfc9','MD-SVC-033','Hỗ trợ khách hạn chế vận động','Accessibility assistance — cần duyệt điều kiện cung cấp',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-GUEST' ON CONFLICT(service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at) SELECT '628b85de-949d-521a-88be-50b9947e5ecf','MD-SVC-034','Hỗ trợ thất lạc hành lý','Lost luggage assistance — cần duyệt điều kiện cung cấp',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-GUEST' ON CONFLICT(service_code) DO NOTHING;

INSERT INTO "Service" (service_id,service_code,service_name,description,service_type,service_category_id,currency_code,status,requires_staff,can_sell_independently,can_buy_pre_cruise,can_buy_onboard,created_at,updated_at) SELECT '6cd0fa83-106e-505f-894c-100a51f267ba','MD-SVC-035','Thông tin điểm đến','Destination information — cần duyệt điều kiện cung cấp',category_code,service_category_id,'VND','INACTIVE',true,false,false,false,now(),now() FROM "ServiceCategory" WHERE category_code='MD-GUEST' ON CONFLICT(service_code) DO NOTHING;

-- Fail atomically if expected baseline ports or key new rows are missing.
DO $$
BEGIN
 IF (SELECT count(*) FROM "OperationalSeedEmployee" WHERE employee_code LIKE 'MD-EMP-%') < 120 THEN RAISE EXCEPTION 'Missing staged employee rows'; END IF;
 IF (SELECT count(*) FROM "Port" WHERE port_code LIKE 'MD-PORT-%') < 26 THEN RAISE EXCEPTION 'Missing new port rows'; END IF;
 IF (SELECT count(*) FROM "ShoreExcursion" WHERE excursion_code LIKE 'MD-EX-%') < 35 THEN RAISE EXCEPTION 'Missing tour concepts: check baseline port codes and suppliers'; END IF;
 IF EXISTS (SELECT 1 FROM "ShoreExcursion" e WHERE e.excursion_code LIKE 'MD-EX-%' AND NOT EXISTS (SELECT 1 FROM "PortDestinationAccess" a WHERE a.port_id=e.port_id AND a.destination_id=e.destination_id)) THEN RAISE EXCEPTION 'Tour missing port-destination relation'; END IF;
END $$;

-- Internal catalogue proposals. Zero prices are placeholders pending approval.
INSERT INTO public."Product" (product_id, product_code, product_name, description,
                              product_type, unit_price, currency_code, status, created_at, updated_at)
VALUES (gen_random_uuid(), 'MD-PROD-001', 'Sổ tay hành trình',
        'Đề xuất danh mục bán lẻ; chưa có giá được duyệt.', 'SOUVENIR', 0, 'VND', 'INACTIVE', now(), now())
ON CONFLICT (product_code) DO NOTHING;

INSERT INTO public."TourPackage" (tour_package_id, package_code, package_name, description,
                                  package_type, price, currency_code, status, created_at, updated_at)
VALUES (gen_random_uuid(), 'MD-PKG-001', 'Tiện ích cơ bản trên tàu',
        'Đề xuất gói, giá và định mức; chưa được mở bán.', 'BASIC', 0, 'VND', 'DRAFT', now(), now())
ON CONFLICT (package_code) DO NOTHING;

INSERT INTO public."TourPackageService" (tour_package_id, service_id, benefit_type, quantity_limit, unit_code)
SELECT p.tour_package_id, s.service_id, 'INCLUDED', 1, 'SERVICE_UNIT'
FROM public."TourPackage" p CROSS JOIN public."Service" s
WHERE p.package_code = 'MD-PKG-001' AND p.status = 'DRAFT'
  AND s.service_code = 'MD-SVC-001' AND s.status = 'INACTIVE'
ON CONFLICT (tour_package_id, service_id) DO NOTHING;

INSERT INTO public."TourPackageActivity" (tour_package_id, onboard_activity_id, benefit_type, quantity_limit, unit_code)
SELECT p.tour_package_id, a.onboard_activity_id, 'INCLUDED', 1, 'PARTICIPATION'
FROM public."TourPackage" p CROSS JOIN public."OnboardActivity" a
WHERE p.package_code = 'MD-PKG-001' AND p.status = 'DRAFT'
  AND a.activity_code = 'MD-ACT-001' AND a.status = 'PLANNED'
ON CONFLICT (tour_package_id, onboard_activity_id) DO NOTHING;

INSERT INTO public."OperationalRegulation" (regulation_id, regulation_code, name, description,
       regulation_type, scope, value, effective_from, status, created_at, updated_at)
VALUES (gen_random_uuid(), 'MD-REG-001', 'Phổ biến hướng dẫn an toàn trước khởi hành',
        'Đề xuất quy định chung để phụ trách an toàn rà soát và phê duyệt.',
        'SAFETY', 'GLOBAL', 'Cần phê duyệt', now(), 'DRAFT', now(), now())
ON CONFLICT (regulation_code) DO NOTHING;

INSERT INTO public."CatalogTranslation" (entity_kind, entity_code, locale, display_name)
SELECT 'SERVICE_CATEGORY', category_code, 'vi', category_name
FROM public."ServiceCategory"
WHERE category_code IN ('MD-DINING', 'MD-BEVERAGE', 'MD-HOUSEKEEPING', 'MD-WELLNESS',
                       'MD-CONNECTIVITY', 'MD-GUEST', 'MD-FAMILY', 'MD-PHOTO')
ON CONFLICT (entity_kind, entity_code, locale) DO NOTHING;

INSERT INTO public."CatalogTranslation" (entity_kind, entity_code, locale, display_name)
VALUES
    ('SERVICE_CATEGORY', 'MD-DINING', 'en', 'Dining'),
    ('SERVICE_CATEGORY', 'MD-BEVERAGE', 'en', 'Beverages'),
    ('SERVICE_CATEGORY', 'MD-HOUSEKEEPING', 'en', 'Housekeeping'),
    ('SERVICE_CATEGORY', 'MD-WELLNESS', 'en', 'Wellness'),
    ('SERVICE_CATEGORY', 'MD-CONNECTIVITY', 'en', 'Connectivity'),
    ('SERVICE_CATEGORY', 'MD-GUEST', 'en', 'Guest services'),
    ('SERVICE_CATEGORY', 'MD-FAMILY', 'en', 'Family'),
    ('SERVICE_CATEGORY', 'MD-PHOTO', 'en', 'Photography'),
    ('SERVICE', 'MD-SVC-001', 'vi', 'Buffet sáng'),
    ('SERVICE', 'MD-SVC-001', 'en', 'Breakfast buffet'),
    ('ACTIVITY', 'MD-ACT-001', 'vi', 'Nhạc acoustic'),
    ('ACTIVITY', 'MD-ACT-001', 'en', 'Acoustic music'),
    ('PACKAGE', 'MD-PKG-001', 'vi', 'Tiện ích cơ bản trên tàu'),
    ('PACKAGE', 'MD-PKG-001', 'en', 'Essential onboard amenities')
ON CONFLICT (entity_kind, entity_code, locale) DO NOTHING;
