package com.casms.config;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Single source of truth for CASMS Swagger/OpenAPI business groups (00..13, 99)
 * and standardized English tag names with Vietnamese descriptions.
 */
public final class CasmsOpenApiMetadata {

    private CasmsOpenApiMetadata() {}

    // Canonical GroupedOpenApi group names
    public static final String GRP_00_ALL = "00. All APIs";
    public static final String GRP_01_AUTH = "01. Authentication & Identity";
    public static final String GRP_02_FLEET = "02. Fleet Management";
    public static final String GRP_03_3D_BLE = "03. Ship 3D & BLE";
    public static final String GRP_04_PORTS = "04. Ports & Destinations";
    public static final String GRP_05_SUPPLIERS = "05. Suppliers & Workforce";
    public static final String GRP_06_SERVICES = "06. Services & Activities";
    public static final String GRP_07_CRUISE_PLANNING = "07. Cruise Planning";
    public static final String GRP_08_BOOKING = "08. Booking & Contracts";
    public static final String GRP_09_PASSENGER = "09. Passenger Management";
    public static final String GRP_10_OPERATIONS = "10. Cruise Operations";
    public static final String GRP_11_POS = "11. POS & Inventory";
    public static final String GRP_12_FINANCE = "12. Finance & Settlement";
    public static final String GRP_13_ADMIN = "13. System Administration";
    public static final String GRP_99_LEGACY = "99. Legacy APIs";

    // Canonical 9 Cruise tags
    public static final String TAG_CRUISE_PLANNING = "Cruise — Planning";
    public static final String TAG_CRUISE_ITINERARY = "Cruise — Itinerary";
    public static final String TAG_CRUISE_PROGRAMS = "Cruise — Programs & Supply";
    public static final String TAG_CRUISE_PRICING = "Cruise — Pricing & Budget";
    public static final String TAG_CRUISE_STAFFING = "Cruise — Staffing & Setup";
    public static final String TAG_CRUISE_APPROVAL = "Cruise — Approval";
    public static final String TAG_CRUISE_INSURANCE = "Cruise — Insurance";
    public static final String TAG_CRUISE_REGULATIONS = "Cruise — Regulations";
    public static final String TAG_CRUISE_OPERATIONS = "Cruise — Operations";

    public record ControllerMapping(String group, String tag) {}

    private static final Map<String, ControllerMapping> CONTROLLERS = new LinkedHashMap<>();
    private static final Map<String, String> TAG_DESCRIPTIONS = new LinkedHashMap<>();

    static {
        // 01. Authentication & Identity
        reg("AuthController", GRP_01_AUTH, "Authentication");
        reg("IdentityController", GRP_01_AUTH, "Identity & Users");
        reg("BookingAccountController", GRP_01_AUTH, "Identity & Users");
        reg("EmployeeAccountController", GRP_01_AUTH, "Employee Accounts");
        reg("EmployeeActivationController", GRP_01_AUTH, "Employee Accounts");
        reg("EmployeeImportController", GRP_01_AUTH, "Employee Accounts");
        reg("NotificationController", GRP_01_AUTH, "Notifications");
        reg("StaffAssignmentEmailController", GRP_01_AUTH, "Notifications");

        // 02. Fleet Management
        reg("ShipController", GRP_02_FLEET, "Ships");
        reg("ShipTypeController", GRP_02_FLEET, "Ship Types");
        reg("DeckController", GRP_02_FLEET, "Decks & Cabins");
        reg("CabinController", GRP_02_FLEET, "Decks & Cabins");
        reg("DeckServiceAssignmentController", GRP_02_FLEET, "Decks & Cabins");
        reg("ShipRegulationController", GRP_02_FLEET, "Ship Regulations & Profiles");
        reg("ShipOperationalProfileController", GRP_02_FLEET, "Ship Regulations & Profiles");
        reg("ShipOperationalRecordController", GRP_02_FLEET, "Ship Regulations & Profiles");
        reg("ShipAreaUsageController", GRP_02_FLEET, "Ship Regulations & Profiles");

        // 03. Ship 3D & BLE
        reg("ShipModelController", GRP_03_3D_BLE, "Ship 3D Models");
        reg("PublicShipModelController", GRP_03_3D_BLE, "Ship 3D Models");
        reg("ShipModelPublicDisclosureController", GRP_03_3D_BLE, "Ship 3D Models");
        reg("BleAnchorController", GRP_03_3D_BLE, "BLE Infrastructure & Tracking");
        reg("BleRuntimeController", GRP_03_3D_BLE, "BLE Infrastructure & Tracking");
        reg("PassengerBleIdentityController", GRP_03_3D_BLE, "BLE Infrastructure & Tracking");
        reg("PassengerTrackingController", GRP_03_3D_BLE, "BLE Infrastructure & Tracking");

        // 04. Ports & Destinations
        reg("PortController", GRP_04_PORTS, "Ports");
        reg("PortWindowController", GRP_04_PORTS, "Port Call Windows");
        reg("DestinationController", GRP_04_PORTS, "Destinations");

        // 05. Suppliers & Workforce
        reg("SupplierController", GRP_05_SUPPLIERS, "Suppliers & Contracts");
        reg("SupplierMenuController", GRP_05_SUPPLIERS, "Supplier Menus & Catalog");
        reg("SupplierWorkforceTeamController", GRP_05_SUPPLIERS, "Supplier Workforce & Requirements");
        reg("InsuranceReferencePlanController", GRP_05_SUPPLIERS, "Insurance Reference Plans");

        // 06. Services & Activities
        reg("ServicepackageController", GRP_06_SERVICES, "Services & Catalog");
        reg("PassengerServiceCatalogueController", GRP_06_SERVICES, "Services & Catalog");
        reg("CatalogLocaleReadController", GRP_06_SERVICES, "Services & Catalog");
        reg("OperationalTourReviewController", GRP_06_SERVICES, "Services & Catalog");
        reg("PackageBenefitReadController", GRP_06_SERVICES, "Services & Catalog");
        reg("ActivityController", GRP_06_SERVICES, "Onboard Activities");
        reg("ShoreExcursionController", GRP_06_SERVICES, "Shore Excursions");
        reg("FixedServiceSlotController", GRP_06_SERVICES, "Service Slots & Rosters");
        reg("ServiceRosterController", GRP_06_SERVICES, "Service Slots & Rosters");

        // 07. Cruise Planning (uses standardized 9 Cruise tags + Trip Templates)
        reg("CruiseController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PLANNING);
        reg("CruiseMainflowController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PLANNING);
        reg("CruiseWorkHandoffController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PLANNING);
        reg("TripController", GRP_07_CRUISE_PLANNING, "Trip Templates");
        reg("TripCatalogController", GRP_07_CRUISE_PLANNING, "Trip Templates");
        reg("TripScheduleVersionController", GRP_07_CRUISE_PLANNING, "Trip Templates");
        reg("ItineraryController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_ITINERARY);
        reg("ItineraryDayController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_ITINERARY);
        reg("ItineraryChangeHistoryController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_ITINERARY);
        reg("ItineraryProgramController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_ITINERARY);
        reg("CruiseStopController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_ITINERARY);
        reg("PublicCruiseItineraryController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_ITINERARY);
        reg("CruiseScopedProgramsController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PROGRAMS);
        reg("CruiseServiceSupplyController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PROGRAMS);
        reg("CruiseServiceLocationController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PROGRAMS);
        reg("CruiseServiceBundleController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PROGRAMS);
        reg("CabinRateProposalController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PRICING);
        reg("CruisePreparationController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_PRICING);
        reg("CruiseSupplierWorkforceController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_STAFFING);
        reg("StaffingWorkflowController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_STAFFING);
        reg("CruisePreparationReviewController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_APPROVAL);
        reg("CruiseInsuranceController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_INSURANCE);
        reg("CruiseRegulationController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_REGULATIONS);
        reg("CruiseRegulationDocumentController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_REGULATIONS);
        reg("RegulationDocumentController", GRP_07_CRUISE_PLANNING, TAG_CRUISE_REGULATIONS);

        // 08. Booking & Contracts
        reg("BookingController", GRP_08_BOOKING, "Booking & Contracts");
        reg("CancellationController", GRP_08_BOOKING, "Booking Cancellations");

        // 09. Passenger Management
        reg("CheckinController", GRP_09_PASSENGER, "Check-in & Boarding");
        reg("PassengerCardController", GRP_09_PASSENGER, "Passenger Cards & Charges");
        reg("PassengerChargeCatalogController", GRP_09_PASSENGER, "Passenger Cards & Charges");
        reg("DisembarkationController", GRP_09_PASSENGER, "Disembarkation");
        reg("TourGroupController", GRP_09_PASSENGER, "Tour Groups");
        reg("TourGroupPassengerController", GRP_09_PASSENGER, "Tour Groups");

        // 10. Cruise Operations
        reg("OnboardOperationController", GRP_10_OPERATIONS, TAG_CRUISE_OPERATIONS);
        reg("CruiseDelayController", GRP_10_OPERATIONS, TAG_CRUISE_OPERATIONS);
        reg("CruiseGuidanceController", GRP_10_OPERATIONS, TAG_CRUISE_OPERATIONS);
        reg("CruiseStaffWorkController", GRP_10_OPERATIONS, TAG_CRUISE_OPERATIONS);
        reg("GuidanceSessionController", GRP_10_OPERATIONS, TAG_CRUISE_OPERATIONS);
        reg("OperationalIssueController", GRP_10_OPERATIONS, "Operational Issues");
        reg("OperationalRegulationController", GRP_10_OPERATIONS, "Operational Regulations");
        reg("EdgeSyncController", GRP_10_OPERATIONS, TAG_CRUISE_OPERATIONS);

        // 11. POS & Inventory
        reg("PosController", GRP_11_POS, "POS & Area Services");
        reg("PosActivityController", GRP_11_POS, "POS Activities");
        reg("PosInventoryController", GRP_11_POS, "POS Inventory & Devices");
        reg("PosDeviceAccountController", GRP_11_POS, "POS Inventory & Devices");
        reg("PosStaffResourceController", GRP_11_POS, "POS Inventory & Devices");
        reg("PosAssignmentController", GRP_11_POS, "POS Access & Permissions");
        reg("ResourceOperationController", GRP_11_POS, "POS Access & Permissions");

        // 12. Finance & Settlement
        reg("PaymentController", GRP_12_FINANCE, "Finance & Payments");
        reg("InternationalCruisePaymentController", GRP_12_FINANCE, "Finance & Payments");
        reg("GuestPaymentExperienceController", GRP_12_FINANCE, "Finance & Payments");
        reg("SepayController", GRP_12_FINANCE, "SePay Gateway");
        reg("InvoiceController", GRP_12_FINANCE, "Invoicing & Folio");
        reg("RefundController", GRP_12_FINANCE, "Refunds & Disputes");
        reg("RefundReportingController", GRP_12_FINANCE, "Refunds & Disputes");
        reg("ChargeDisputeController", GRP_12_FINANCE, "Refunds & Disputes");
        reg("UsdDisplayRateController", GRP_12_FINANCE, "Currency & Exchange Rates");

        // 13. System Administration
        reg("BusinessCodeRuleController", GRP_13_ADMIN, "System Administration");

        // 99. Legacy APIs (verified legacy or retired 410 controllers)
        reg("LegacyTripScheduleVersionController", GRP_99_LEGACY, "Legacy — Trip Schedule Versions");
        reg("DepartureCruisePackageController", GRP_99_LEGACY, "Legacy — Departure Fare Packages");
        reg("CruisePackageController", GRP_99_LEGACY, "Legacy — Departure Fare Packages");
        reg("CruisePackageAddonController", GRP_99_LEGACY, "Legacy — Departure Fare Packages");
        reg("CruisePackageCabinMappingController", GRP_99_LEGACY, "Legacy — Departure Fare Packages");
        reg("CruisePricingPolicyController", GRP_99_LEGACY, "Legacy — Cabin Pricing Policies");

        // Vietnamese descriptions for all standardized English tags
        TAG_DESCRIPTIONS.put("Authentication", "Đăng nhập, làm mới token, đổi mật khẩu và quản lý phiên xác thực JWT.");
        TAG_DESCRIPTIONS.put("Identity & Users", "Quản lý hồ sơ người dùng, tài khoản hành khách và tra cứu danh tính.");
        TAG_DESCRIPTIONS.put("Employee Accounts", "Quản lý tài khoản nhân viên nội bộ, kích hoạt tài khoản và nhập danh sách nhân sự.");
        TAG_DESCRIPTIONS.put("Notifications", "Thông báo hệ thống, đánh dấu đã đọc và email thông báo phân công nhân sự.");
        TAG_DESCRIPTIONS.put("Ships", "Quản lý đội tàu, trạng thái kỹ thuật, lịch trình tàu và sức chứa vận hành.");
        TAG_DESCRIPTIONS.put("Ship Types", "Quản lý danh mục loại tàu và cấu hình tham chiếu chuẩn theo lớp tàu.");
        TAG_DESCRIPTIONS.put("Decks & Cabins", "Quản lý boong tàu, danh mục cabin, khóa/mở phòng và bố trí dịch vụ trên boong.");
        TAG_DESCRIPTIONS.put("Ship Regulations & Profiles", "Quản lý quy định áp dụng cho tàu, hồ sơ kỹ thuật, lịch sử vận hành và sử dụng khu vực.");
        TAG_DESCRIPTIONS.put("Ship 3D Models", "Tải lên, lưu trữ và truy xuất tài nguyên mô hình 3D tàu (manifest, GLB, ảnh boong) và công khai mô hình.");
        TAG_DESCRIPTIONS.put("BLE Infrastructure & Tracking", "Quản lý cảm biến BLE trên tàu, định danh BLE hành khách và theo dõi vị trí vận hành.");
        TAG_DESCRIPTIONS.put("Ports", "Quản lý danh mục cảng biển, múi giờ và trạng thái sẵn sàng khai thác.");
        TAG_DESCRIPTIONS.put("Port Call Windows", "Quản lý khung giờ cập/rời cảng và điều phối slot cập cảng của tàu.");
        TAG_DESCRIPTIONS.put("Destinations", "Quản lý danh mục điểm đến du lịch và liên kết tuyến hành trình.");
        TAG_DESCRIPTIONS.put("Suppliers & Contracts", "Quản lý nhà cung cấp bên ngoài theo 3 nhóm độc quyền, phân loại, xác minh, hợp đồng và danh mục cung ứng tổng hợp.");
        TAG_DESCRIPTIONS.put("Supplier Menus & Catalog", "Quản lý thực đơn sản phẩm nhà cung cấp, danh mục tổng hợp và định giá bán lẻ tham chiếu.");
        TAG_DESCRIPTIONS.put("Supplier Workforce & Requirements", "Quản lý đội ngũ nhân lực thuê ngoài, chứng chỉ nhân sự và định mức nhân lực tàu.");
        TAG_DESCRIPTIONS.put("Insurance Reference Plans", "Quản lý danh mục gói bảo hiểm tham chiếu của nhà cung cấp bảo hiểm (OPS quản trị, Finance tra cứu).");
        TAG_DESCRIPTIONS.put("Services & Catalog", "Quản lý danh mục dịch vụ trên tàu, sản phẩm bán kèm và gói danh mục dùng chung.");
        TAG_DESCRIPTIONS.put("Onboard Activities", "Quản lý danh mục hoạt động trên tàu, đăng ký tham gia và điểm danh hành khách.");
        TAG_DESCRIPTIONS.put("Shore Excursions", "Quản lý định nghĩa tour trên bờ và tổ chức tour thực tế tại điểm dừng.");
        TAG_DESCRIPTIONS.put("Service Slots & Rosters", "Quản lý khung giờ phục vụ cố định và danh sách hành khách đăng ký dịch vụ.");
        TAG_DESCRIPTIONS.put("Trip Templates", "Quản lý tuyến mẫu hành trình chuẩn (Trip, Version, Day, Stop) dùng để khởi tạo chuyến đi.");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_PLANNING, "Lập kế hoạch chuyến khởi hành, gán/đổi tàu, bàn giao công việc giữa CRM/ASM/Ship và theo dõi hồ sơ tổng hợp.");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_ITINERARY, "Quản lý lịch trình chuyến đi, ngày hành trình, điểm dừng cảng và lịch sử thay đổi lịch trình.");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_PROGRAMS, "Quản lý chương trình dịch vụ, hoạt động, nguồn cung nhà cung cấp, vị trí phục vụ và gói dịch vụ V3 của chuyến.");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_PRICING, "Đề xuất giá phòng theo hạng cabin, dự toán kinh tế, ngân sách và dòng chi phí chuyến đi.");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_STAFFING, "Phân công quản lý phụ trách chuyến, nhân sự công ty, đội ngũ thuê ngoài và luồng chuẩn bị nhân sự.");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_APPROVAL, "Gửi xét duyệt hồ sơ chuyến, xác nhận từng hạng mục chuẩn bị, duyệt kế hoạch và mở bán.");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_INSURANCE, "Lựa chọn nhà cung cấp và gói bảo hiểm cơ sở/bổ sung cho chuyến đi (luồng Finance).");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_REGULATIONS, "Quản lý văn bản quy định chung do OPS phát hành, quy định riêng của chuyến và đọc bản chụp lịch sử.");
        TAG_DESCRIPTIONS.put(TAG_CRUISE_OPERATIONS, "Điều hành chuyến đi thực tế trên tàu: chậm trễ, hướng dẫn trực tuyến, phân công ca làm và xử lý vận hành.");
        TAG_DESCRIPTIONS.put("Booking & Contracts", "Đặt chỗ hành khách, báo giá cabin, phân bổ cabin, giữ chỗ, xác nhận đặt chỗ và hợp đồng điện tử.");
        TAG_DESCRIPTIONS.put("Booking Cancellations", "Yêu cầu hủy đặt chỗ, tính phí hủy và tra cứu lịch sử hủy đặt chỗ.");
        TAG_DESCRIPTIONS.put("Check-in & Boarding", "Làm thủ tục check-in, phát hành thẻ lên tàu và ghi nhận lên tàu.");
        TAG_DESCRIPTIONS.put("Passenger Cards & Charges", "Quản lý thẻ hành khách trên tàu và danh mục khoản phí áp dụng cho hành khách.");
        TAG_DESCRIPTIONS.put("Disembarkation", "Quy trình kết thúc hành trình, kiểm tra công nợ và làm thủ tục rời tàu.");
        TAG_DESCRIPTIONS.put("Tour Groups", "Quản lý đoàn khách tham quan tour trên bờ, phân công hướng dẫn viên và điểm danh đoàn.");
        TAG_DESCRIPTIONS.put("Operational Issues", "Báo cáo, phân loại, xử lý và đóng sự cố phát sinh trong quá trình vận hành chuyến.");
        TAG_DESCRIPTIONS.put("Operational Regulations", "Quản lý danh mục quy định an toàn hàng hải và quy chuẩn vận hành có cấu trúc.");
        TAG_DESCRIPTIONS.put("POS & Area Services", "Vận hành điểm bán hàng POS theo phiên thiết bị, bán sản phẩm/dịch vụ trên tàu và đối soát khu vực.");
        TAG_DESCRIPTIONS.put("POS Activities", "Bán vé và xác nhận tham gia hoạt động trên tàu tại điểm POS.");
        TAG_DESCRIPTIONS.put("POS Inventory & Devices", "Quản lý tài khoản thiết bị POS, tồn kho quầy bán và nguồn lực nhân sự POS.");
        TAG_DESCRIPTIONS.put("POS Access & Permissions", "Quản lý quyền truy cập khu vực POS và phân quyền thao tác theo tài nguyên.");
        TAG_DESCRIPTIONS.put("Finance & Payments", "Tài khoản chi tiêu trên tàu, thanh toán đặt chỗ, quyết toán công nợ cuối chuyến và trải nghiệm thanh toán khách.");
        TAG_DESCRIPTIONS.put("SePay Gateway", "Cấu hình thanh toán chuyển khoản SePay, tạo mã QR và tiếp nhận webhook đối soát.");
        TAG_DESCRIPTIONS.put("Invoicing & Folio", "Xuất hóa đơn đặt chỗ, bảng kê chi tiêu cuối chuyến (Final Statement) và chứng từ tài chính.");
        TAG_DESCRIPTIONS.put("Refunds & Disputes", "Quy trình yêu cầu hoàn tiền, phê duyệt hoàn tiền, báo cáo hoàn tiền và xử lý tranh chấp phí.");
        TAG_DESCRIPTIONS.put("Currency & Exchange Rates", "Tỷ giá quy đổi hiển thị USD/VND và thông tin tiền tệ áp dụng.");
        TAG_DESCRIPTIONS.put("System Administration", "Quản trị cấu hình hệ thống và quy tắc sinh mã nghiệp vụ tự động.");
        TAG_DESCRIPTIONS.put("Legacy — Trip Schedule Versions", "Các API phiên bản lịch trình tuyến mẫu cũ đã ngừng hỗ trợ (trả 410 Gone).");
        TAG_DESCRIPTIONS.put("Legacy — Departure Fare Packages", "Các API gói vé theo hạng cabin mô hình cũ (chỉ duy trì tương thích cho chuyến legacy; chuyến V3 dùng gói dịch vụ độc lập).");
        TAG_DESCRIPTIONS.put("Legacy — Cabin Pricing Policies", "Các API chính sách định giá cabin mô hình cũ (chuyến V3 sử dụng Cabin Rate Proposals).");
    }

    private static void reg(String controllerSimpleName, String group, String tag) {
        CONTROLLERS.put(controllerSimpleName, new ControllerMapping(group, tag));
    }

    public static ControllerMapping resolve(Method method) {
        Class<?> declaring = method.getDeclaringClass();
        String cls = declaring.getSimpleName();
        String m = method.getName().toLowerCase(Locale.ROOT);

        // Method-level specialization for multi-domain Cruise controllers
        if ("CruiseMainflowController".equals(cls)) {
            if (m.contains("submit") || m.contains("approve") || m.contains("reject")
                    || m.contains("return") || m.contains("withdraw") || m.contains("review")
                    || m.contains("ready") || m.contains("open")) {
                return new ControllerMapping(GRP_07_CRUISE_PLANNING, TAG_CRUISE_APPROVAL);
            }
        }
        if ("CruisePreparationController".equals(cls)) {
            if (m.contains("submit") || m.contains("confirm") || m.contains("return")
                    || m.contains("reject") || m.contains("review") || m.contains("section")) {
                return new ControllerMapping(GRP_07_CRUISE_PLANNING, TAG_CRUISE_APPROVAL);
            }
        }
        if ("CruiseController".equals(cls)) {
            if (m.contains("start") || m.contains("complete") || m.contains("cancel")
                    || m.contains("delay") || m.contains("status") || m.contains("staff")) {
                return new ControllerMapping(GRP_10_OPERATIONS, TAG_CRUISE_OPERATIONS);
            }
        }

        ControllerMapping mapped = CONTROLLERS.get(cls);
        if (mapped != null) {
            return mapped;
        }
        // Safe fallback by package so no new controller is ever orphaned or produces a *-controller tag
        String pkg = declaring.getPackageName();
        if (pkg.contains(".identity") || pkg.contains(".notification")) return new ControllerMapping(GRP_01_AUTH, "Identity & Users");
        if (pkg.contains(".booking")) return new ControllerMapping(GRP_08_BOOKING, "Booking & Contracts");
        if (pkg.contains(".checkin")) return new ControllerMapping(GRP_09_PASSENGER, "Check-in & Boarding");
        if (pkg.contains(".pos")) return new ControllerMapping(GRP_11_POS, "POS & Area Services");
        if (pkg.contains(".payment")) return new ControllerMapping(GRP_12_FINANCE, "Finance & Payments");
        if (pkg.contains(".cruisepackage")) return new ControllerMapping(GRP_99_LEGACY, "Legacy — Departure Fare Packages");
        if (pkg.contains(".servicepackage") || pkg.contains(".catalog")) return new ControllerMapping(GRP_06_SERVICES, "Services & Catalog");
        if (pkg.contains(".activity")) return new ControllerMapping(GRP_06_SERVICES, "Onboard Activities");
        if (pkg.contains(".staffing")) return new ControllerMapping(GRP_07_CRUISE_PLANNING, TAG_CRUISE_STAFFING);
        if (pkg.contains(".trip")) return new ControllerMapping(GRP_07_CRUISE_PLANNING, "Trip Templates");
        if (pkg.contains(".ship")) return new ControllerMapping(GRP_07_CRUISE_PLANNING, TAG_CRUISE_PLANNING);
        return new ControllerMapping(GRP_13_ADMIN, "System Administration");
    }

    public static String describeTag(String tagName) {
        return TAG_DESCRIPTIONS.getOrDefault(tagName, "Nhóm API nghiệp vụ " + tagName + ".");
    }

    public static List<String> allGroups() {
        return List.of(
                GRP_00_ALL, GRP_01_AUTH, GRP_02_FLEET, GRP_03_3D_BLE, GRP_04_PORTS,
                GRP_05_SUPPLIERS, GRP_06_SERVICES, GRP_07_CRUISE_PLANNING, GRP_08_BOOKING,
                GRP_09_PASSENGER, GRP_10_OPERATIONS, GRP_11_POS, GRP_12_FINANCE,
                GRP_13_ADMIN, GRP_99_LEGACY
        );
    }
}
