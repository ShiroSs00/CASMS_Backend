package com.casms.activity.controller;

import com.casms.activity.entity.*;
import com.casms.activity.service.ActivityService;
import com.casms.activity.service.RegistrationRecoveryService;
import com.casms.activity.service.RegistrationRecoveryService.Kind;
import com.casms.common.response.ApiResponse;
import com.casms.cruisepackage.service.CruisePackageEntitlementService;
import com.casms.cruisepackage.service.CruisePackageEntitlementService.OperationEntitlement;
import com.casms.security.principal.CasmsPrincipal;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.casms.activity.enums.OnboardActivityCategory;
import com.casms.ship.service.CruisePlanOperationsAccess;

@RestController
@RequestMapping("/activities")
@RequiredArgsConstructor
@Tag(
        name = "Activity Management",
        description = "Quản lý hoạt động trên tàu, đăng ký tham gia và điểm danh hành khách")
public class ActivityController {
    private final ActivityService service;
    private final RegistrationRecoveryService registrationRecovery;
    private final CruisePlanOperationsAccess cruiseAccess;
    private final CruisePackageEntitlementService fareEntitlements;

    @GetMapping("/registrations/{id}/fare-entitlement")
    @PreAuthorize("hasAnyAuthority('ACTIVITY_REGISTRATION','ACTIVITY_ATTENDANCE','REGISTRATION_MANAGE')")
    public ApiResponse<OperationEntitlement> fareEntitlement(@PathVariable UUID id,Authentication auth) {
        var principal=(CasmsPrincipal)auth.getPrincipal();
        var registration=service.getRegistration(id,principal.getUserId(),principal.isStaff());
        return ApiResponse.success(new OperationEntitlement(id,
                fareEntitlements.operationGrant(registration.getFareBenefitSnapshotId(),registration.getBookingPassenger().getBookingPassengerId())));
    }

    public record DefinitionRequest(@NotBlank @Size(max=200) String name,@Size(max=1000) String description) {}
    public record DefinitionView(UUID id,String name,String unitCode) {}
    @PostMapping("/definitions")
    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER') and hasAuthority('ACTIVITY_CREATE')")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DefinitionView> createDefinition(@Valid @RequestBody DefinitionRequest input) {
        var a=service.createDefinition(input.name(),input.description());
        return ApiResponse.success(new DefinitionView(a.getOnboardActivityId(),a.getActivityName(),null));
    }
    @Schema(name = "ActivityRequest", description = "Thông tin tạo hoặc cập nhật hoạt động trên tàu")
    public record ActivityRequest(
            @Schema(description = "Tên hoạt động", example = "Yoga buổi sáng")
                    @NotBlank
                    @Size(max = 200)
                    String activityName,
            @Schema(description = "Mô tả hoạt động") @Size(max = 1000) String description,
            @Schema(description = "Thời gian bắt đầu (ISO-8601)") @NotNull Instant startTime,
            @Schema(description = "Thời gian kết thúc (ISO-8601)") @NotNull Instant endTime,
            @Schema(description = "Địa điểm tổ chức (text)") @Size(max = 250) String location,
            @Size(max = 255) String meetingPoint,
            @Schema(description = "ID tầng (deck) nơi diễn ra — VD: tầng có spa, nhà hàng")
                    UUID deckId,
            @Schema(description = "ID phòng/cabin cụ thể nơi diễn ra — VD: phòng spa 201")
                    UUID cabinId,
            @Schema(description = "Sức chứa tối đa", example = "30") @NotNull @Positive
                    Integer capacity,
            @Schema(description = "Giá tham gia (mặc định 0.0)") @DecimalMin("0.0")
                    BigDecimal price,
            @Schema(description = "Đơn vị tiền tệ của hoạt động (VND hoặc USD, mặc định USD khi tạo)", example = "VND")
                    @Size(min = 3, max = 3)
                    String currencyCode,
            @Schema(description = "ID chuyến du thuyền") @NotNull UUID cruiseId,
            @Schema(description = "Số nhân viên phục vụ cần cho hoạt động", example = "2") @Positive
                    Integer requiredStaffCount) {
        public ActivityRequest(
                String activityName, String description, Instant startTime, Instant endTime,
                String location, String meetingPoint, UUID deckId, UUID cabinId,
                Integer capacity, BigDecimal price, String currencyCode, UUID cruiseId) {
            this(activityName, description, startTime, endTime, location, meetingPoint,
                    deckId, cabinId, capacity, price, currencyCode, cruiseId, null);
        }
    }

    @Schema(description="Independent activity catalog; schedule and staff are assigned on the cruise occurrence")
    public record ActivityCatalogRequest(
            @NotBlank @Size(max=200) String activityName,
            @Size(max=1000) String description,
            OnboardActivityCategory category,
            @NotNull @Positive Integer capacity,
            @DecimalMin("0.0") BigDecimal price,
            @Size(min=3,max=3) String currencyCode,
            @Null(message="Set startTime on the cruise schedule, not the catalog") Instant startTime,
            @Null(message="Set endTime on the cruise schedule, not the catalog") Instant endTime,
            @Null UUID cruiseId, @Null UUID deckId, @Null UUID cabinId, @Null String location,
            @Null UUID responsibleUserId,
            @Positive Integer requiredStaffCount) {
        public ActivityCatalogRequest(
                String activityName, String description, OnboardActivityCategory category,
                Integer capacity, BigDecimal price, String currencyCode, Instant startTime, Instant endTime,
                UUID cruiseId, UUID deckId, UUID cabinId, String location, UUID responsibleUserId) {
            this(activityName, description, category, capacity, price, currencyCode, startTime, endTime,
                    cruiseId, deckId, cabinId, location, responsibleUserId, null);
        }
    }

    public record ActivityScheduleRequest(
            @NotNull UUID sourceActivityId,
            @NotNull Instant startTime, @NotNull Instant endTime,
            @NotBlank @Size(max=250) String location,
            UUID deckId, UUID cabinId, @Positive Integer capacity,
            @Size(max=255) String meetingPoint,
            @Positive Integer requiredStaffCount) {
        public ActivityScheduleRequest(
                UUID sourceActivityId, Instant startTime, Instant endTime, String location,
                UUID deckId, UUID cabinId, Integer capacity, String meetingPoint) {
            this(sourceActivityId, startTime, endTime, location, deckId, cabinId, capacity, meetingPoint, null);
        }
    }

    @GetMapping("/catalog")
    @PreAuthorize("hasAuthority('ACTIVITY_READ') or (hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_UPDATE_DRAFT'))")
    public ApiResponse<List<ActivityView>> catalog() {
        return ApiResponse.success(service.catalog().stream().map(ActivityView::of).toList());
    }

    @PutMapping("/catalog/{id}")
    @PreAuthorize("hasAuthority('ACTIVITY_UPDATE')")
    public ApiResponse<ActivityView> updateCatalog(@PathVariable UUID id, @Valid @RequestBody ActivityCatalogRequest r) {
        return ApiResponse.success(ActivityView.of(service.saveCatalog(id, catalogEntity(r))));
    }

    private static OnboardActivity catalogEntity(ActivityCatalogRequest r) {
        var a = new OnboardActivity();
        a.setActivityName(r.activityName()); a.setDescription(r.description()); a.setCategory(r.category());
        a.setCapacity(r.capacity()); a.setPrice(r.price()); a.setCurrencyCode(r.currencyCode());
        if (r.requiredStaffCount() != null) a.setRequiredStaffCount(r.requiredStaffCount());
        return a;
    }

    @Schema(
            name = "ActivityRegistrationRequest",
            description = "Thông tin đăng ký hoạt động hoặc tour tham quan")
    public record RegistrationRequest(
            @Schema(description = "ID hành khách trong booking") @NotNull UUID bookingPassengerId,
            @Schema(description = "Số lượng chỗ đăng ký", example = "1") @Positive
                    Integer quantity) {}

    @Schema(
            name = "ActivityRegistrationUpdateRequest",
            description = "Thông tin cập nhật đăng ký đang chờ xử lý")
    public record RegistrationUpdateRequest(
            @Schema(description = "Số lượng chỗ đăng ký mới") @Positive Integer quantity,
            @Schema(description = "Ghi chú") @Size(max = 500)
                    String notes) {}

    public record ActivityView(
            UUID id,
            String code,
            String name,
            String description,
            Instant startTime,
            Instant endTime,
            String location,
            String meetingPoint,
            UUID deckId,
            Integer deckNumber,
            String deckName,
            UUID cabinId,
            String cabinNumber,
            Integer capacity,
            BigDecimal price,
            String currencyCode,
            String status,
            UUID cruiseId, boolean catalogEntry, UUID sourceActivityId, UUID areaId,
            OnboardActivityCategory category, UUID responsibleUserId,
            Integer requiredStaffCount) {
        public static ActivityView of(OnboardActivity a) {
            return new ActivityView(
                    a.getOnboardActivityId(),
                    a.getActivityCode(),
                    a.getActivityName(),
                    a.getDescription(),
                    a.getStartTime(),
                    a.getEndTime(),
                    a.getLocation(),
                    a.getMeetingPoint(),
                    a.getDeck() != null ? a.getDeck().getDeckId() : null,
                    a.getDeck() != null ? a.getDeck().getDeckNumber() : null,
                    a.getDeck() != null ? a.getDeck().getDeckName() : null,
                    a.getCabin() != null ? a.getCabin().getCabinId() : null,
                    a.getCabin() != null ? a.getCabin().getCabinNumber() : null,
                    a.getCapacity(),
                    a.getPrice(),
                    a.getCurrencyCode(),
                    a.getStatus().name(),
                    a.getCruise() != null ? a.getCruise().getCruiseId() : null, a.isCatalogEntry(), a.getSourceActivityId(), a.getAreaObjectId(), a.getCategory(), a.getResponsibleUserId(),
                    a.getRequiredStaffCount() == null ? 1 : a.getRequiredStaffCount());
        }
    }

    public record RegistrationView(
            UUID id,
            UUID passengerId,
            UUID bookingPassengerId,
            UUID activityId,
            UUID excursionId,
            Integer quantity,
            String status,
            String notes,
            Instant registeredAt) {
        public static RegistrationView of(Registration r) {
            return new RegistrationView(
                    r.getRegistrationId(),
                    r.getPassenger().getPassengerId(),
                    r.getBookingPassenger().getBookingPassengerId(),
                    r.getOnboardActivity() == null
                            ? null
                            : r.getOnboardActivity().getOnboardActivityId(),
                    r.getShoreExcursion() == null
                            ? null
                            : r.getShoreExcursion().getShoreExcursionId(),
                    r.getQuantity(),
                    r.getStatus().name(),
                    r.getNotes(),
                    r.getRegistrationTime());
        }
    }

    public record ParticipationView(
            UUID id,
            UUID registrationId,
            String status,
            Instant checkInTime,
            Instant checkOutTime) {
        public static ParticipationView of(Participation p) {
            return new ParticipationView(
                    p.getParticipationId(),
                    p.getRegistration().getRegistrationId(),
                    p.getStatus().name(),
                    p.getCheckInTime(),
                    p.getCheckOutTime());
        }
    }

    public record ActivityAvailabilityView(
            UUID activityId,
            Integer capacity,
            Integer availableSeats,
            String status,
            Integer physicalRemaining,
            boolean acceptingRegistrations,
            String registrationBlocker,
            boolean canManageLifecycle,
            String lifecycleBlocker,
            String cruiseStatus) {
        public ActivityAvailabilityView(UUID activityId, Integer capacity, Integer availableSeats, String status) {
            this(
                    activityId,
                    capacity,
                    availableSeats,
                    status,
                    availableSeats,
                    "OPEN".equals(status) && availableSeats != null && availableSeats > 0,
                    null,
                    true,
                    null,
                    null);
        }

        public static ActivityAvailabilityView of(ActivityService.ActivityAvailabilityDetail detail) {
            return new ActivityAvailabilityView(
                    detail.activityId(),
                    detail.capacity(),
                    detail.availableSeats(),
                    detail.status(),
                    detail.physicalRemaining(),
                    detail.acceptingRegistrations(),
                    detail.registrationBlocker(),
                    detail.canManageLifecycle(),
                    detail.lifecycleBlocker(),
                    detail.cruiseStatus());
        }
    }

    public record ActivityScheduleCheckView(
            UUID activityId, boolean conflictFree, long conflicts) {}

    @Operation(
            summary = "Danh sách hoạt động",
            description = "Lấy danh sách các hoạt động trên tàu")
    @PreAuthorize("hasAuthority('ACTIVITY_READ')")
    @GetMapping
    public ApiResponse<List<ActivityView>> list() {
        var scope = cruiseAccess.visibleCruises();
        return ApiResponse.success(service.listActivities().stream()
                .filter(a -> a.getCruise() != null && (scope == null || scope.contains(a.getCruise().getCruiseId())))
                .map(ActivityView::of).toList());
    }

    @Operation(summary = "Chi tiết hoạt động", description = "Lấy thông tin một hoạt động theo ID")
    @PreAuthorize("hasAuthority('ACTIVITY_READ')")
    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ApiResponse<ActivityView> get(
            @Parameter(description = "ID hoạt động", required = true) @PathVariable UUID id) {
        return ApiResponse.success(ActivityView.of(service.activity(id)));
    }

    @Operation(
            summary = "Kiểm tra chỗ còn trống",
            description = "Trả về sức chứa, số chỗ còn lại và trạng thái hoạt động")
    @PreAuthorize("hasAuthority('ACTIVITY_READ')")
    @GetMapping("/{id}/availability")
    public ApiResponse<ActivityAvailabilityView> availability(
            @Parameter(description = "ID hoạt động", required = true) @PathVariable UUID id) {
        return ApiResponse.success(ActivityAvailabilityView.of(service.availabilityDetail(id)));
    }

    @Operation(
            summary = "Kiểm tra lịch hoạt động",
            description = "Kiểm tra xung đột lịch của hoạt động tại cùng địa điểm trên cùng chuyến")
    @PreAuthorize("hasAuthority('ACTIVITY_READ')")
    @GetMapping("/{id}/schedule-check")
    public ApiResponse<ActivityScheduleCheckView> scheduleCheck(
            @Parameter(description = "ID hoạt động", required = true) @PathVariable UUID id) {
        long conflicts = service.scheduleConflicts(id);
        return ApiResponse.success(new ActivityScheduleCheckView(id, conflicts == 0, conflicts));
    }

    @Operation(summary = "Tạo hoạt động", description = "Tạo danh mục hoạt động độc lập; gắn lịch và người phụ trách trong chuyến sau")
    @PreAuthorize("hasAuthority('ACTIVITY_CREATE')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ActivityView> create(@Valid @RequestBody ActivityCatalogRequest r) {
        return ApiResponse.success(ActivityView.of(service.saveCatalog(null, catalogEntity(r))));
    }

    @Operation(summary = "Cập nhật hoạt động", description = "Cập nhật thông tin hoạt động theo ID")
    @PreAuthorize("hasAuthority('ACTIVITY_UPDATE')")
    @PutMapping("/{id}")
    public ApiResponse<ActivityView> update(
            @Parameter(description = "ID hoạt động", required = true) @PathVariable UUID id,
            @Valid @RequestBody ActivityRequest r) {
        OnboardActivity a = new OnboardActivity();
        apply(a, r);
        return ApiResponse.success(
                ActivityView.of(service.updateActivity(id, a, r.deckId(), r.cabinId())));
    }

    @Operation(
            summary = "Xóa hoạt động",
            description = "Xóa hoạt động theo ID khi đáp ứng các điều kiện nghiệp vụ")
    @PreAuthorize("hasAuthority('ACTIVITY_UPDATE')")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "ID hoạt động", required = true) @PathVariable UUID id) {
        service.deleteActivity(id);
    }

    @Operation(
            summary = "Chuyển trạng thái hoạt động",
            description =
                    "Thực hiện hành động vòng đời hoạt động: open, start, complete hoặc cancel")
    @PreAuthorize("hasAuthority('ACTIVITY_LIFECYCLE')")
    @PostMapping("/{id}/actions/{action}")
    public ApiResponse<ActivityView> lifecycle(
            @Parameter(description = "ID hoạt động", required = true) @PathVariable UUID id,
            @Parameter(
                            description = "Hành động: open, start, complete hoặc cancel",
                            required = true)
                    @PathVariable
                    String action) {
        return ApiResponse.success(ActivityView.of(service.lifecycle(id, action)));
    }

    @Operation(
            summary = "Danh sách đăng ký",
            description =
                    "Lấy danh sách đăng ký; hành khách chỉ xem đăng ký của mình, nhân viên có thể"
                        + " lọc theo hoạt động")
    @PreAuthorize("hasAnyAuthority('ACTIVITY_ATTENDANCE', 'ACTIVITY_REGISTRATION')")
    @GetMapping("/registrations")
    public ApiResponse<List<RegistrationView>> registrations(
            @Parameter(description = "Lọc theo ID hoạt động") @RequestParam(required = false)
                    UUID activityId,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                service.listRegistrations(activityId, p.getUserId(), p.isStaff()).stream()
                        .map(RegistrationView::of)
                        .toList());
    }

    @Operation(
            summary = "Chi tiết đăng ký",
            description = "Lấy thông tin đăng ký theo ID với kiểm tra quyền sở hữu")
    @PreAuthorize("hasAnyAuthority('ACTIVITY_ATTENDANCE', 'ACTIVITY_REGISTRATION')")
    @GetMapping("/registrations/{id}")
    public ApiResponse<RegistrationView> registration(
            @Parameter(description = "ID đăng ký", required = true) @PathVariable UUID id,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                RegistrationView.of(service.getRegistration(id, p.getUserId(), p.isStaff())));
    }

    @Operation(
            summary = "Đăng ký hoạt động trên tàu",
            description = "Tạo đăng ký tham gia hoạt động cho hành khách trong booking")
    @PreAuthorize("hasAuthority('ACTIVITY_REGISTRATION')")
    @PostMapping("/{id}/registrations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RegistrationView> register(
            @Parameter(description = "ID hoạt động", required = true) @PathVariable UUID id,
            @Valid @RequestBody RegistrationRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                RegistrationView.of(
                        registrationRecovery.register(p,
                                Kind.ACTIVITY,
                                r.bookingPassengerId(), id, r.quantity(), key)));
    }

    @Operation(
            summary = "Đăng ký tour tham quan",
            description = "Tạo đăng ký tour trên bờ cho hành khách trong booking")
    @PreAuthorize("hasAuthority('EXCURSION_BOOKING')")
    @PostMapping("/excursions/{id}/registrations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RegistrationView> registerExcursion(
            @Parameter(description = "ID tour tham quan", required = true) @PathVariable UUID id,
            @Valid @RequestBody RegistrationRequest r,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                RegistrationView.of(
                        registrationRecovery.register(p,
                                Kind.EXCURSION,
                                r.bookingPassengerId(), id, r.quantity(), key)));
    }

    @PreAuthorize("hasAnyAuthority('ACTIVITY_REGISTRATION','EXCURSION_BOOKING')")
    @GetMapping("/registrations/by-operation-key")
    public ApiResponse<RegistrationView> recoverRegistration(@RequestParam String key, Authentication auth) {
        var actor = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(RegistrationView.of(registrationRecovery.recover(actor, key)));
    }

    @Operation(
            summary = "Xác nhận đăng ký",
            description = "Xác nhận đăng ký đang chờ và tạo bản ghi tham gia")
    @PreAuthorize("hasAuthority('ACTIVITY_REGISTRATION')")
    @PostMapping("/registrations/{id}/confirm")
    public ApiResponse<RegistrationView> confirm(
            @Parameter(description = "ID đăng ký", required = true) @PathVariable UUID id,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                RegistrationView.of(service.confirmRegistration(id, p.getUserId(), p.isStaff())));
    }

    @Operation(
            summary = "Cập nhật đăng ký",
            description = "Cập nhật số lượng hoặc ghi chú khi đăng ký còn ở trạng thái chờ")
    @PreAuthorize("hasAuthority('ACTIVITY_REGISTRATION')")
    @PutMapping("/registrations/{id}")
    public ApiResponse<RegistrationView> updateRegistration(
            @Parameter(description = "ID đăng ký", required = true) @PathVariable UUID id,
            @Valid @RequestBody RegistrationUpdateRequest r,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                RegistrationView.of(
                        service.updatePending(
                                id, r.quantity(), r.notes(), p.getUserId(), p.isStaff())));
    }

    @Operation(summary = "Hủy đăng ký", description = "Hủy đăng ký tham gia kèm lý do tùy chọn")
    @PreAuthorize("hasAuthority('ACTIVITY_REGISTRATION')")
    @PostMapping("/registrations/{id}/cancel")
    public ApiResponse<RegistrationView> cancel(
            @Parameter(description = "ID đăng ký", required = true) @PathVariable UUID id,
            @Parameter(description = "Lý do hủy") @RequestParam(required = false) String reason,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                RegistrationView.of(
                        service.cancelRegistration(id, reason, p.getUserId(), p.isStaff())));
    }

    @Operation(
            summary = "Danh sách lượt tham gia",
            description = "Lấy danh sách bản ghi tham gia hoạt động")
    @PreAuthorize("hasAuthority('ACTIVITY_ATTENDANCE')")
    @GetMapping("/participations")
    public ApiResponse<List<ParticipationView>> participations() {
        return ApiResponse.success(
                service.listParticipations().stream().map(ParticipationView::of).toList());
    }

    @Operation(
            summary = "Chi tiết lượt tham gia",
            description = "Lấy trạng thái điểm danh của một lượt tham gia theo ID")
    @PreAuthorize("hasAuthority('ACTIVITY_ATTENDANCE')")
    @GetMapping("/participations/{id}")
    public ApiResponse<ParticipationView> participation(
            @Parameter(description = "ID lượt tham gia", required = true) @PathVariable UUID id) {
        return ApiResponse.success(ParticipationView.of(service.participation(id)));
    }

    @Operation(
            summary = "Cập nhật điểm danh",
            description = "Thực hiện check-in, checkout, complete hoặc no-show cho lượt tham gia")
    @PreAuthorize("hasAuthority('ACTIVITY_ATTENDANCE')")
    @PostMapping("/participations/{id}/{action}")
    public ApiResponse<ParticipationView> attendance(
            @Parameter(description = "ID lượt tham gia", required = true) @PathVariable UUID id,
            @Parameter(
                            description = "Hành động: check-in, checkout, complete hoặc no-show",
                            required = true)
                    @PathVariable
                    String action) {
        return ApiResponse.success(ParticipationView.of(service.attendance(id, action)));
    }

    private static void apply(OnboardActivity a, ActivityRequest r) {
        a.setActivityName(r.activityName());
        a.setDescription(r.description());
        a.setStartTime(r.startTime());
        a.setEndTime(r.endTime());
        a.setLocation(r.location());
        a.setMeetingPoint(r.meetingPoint());
        a.setCapacity(r.capacity());
        a.setPrice(r.price());
        a.setCurrencyCode(r.currencyCode());
        a.setRequiredStaffCount(r.requiredStaffCount());
        // deck/cabin sẽ được resolve trong service — ở đây chỉ ghi nhận ID request
    }
}
