-- Explicit profile labels. Account authorization remains in RolePermission and UserRole.
CREATE TABLE public."EmployeeProfileOption" (
    role varchar(50) NOT NULL REFERENCES public."RolePermission"(role),
    department varchar(150) NOT NULL,
    position varchar(150) NOT NULL,
    PRIMARY KEY (role, department, position)
);

INSERT INTO public."EmployeeProfileOption" (role, department, position) VALUES
('ADMIN', 'Quản trị hệ thống', 'Quản trị viên'),
('CRUISE_MANAGER', 'Lịch trình', 'Quản lý lịch trình'),
('SHIP_MANAGER', 'Quản lý tàu', 'Quản lý tàu'),
('OPERATIONS_MANAGER', 'Vận hành', 'Quản lý vận hành'),
('BOOKING_AGENT', 'Đặt chỗ', 'Nhân viên đặt chỗ'),
('FINANCE_OFFICER', 'Tài chính', 'Nhân viên tài chính'),
('POS', 'Điểm bán', 'Nhân viên điểm bán'),
('ACTIVITY_SERVICE_MANAGER', 'Hoạt động và dịch vụ', 'Quản lý hoạt động và dịch vụ'),
('HR_MANAGER', 'Nhân sự', 'Quản lý nhân sự'),
('ONBOARD_STAFF', 'An toàn', 'Nhân viên an toàn'),
('ONBOARD_STAFF', 'Bar và đồ uống', 'Nhân viên pha chế'),
('ONBOARD_STAFF', 'Buồng phòng', 'Nhân viên buồng phòng'),
('ONBOARD_STAFF', 'Bếp', 'Nhân viên bếp'),
('ONBOARD_STAFF', 'Giải trí', 'Điều phối hoạt động'),
('ONBOARD_STAFF', 'Giặt ủi', 'Nhân viên giặt ủi'),
('ONBOARD_STAFF', 'Kỹ thuật', 'Nhân viên kỹ thuật'),
('ONBOARD_STAFF', 'Lễ tân', 'Nhân viên lễ tân'),
('ONBOARD_STAFF', 'Nhà hàng', 'Nhân viên phục vụ'),
('ONBOARD_STAFF', 'Spa', 'Kỹ thuật viên spa'),
('ONBOARD_STAFF', 'Điều phối tour', 'Nhân viên hỗ trợ tour');
