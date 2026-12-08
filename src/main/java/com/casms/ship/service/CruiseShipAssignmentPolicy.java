package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.response.ShipAssignmentSafetyResponse;
import com.casms.ship.dto.response.ShipAssignmentSafetyResponse.Dependency;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;

/** Shared authorization and conservative ship-link protection for all assignment entry points. */
@Service
@RequiredArgsConstructor
public class CruiseShipAssignmentPolicy {
    private final JdbcTemplate jdbc;

    public boolean canMutate() {
        return canMutate("ASSIGN");
    }

    public boolean canMutate(String operation) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        String requiredAuthority = requiredAuthorityFor(operation);
        return auth != null && auth.isAuthenticated()
                && auth.getPrincipal() instanceof CasmsPrincipal principal
                && principal.hasRole(Role.CRUISE_MANAGER)
                && auth.getAuthorities().stream().anyMatch(a -> requiredAuthority.equals(a.getAuthority()));
    }

    public UUID requireActor(UUID suppliedActor) {
        return requireActor(suppliedActor, "ASSIGN");
    }

    public UUID requireActor(UUID suppliedActor, String operation) {
        if (!canMutate(operation)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ACCESS_DENIED",
                    unauthorizedMessageFor(operation));
        }
        var principal = (CasmsPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (suppliedActor != null && !suppliedActor.equals(principal.getUserId())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Tài khoản thao tác không khớp phiên hiện tại.");
        }
        return principal.getUserId();
    }

    public static String requiredAuthorityFor(String operation) {
        if (operation == null) return "CRUISE_ASSIGN_SHIP";
        return switch (operation.toUpperCase()) {
            case "CHANGE" -> "CRUISE_CHANGE_SHIP";
            case "UNASSIGN" -> "CRUISE_UNASSIGN_SHIP";
            default -> "CRUISE_ASSIGN_SHIP";
        };
    }

    public static String unauthorizedMessageFor(String operation) {
        if (operation == null) return "Chỉ Quản lý lịch trình có quyền phân công tàu được thay đổi phân công.";
        return switch (operation.toUpperCase()) {
            case "CHANGE" -> "Chỉ Quản lý lịch trình có quyền đổi tàu được thay đổi tàu đã phân công.";
            case "UNASSIGN" -> "Chỉ Quản lý lịch trình có quyền gỡ tàu được hủy phân công tàu.";
            default -> "Chỉ Quản lý lịch trình có quyền phân công tàu được gán tàu cho chuyến.";
        };
    }

    public ShipAssignmentSafetyResponse assess(UUID id, UUID requestedShipId, String operation) {
        var cruise = jdbc.queryForMap("SELECT ship_id,status FROM \"Cruise\" WHERE cruise_id=?", id);
        UUID currentShipId = (UUID) cruise.get("ship_id");
        var plans = jdbc.queryForList("SELECT status,ready_at FROM \"CruisePlanReview\" WHERE cruise_id=?", id);
        String planStatus = plans.isEmpty() ? "DRAFT" : (String) plans.getFirst().get("status");
        boolean ready = !plans.isEmpty() && plans.getFirst().get("ready_at") != null;
        boolean editable = List.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(planStatus);
        boolean changed = "UNASSIGN".equals(operation) ? currentShipId != null
                : "ASSIGN".equals(operation) || !Objects.equals(currentShipId, requestedShipId);
        String cruiseStatus = (String) cruise.get("status");
        boolean isDraft = "DRAFT".equals(cruiseStatus);
        long confirmedBookings = count("SELECT count(*) FROM \"Booking\" WHERE cruise_id=? AND booking_status='Confirmed'", id);
        long passengerCommitments = count("SELECT count(*) FROM \"BookingPassenger\" p JOIN \"Booking\" b USING(booking_id) WHERE b.cruise_id=? AND b.booking_status='Confirmed' AND p.participation_status='Active'", id);
        long draftHolds = count("SELECT count(*) FROM \"Booking\" WHERE cruise_id=? AND booking_status='Draft'", id);
        long bookingHistory = count("SELECT count(*) FROM \"Booking\" WHERE cruise_id=? AND booking_status='Cancelled'", id);
        long cabinAssignments = count("SELECT count(*) FROM \"CabinAssignment\" a JOIN \"BookingPassenger\" p USING(booking_passenger_id) JOIN \"Booking\" b USING(booking_id) WHERE b.cruise_id=?", id);
        long purchasedFareSnapshots = count("SELECT count(*) FROM \"BookingFareSnapshot\" s JOIN \"Booking\" b USING(booking_id) WHERE b.cruise_id=?", id);
        boolean hasAnyBookingOrHistory = confirmedBookings > 0 || passengerCommitments > 0
                || draftHolds > 0 || bookingHistory > 0 || cabinAssignments > 0 || purchasedFareSnapshots > 0;
        boolean draftNoBookings = isDraft && !hasAnyBookingOrHistory;
        boolean hasActiveLegacyFarePackages = count("SELECT count(*) FROM \"DepartureFarePackage\" WHERE cruise_id=? AND status='ACTIVE'", id) > 0;
        boolean blockLegacyFareArtifacts = !draftNoBookings || hasActiveLegacyFarePackages;

        List<Dependency> dependencies = new ArrayList<>();
        dependencies.add(dependency("CONFIRMED_BOOKINGS", confirmedBookings, true, false,
                "Có đặt chỗ đã xác nhận; không tự chuyển hoặc hủy đặt chỗ khi đổi/gỡ tàu."));
        dependencies.add(dependency("PASSENGER_COMMITMENTS", passengerCommitments, true, false,
                "Có hành khách đã cam kết phục vụ trên tàu hiện tại."));
        dependencies.add(dependency("DRAFT_HOLDS", draftHolds, true, false,
                "Có đặt chỗ đang giữ tạm; không tự hủy giữ chỗ để đổi/gỡ tàu."));
        dependencies.add(dependency("BOOKING_HISTORY", bookingHistory, true, true,
                "Có lịch sử đặt chỗ gắn chuyến; phải bảo toàn tham chiếu tàu lịch sử khi thay phân công."));
        dependencies.add(dependency("CABIN_ASSIGNMENTS", cabinAssignments, true, false,
                "Có phân bổ cabin, gồm lịch sử phân bổ; không tự chuyển, đóng hoặc xóa liên kết cabin."));
        dependencies.add(dependency("ACTIVITY_SHIP_LOCATION", count("SELECT count(*) FROM \"OnboardActivity\" WHERE cruise_id=? AND (deck_id IS NOT NULL OR cabin_id IS NOT NULL OR area_object_id IS NOT NULL)", id), true, false,
                "Hoạt động gắn khu vực, boong hoặc phòng cụ thể trên tàu; phải gỡ liên kết vị trí vật lý trước khi đổi tàu."));
        dependencies.add(dependency("ACTIVITY_LOCATION_UNRESOLVED", currentShipId == null ? 0 : count("SELECT count(*) FROM \"OnboardActivity\" WHERE cruise_id=? AND deck_id IS NULL AND cabin_id IS NULL AND area_object_id IS NULL AND (length(trim(COALESCE(location,'')))>0 OR length(trim(COALESCE(meeting_point,'')))>0)", id), !draftNoBookings, !draftNoBookings,
                "Hoạt động có mô tả địa điểm dạng văn bản; cần rà soát lại khu vực trên tàu mới sau khi đổi tàu."));
        dependencies.add(dependency("SERVICE_CONFIGURATION", count("SELECT count(*) FROM \"ServiceSchedule\" s LEFT JOIN \"CruiseStop\" p USING(cruise_stop_id) LEFT JOIN \"Itinerary\" i USING(itinerary_id) WHERE (s.cruise_id=? OR i.cruise_id=?) AND s.status<>'CANCELLED'", id, id), !draftNoBookings, !draftNoBookings,
                "Có lịch dịch vụ thuộc chương trình chuyến; cần rà soát lại bố trí khu vực và POS trên tàu mới sau khi đổi tàu."));
        long legacyTourPackageCount = count("SELECT count(*) FROM \"TourPackage\" p WHERE COALESCE(p.commercial_model,'LEGACY')<>'SERVICE_BUNDLE' AND (p.owner_cruise_id=? OR EXISTS(SELECT 1 FROM \"CruiseTourPackage\" c WHERE c.tour_package_id=p.tour_package_id AND c.cruise_id=?))", id, id);
        dependencies.add(dependency("PACKAGE_CONFIGURATION", legacyTourPackageCount, blockLegacyFareArtifacts, blockLegacyFareArtifacts,
                "Có gói legacy gắn chuyến; gói dịch vụ V3 (SERVICE_BUNDLE) độc lập cabin sẽ được giữ nguyên để rà soát."));
        dependencies.add(dependency("CRUISE_PACKAGE_ADDON_OFFERS", count("SELECT count(*) FROM \"CruisePackageAddonOffer\" WHERE cruise_id=?", id), blockLegacyFareArtifacts, blockLegacyFareArtifacts,
                "Có Add-on legacy gắn với tàu hiện tại; cần rà soát hoặc gỡ bỏ nếu còn áp dụng."));
        dependencies.add(dependency("FARE_PACKAGE_OFFERS", count("SELECT count(*) FROM \"DepartureFarePackage\" WHERE cruise_id=? AND status<>'RETIRED'", id), blockLegacyFareArtifacts, blockLegacyFareArtifacts,
                "Có gói vé legacy tham chiếu hạng phòng; không chặn chuyến nháp Cabin-first V3 chưa có booking khi gói legacy không còn hiệu lực."));
        dependencies.add(dependency("FARE_PACKAGE_PRICE_REVISIONS", count("SELECT count(*) FROM \"DepartureFarePackagePrice\" p JOIN \"DepartureFarePackage\" f USING(offer_id) WHERE f.cruise_id=? AND f.status<>'RETIRED'", id), blockLegacyFareArtifacts, blockLegacyFareArtifacts,
                "Có revision giá gói vé legacy; cần đối soát lại nếu chuyến vẫn dùng mô hình gói vé cũ."));
        dependencies.add(dependency("FARE_PACKAGE_BENEFIT_BINDINGS", count("SELECT count(*) FROM \"DepartureFarePackageBenefit\" b JOIN \"DepartureFarePackage\" f USING(offer_id) WHERE f.cruise_id=? AND f.status<>'RETIRED'", id), blockLegacyFareArtifacts, blockLegacyFareArtifacts,
                "Có quyền lợi gói vé legacy liên kết với chuyến."));
        dependencies.add(dependency("PURCHASED_FARE_SNAPSHOTS", purchasedFareSnapshots, true, false,
                "Có snapshot gói vé đã mua gắn hành khách và tàu; phải bảo toàn lịch sử, không tự ánh xạ lại đặt chỗ."));
        dependencies.add(dependency("CABIN_PRICING_CONFIGURATION", count("SELECT count(*) FROM \"CruisePricingPolicy\" WHERE cruise_id=?", id), !draftNoBookings, !draftNoBookings,
                "Có cấu hình giá phòng; sau khi đổi tàu cần rà soát lại hạng cabin và đề xuất giá cabin theo tàu mới."));
        dependencies.add(dependency("STAFFING_WORKFLOW", count("SELECT count(*) FROM \"StaffingRequest\" WHERE cruise_id=? AND status NOT IN ('CANCELLED','RETURNED')", id), true, true,
                "Có yêu cầu chuẩn bị nhân sự đang xử lý gắn với tàu hiện tại; cần trả về/hủy luồng nhân sự trước khi đổi tàu."));
        dependencies.add(dependency("SERVICE_LOCATIONS", count("SELECT count(*) FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=? AND status IN ('PENDING','CONFIRMED')", id), true, true,
                "Có đề nghị bố trí dịch vụ trên boong của tàu hiện tại; phải rút đề nghị vị trí trước khi đổi tàu."));
        long persistedModelBindings = count("""
                SELECT
                  (SELECT count(*) FROM "OnboardActivity" WHERE cruise_id=? AND area_object_id IS NOT NULL)
                  + (SELECT count(*) FROM "StaffingActiveArea" a JOIN "StaffingRequest" r USING(request_id) WHERE r.cruise_id=? AND r.status NOT IN ('CANCELLED','RETURNED'))
                  + (SELECT count(*) FROM "StaffingNeed" n JOIN "StaffingRequest" r USING(request_id) WHERE r.cruise_id=? AND r.status NOT IN ('CANCELLED','RETURNED'))
                """, id, id, id);
        dependencies.add(dependency("SHIP_MODEL_BINDING", persistedModelBindings, true, true,
                "Có khu vực/đối tượng thuộc mô hình tàu đã lưu trong hoạt động hoặc yêu cầu nhân sự của chuyến; không tự chuyển vị trí vật lý giữa hai tàu."));
        long confirmed = count("SELECT count(*) FROM \"CruisePreparationSection\" WHERE cruise_id=? AND status='CONFIRMED'", id);
        long submitted = count("SELECT count(*) FROM \"CruisePreparationSection\" WHERE cruise_id=? AND status='SUBMITTED'", id);
        dependencies.add(dependency("CRUISE_PLAN_APPROVAL", editable ? 0 : 1, true, false,
                "Kế hoạch đã gửi/duyệt hoặc không ở trạng thái được sửa; dùng quy trình thu hồi/yêu cầu sửa đổi hiện có."));
        dependencies.add(dependency("PREPARATION_SUBMISSION", submitted, true, true,
                "Có hồ sơ chuẩn bị đang chờ xác nhận; cần trả về hoặc thu hồi trước khi đổi tàu."));
        dependencies.add(dependency("PREPARATION_SIGNOFF", confirmed, false, false,
                "Nếu thao tác được phép, các hồ sơ đã xác nhận sẽ được yêu cầu bổ sung theo quy trình hiện hành."));
        dependencies.add(dependency("READINESS_FINGERPRINT", ready ? 1 : 0, false, false,
                "Xác nhận sẵn sàng hiện hữu gắn với tàu; thay đổi được phép sẽ làm xác nhận cũ hết hiệu lực."));
        List<String> blockers = new ArrayList<>();
        List<ShipAssignmentSafetyResponse.ActionableBlocker> actionableBlockers = new ArrayList<>();
        if (changed) {
            dependencies.stream().filter(Dependency::blocking).forEach(dep -> {
                blockers.add(dep.reason());
                actionableBlockers.add(new ShipAssignmentSafetyResponse.ActionableBlocker(
                        dep.category(), targetForCategory(dep.category()), dep.count(), dep.reason(),
                        recommendedActionForCategory(dep.category())));
            });
        } else if (!editable) {
            String msg = "Kế hoạch hiện không cho phép sửa phân công tàu.";
            blockers.add(msg);
            actionableBlockers.add(new ShipAssignmentSafetyResponse.ActionableBlocker(
                    "CRUISE_PLAN_APPROVAL", "CruisePlanReview", 1, msg,
                    "Thu hồi kế hoạch hoặc yêu cầu chỉnh sửa về trạng thái DRAFT/REVISION_REQUESTED."));
        }
        boolean validState = "UNASSIGN".equals(operation) ? "DRAFT".equals(cruiseStatus)
                : List.of("DRAFT", "PUBLISHED").contains(cruiseStatus);
        if (!validState) {
            String msg = "Trạng thái chuyến khởi hành không cho phép thao tác phân công này.";
            blockers.add(msg);
            actionableBlockers.add(new ShipAssignmentSafetyResponse.ActionableBlocker(
                    "CRUISE_STATE", "Cruise", 1, msg,
                    "Chỉ thay đổi phân công tàu khi chuyến ở trạng thái cho phép."));
        }
        var categories = new ArrayList<String>();
        if (changed) dependencies.stream().filter(Dependency::blocking).map(Dependency::category).forEach(categories::add);
        if (!editable && !categories.contains("CRUISE_PLAN_APPROVAL")) categories.add("CRUISE_PLAN_APPROVAL");
        if (!validState) categories.add("CRUISE_STATE");
        List<String> postChangeReviewItems = changed && blockers.isEmpty()
                ? List.of(
                        "REVIEW_NEW_SHIP_CABINS",
                        "REVIEW_CABIN_RATE_PROPOSALS",
                        "REVIEW_SHIP_AREAS_AND_POS",
                        "REVIEW_WORKFORCE_REQUIREMENT")
                : List.of();
        return new ShipAssignmentSafetyResponse(id, currentShipId, requestedShipId, operation, changed, blockers.isEmpty(),
                List.copyOf(dependencies), List.copyOf(categories), List.copyOf(blockers),
                new ShipAssignmentSafetyResponse.ApprovalImpact(planStatus, ready, confirmed, submitted, changed,
                        "Chỉ khi thao tác được phép: giữ lịch trình và chương trình chung, hủy xác nhận cũ và yêu cầu rà soát cabin, giá cabin, khu vực, POS và định mức nhân sự của tàu mới."),
                List.copyOf(actionableBlockers),
                postChangeReviewItems);
    }

    private static String targetForCategory(String category) {
        return switch (category) {
            case "CONFIRMED_BOOKINGS", "PASSENGER_COMMITMENTS", "DRAFT_HOLDS", "BOOKING_HISTORY", "CABIN_ASSIGNMENTS", "PURCHASED_FARE_SNAPSHOTS" -> "Booking";
            case "ACTIVITY_SHIP_LOCATION", "ACTIVITY_LOCATION_UNRESOLVED" -> "OnboardActivity";
            case "SERVICE_CONFIGURATION" -> "ServiceSchedule";
            case "SERVICE_LOCATIONS" -> "CruiseServiceLocationRequest";
            case "SHIP_MODEL_BINDING" -> "ShipModelObject";
            case "STAFFING_WORKFLOW" -> "StaffingRequest";
            case "CRUISE_PLAN_APPROVAL" -> "CruisePlanReview";
            case "PREPARATION_SUBMISSION" -> "CruisePreparationSection";
            case "CABIN_PRICING_CONFIGURATION" -> "CruisePricingPolicy";
            default -> "CruisePackage";
        };
    }

    private static String recommendedActionForCategory(String category) {
        return switch (category) {
            case "CONFIRMED_BOOKINGS", "PASSENGER_COMMITMENTS", "DRAFT_HOLDS", "BOOKING_HISTORY", "CABIN_ASSIGNMENTS", "PURCHASED_FARE_SNAPSHOTS" ->
                    "Không được đổi tàu trực tiếp khi chuyến đã có booking hoặc lịch sử đặt chỗ.";
            case "ACTIVITY_SHIP_LOCATION", "SHIP_MODEL_BINDING" ->
                    "Gỡ liên kết boong/cabin/khu vực vật lý khỏi các hoạt động hoặc khu vực nhân sự trước khi đổi tàu.";
            case "SERVICE_LOCATIONS" ->
                    "Rút các đề nghị bố trí dịch vụ trên boong (CruiseServiceLocationRequest) trước khi đổi tàu.";
            case "STAFFING_WORKFLOW" ->
                    "Trả về hoặc hủy yêu cầu nhân sự đang xử lý (StaffingRequest) trước khi đổi tàu.";
            case "CRUISE_PLAN_APPROVAL", "PREPARATION_SUBMISSION" ->
                    "Thu hồi hoặc trả về hồ sơ chuẩn bị về trạng thái nháp trước khi đổi tàu.";
            default -> "Rà soát và gỡ các phụ thuộc gắn với tàu hiện tại trước khi đổi tàu.";
        };
    }

    public boolean requiresImpact(UUID id) {
        return !downstreamBlockers(id).isEmpty()
                || exists("SELECT EXISTS(SELECT 1 FROM \"OnboardActivity\" WHERE cruise_id=?)", id);
    }

    public List<String> downstreamBlockers(UUID id) {
        return assess(id, null, "CHANGE").blockers();
    }

    public ShipAssignmentSafetyResponse requireSafeDownstream(UUID id, UUID requestedShipId, String operation) {
        var safety = assess(id, requestedShipId, operation);
        if (!safety.canProceed()) {
            throw new BusinessException(HttpStatus.CONFLICT, "SHIP_CHANGE_IMPACT_BLOCKED",
                    "Chưa thể thay đổi phân công tàu khi dữ liệu phụ thuộc chưa có cơ chế chuyển đổi an toàn.",
                    Map.of("blockers", safety.blockers(), "shipAssignmentSafety", safety));
        }
        return safety;
    }

    private Dependency dependency(String category, long count, boolean blocks, boolean clarification, String reason) {
        return new Dependency(category, count, count > 0 && blocks, count > 0 && clarification, reason);
    }

    private long count(String sql, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, args));
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }
}
