package com.casms.servicepackage.controller;

import com.casms.common.exception.ResourceNotFoundException;
import com.casms.common.response.ApiResponse;
import com.casms.cruisepackage.service.CruisePackageEntitlementService;
import com.casms.cruisepackage.service.CruisePackageEntitlementService.OperationEntitlement;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.repository.BookingAgentCruiseScope;
import com.casms.servicepackage.dto.OperationalWindowDtos;
import com.casms.servicepackage.dto.ServiceOperatingWindow;
import com.casms.servicepackage.entity.*;
import com.casms.servicepackage.entity.Service;
import com.casms.servicepackage.enums.*;
import com.casms.servicepackage.repository.ServiceCategoryRepository;
import com.casms.servicepackage.service.CruiseServiceOperationalWindowService;
import com.casms.servicepackage.service.ServiceCatalogReadService;
import com.casms.servicepackage.service.ServiceRequestService;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import com.casms.servicepackage.service.ServicepackageService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import com.casms.servicepackage.enums.ServiceOperatingPeriod;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;

@RestController
@RequestMapping("/servicepackage")
@RequiredArgsConstructor
public class ServicepackageController {

    private final ServicepackageService service;
    private final ServiceRequestService serviceRequests;
    private final com.casms.servicepackage.service.ServiceRequestScope requestScope;
    private final ServiceCatalogReadService catalogReads;
    private final ServiceScheduleManagementService scheduleManagement;
    private final ServiceCategoryRepository categoryRepository;
    private final CruisePackageEntitlementService fareEntitlements;
    @Autowired(required = false)
    private CruiseServiceOperationalWindowService operationalWindows;

    @PreAuthorize("hasAnyAuthority('SERVICE_READ','SERVICE_UPDATE','CRUISE_READ')")
    @GetMapping("/services/{serviceId}/operational-windows")
    public ApiResponse<List<OperationalWindowDtos.OperationalWindowView>> serviceOperationalWindows(
            @PathVariable UUID serviceId) {
        if (operationalWindows == null) return ApiResponse.success(List.of());
        return ApiResponse.success(operationalWindows.listByService(serviceId));
    }
 @PreAuthorize("hasAnyAuthority('SERVICE_REQUEST_READ','SERVICE_REQUEST_CREATE','SERVICE_REQUEST_EXECUTE')")
 @GetMapping("/requests/{id}/fare-entitlement")
 public ApiResponse<OperationEntitlement> requestEntitlement(@PathVariable UUID id,Authentication auth){
  var principal=(CasmsPrincipal)auth.getPrincipal();var request=requestScope.get(id,principal);
  return ApiResponse.success(new OperationEntitlement(id,fareEntitlements.operationGrant(request.getFareBenefitSnapshotId(),request.getBookingPassenger()==null?null:request.getBookingPassenger().getBookingPassengerId())));
 }


    // ==========================================
    // DTO & VIEW DEFINITIONS
    // ==========================================

    public record ServiceCatalogDto(
            @NotBlank @Size(max = 200) String serviceName,
            @Size(max = 1000) String description,
            @NotBlank @Size(max = 50) String serviceType,
            @DecimalMin("0.0") @Digits(integer = 12, fraction = 4) BigDecimal price,
            @Size(min = 3, max = 3) String currencyCode,
            @Positive Integer capacity,
            Boolean requiresSchedule,
            UUID categoryId,
            Boolean canBuyPreCruise,
            Boolean canBuyOnboard,
            Boolean canSellIndependently,
            @Size(max=30) String unitCode,
            ServiceUsagePolicy preCruiseUsagePolicy,
            @Positive Integer preCruiseUsageLimit,
            @Size(max=100) String usageTimeZone,
            Set<@NotNull ServiceOperatingPeriod> operatingPeriods,
            @Positive Integer defaultRequiredStaff,
            List<@NotNull @Valid ServiceOperatingWindow> operatingWindows,
            @Positive Integer durationMinutes,
            @PositiveOrZero Integer advanceNoticeMinutes) {
        public ServiceCatalogDto(String name, String description, String type, BigDecimal price,
                String currency, Integer capacity, Boolean scheduled, UUID categoryId,
                Boolean canBuyPreCruise, Boolean canBuyOnboard, Boolean canSellIndependently,
                String unitCode, ServiceUsagePolicy preCruiseUsagePolicy, Integer preCruiseUsageLimit,
                String usageTimeZone, Set<ServiceOperatingPeriod> operatingPeriods,
                Integer defaultRequiredStaff, List<ServiceOperatingWindow> operatingWindows) {
            this(name, description, type, price, currency, capacity, scheduled, categoryId, canBuyPreCruise,
                    canBuyOnboard, canSellIndependently, unitCode, preCruiseUsagePolicy, preCruiseUsageLimit,
                    usageTimeZone, operatingPeriods, defaultRequiredStaff, operatingWindows, null, null);
        }
        public ServiceCatalogDto(String name, String description, String type, BigDecimal price,
                String currency, Integer capacity, Boolean scheduled, UUID categoryId,
                Boolean canBuyPreCruise, Boolean canBuyOnboard, Boolean canSellIndependently,
                String unitCode, ServiceUsagePolicy preCruiseUsagePolicy, Integer preCruiseUsageLimit,
                String usageTimeZone, Set<ServiceOperatingPeriod> operatingPeriods,
                Integer defaultRequiredStaff) {
            this(name, description, type, price, currency, capacity, scheduled, categoryId,
                    canBuyPreCruise, canBuyOnboard, canSellIndependently, unitCode,
                    preCruiseUsagePolicy, preCruiseUsageLimit, usageTimeZone, operatingPeriods,
                    defaultRequiredStaff, null);
        }
        public ServiceCatalogDto(String name, String description, String type, BigDecimal price,
                String currency, Integer capacity, Boolean scheduled, UUID categoryId,
                Boolean canBuyPreCruise, Boolean canBuyOnboard, Boolean canSellIndependently,
                String unitCode, ServiceUsagePolicy preCruiseUsagePolicy, Integer preCruiseUsageLimit,
                String usageTimeZone, Set<ServiceOperatingPeriod> operatingPeriods) {
            this(name, description, type, price, currency, capacity, scheduled, categoryId,
                    canBuyPreCruise, canBuyOnboard, canSellIndependently, unitCode,
                    preCruiseUsagePolicy, preCruiseUsageLimit, usageTimeZone, operatingPeriods, null);
        }
        public ServiceCatalogDto(String name, String description, String type, BigDecimal price,
                String currency, Integer capacity, Boolean scheduled, UUID categoryId, String unitCode) {
            this(name, description, type, price, currency, capacity, scheduled, categoryId,
                    null, null, null, unitCode, null, null, null, null, null);
        }
        public ServiceCatalogDto(String name, String description, String type, BigDecimal price,
                String currency, Integer capacity, Boolean scheduled, UUID categoryId) {
            this(name, description, type, price, currency, capacity, scheduled, categoryId,
                    null, null, null, null, null, null, null, null, null);
        }
    }

    public record ProductDto(
            @NotBlank @Size(max = 200) String productName,
            @Size(max = 1000) String description,
            @NotBlank @Size(max = 50) String productType,
            @NotNull @DecimalMin("0.0") @Digits(integer = 12, fraction = 4) BigDecimal unitPrice,
            @Size(min = 3, max = 3) String currencyCode) {}

    public record PackageDto(
            @NotBlank @Size(max = 200) String packageName,
            @Size(max = 1000) String description,
            @NotNull TourPackageType packageType,
            @NotNull @DecimalMin("0.0") @Digits(integer = 12, fraction = 4) BigDecimal price,
            @Size(min = 3, max = 3) String currencyCode,
            LocalDate startDate,
            LocalDate endDate) {}

    public record ServiceRequestDto(
            @NotNull UUID serviceId,
            UUID bookingPassengerId,
            UUID serviceScheduleId,
            @Positive Integer quantity,
            @Size(max = 500) String note,
            @Size(max = 100) String idempotencyKey) {}

    public record ServiceRequestUpdateDto(
            @NotNull @Positive Integer quantity, @Size(max = 500) String note) {}

    public record RescheduleServiceRequestInput(@NotNull UUID expectedScheduleId, @NotNull UUID scheduleId,
            @NotNull @Positive Integer quantity, @NotBlank @Size(max = 100) String idempotencyKey) {}

    public record ServiceFulfillmentDto(
            @Positive Integer fulfilledQuantity, @Size(max = 30) String unitCode, UUID assignedUserId) {
        public ServiceFulfillmentDto(Integer fulfilledQuantity, String unitCode) { this(fulfilledQuantity, unitCode, null); }
    }

    public record ServiceScheduleCreateDto(
            @NotNull UUID serviceId,
            UUID cruiseId,
            UUID cruiseStopId,
            UUID supplierId,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt,
            @NotBlank @Size(max = 250) String location,
            @NotNull @Positive Integer capacity,
            @Positive Integer requiredStaffCount) {
        public ServiceScheduleCreateDto(
                UUID serviceId, UUID cruiseId, UUID cruiseStopId, UUID supplierId,
                Instant startsAt, Instant endsAt, String location, Integer capacity) {
            this(serviceId, cruiseId, cruiseStopId, supplierId, startsAt, endsAt, location, capacity, null);
        }
    }

    public record ServiceRequestView(
            UUID id,
            UUID passengerId,
            UUID serviceId,
            UUID scheduleId,
            UUID bookingId,
            UUID bookingPassengerId,
            Integer quantity,
            BigDecimal unitPriceSnapshot,
            String currencySnapshot,
            String note,
            String status,
            UUID assignedUserId,
            Instant requestTime,
            Instant completedAt,
            String usageMode, ServiceUsagePolicy usagePolicySnapshot, Integer usageLimitSnapshot,
            String usageTimeZoneSnapshot, UUID fareBenefitSnapshotId, Integer fulfilledQuantity, String fulfillmentUnitCode,
            String serviceName, String passengerName, String bookingReference, String cruiseName,
            String shipName, Instant scheduledStart, Instant scheduledEnd, String location, String unitCode, Instant noShowAt) {
        public static ServiceRequestView of(ServiceRequest r) {
            return new ServiceRequestView(
                    r.getServiceRequestId(),
                    r.getPassenger().getPassengerId(),
                    r.getService().getServiceId(),
                    r.getServiceSchedule() == null
                            ? null
                            : r.getServiceSchedule().getServiceScheduleId(),
                    r.getBooking() == null ? null : r.getBooking().getBookingId(),
                    r.getBookingPassenger() == null
                            ? null
                            : r.getBookingPassenger().getBookingPassengerId(),
                    r.getQuantity(),
                    r.getUnitPriceSnapshot(),
                    r.getCurrencySnapshot(),
                    r.getNote(),
                    r.getStatus().name(),
                    r.getAssignedUser() == null ? null : r.getAssignedUser().getUserId(),
                    r.getRequestTime(),
                    r.getCompletedAt(), r.getUsageMode(), r.getUsagePolicySnapshot(), r.getUsageLimitSnapshot(),
                    r.getUsageTimeZoneSnapshot(), r.getFareBenefitSnapshotId(),
                    r.getUsageRecords().stream().mapToInt(ServiceUsage::getQuantity).sum(), r.getFareFulfillmentUnitCode(),
                    r.getService().getServiceName(), r.getPassenger().getFullName(),
                    r.getBooking() == null ? null : r.getBooking().getBookingReference(),
                    r.getBooking() == null ? null : r.getBooking().getCruise().getCruiseName(),
                    r.getBooking() == null || r.getBooking().getCruise().getShip() == null ? null : r.getBooking().getCruise().getShip().getShipName(),
                    r.getServiceSchedule() == null ? null : r.getServiceSchedule().getStartsAt(),
                    r.getServiceSchedule() == null ? null : r.getServiceSchedule().getEndsAt(),
                    r.getServiceSchedule() == null ? null : r.getServiceSchedule().getLocation(),
                    r.getFulfillmentUnitCodeSnapshot(), r.getNoShowAt());
        }
    }

    public record PackageAssignmentDto(@NotNull UUID tourPackageId) {}

    public record BenefitDto(@NotNull BenefitType benefitType) {}

    public record AssignmentView(
            UUID bookingPassengerId,
            UUID packageId,
            BigDecimal agreedPrice,
            String currency,
            Instant assignedAt) {
        static AssignmentView of(BookingPassengerPackage a) {
            return new AssignmentView(
                    a.getBookingPassengerId(),
                    a.getTourPackage().getTourPackageId(),
                    a.getAgreedPrice(),
                    a.getCurrency(),
                    a.getAssignedAt());
        }
    }

    public record PackageServiceView(
            UUID packageId, UUID serviceId, BenefitType benefitType,
            Integer quantityLimit, String unitCode, BigDecimal discountPercent,
            String ownerScope, String usagePeriod, String overagePolicy) {
        static PackageServiceView of(TourPackageService x) {
            return new PackageServiceView(
                    x.getTourPackage().getTourPackageId(),
                    x.getService().getServiceId(),
                    x.getBenefitType(), x.getQuantityLimit(), x.getUnitCode(), x.getDiscountPercent(),
                    x.getOwnerScope(), x.getUsagePeriod(), x.getOveragePolicy());
        }
    }

    public record PackageActivityView(
            UUID packageId, UUID activityId, BenefitType benefitType,
            Integer quantityLimit, String unitCode, String ownerScope,
            String usagePeriod, String overagePolicy) {
        static PackageActivityView of(TourPackageActivity x) {
            return new PackageActivityView(
                    x.getTourPackage().getTourPackageId(),
                    x.getOnboardActivity().getOnboardActivityId(),
                    x.getBenefitType(), x.getQuantityLimit(), x.getUnitCode(), x.getOwnerScope(),
                    x.getUsagePeriod(), x.getOveragePolicy());
        }
    }

    public record PackageExcursionView(
            UUID packageId, UUID excursionId, BenefitType benefitType,
            Integer quantityLimit, String unitCode, String ownerScope,
            String usagePeriod, String overagePolicy) {
        static PackageExcursionView of(TourPackageExcursion x) {
            return new PackageExcursionView(
                    x.getTourPackage().getTourPackageId(),
                    x.getShoreExcursion().getShoreExcursionId(),
                    x.getBenefitType(), x.getQuantityLimit(), x.getUnitCode(), x.getOwnerScope(),
                    x.getUsagePeriod(), x.getOveragePolicy());
        }
    }

    public record ServiceView(
            UUID id,
            String code,
            String name,
            String description,
            String type,
            BigDecimal price,
            String currency,
            Integer capacity,
            String status,
            boolean requiresSchedule,
            UUID categoryId,
            String categoryName,
            String unitCode,
            String applicabilityScope,
            boolean canBuyPreCruise, boolean canBuyOnboard, boolean canSellIndependently,
            ServiceUsagePolicy preCruiseUsagePolicy, Integer preCruiseUsageLimit, String usageTimeZone,
            Set<ServiceOperatingPeriod> operatingPeriods,
            Integer defaultRequiredStaff,
            List<ServiceOperatingWindow> operatingWindows,
            Integer durationMinutes, Integer advanceNoticeMinutes) {
        static ServiceView of(Service s) {
            return new ServiceView(
                    s.getServiceId(),
                    s.getServiceCode(),
                    s.getServiceName(),
                    s.getDescription(),
                    s.getServiceType(),
                    s.getPrice(),
                    s.getCurrencyCode(),
                    s.getCapacity(),
                    s.getStatus().name(),
                    s.isRequiresSchedule(),
                    s.getCategory() == null ? null : s.getCategory().getServiceCategoryId(),
                    s.getCategory() == null ? null : s.getCategory().getCategoryName(),
                    s.getUnitCode(),
                    s.getApplicabilityScope(), s.isCanBuyPreCruise(), s.isCanBuyOnboard(),
                    s.isCanSellIndependently(), s.getPreCruiseUsagePolicy(), s.getPreCruiseUsageLimit(),
                    s.getUsageTimeZone(), s.getOperatingPeriods(),
                    s.getDefaultRequiredStaff() == null ? 1 : s.getDefaultRequiredStaff(),
                    s.getOperatingWindows(), s.getDurationMinutes(), s.getAdvanceNoticeMinutes());
        }
    }

    public record ProductView(
            UUID id,
            String code,
            String name,
            String description,
            String type,
            BigDecimal price,
            String currency,
            String status) {
        static ProductView of(Product p) {
            return new ProductView(
                    p.getProductId(),
                    p.getProductCode(),
                    p.getProductName(),
                    p.getDescription(),
                    p.getProductType(),
                    p.getUnitPrice(),
                    p.getCurrencyCode(),
                    p.getStatus().name());
        }
    }

    public record PackageView(
            UUID id,
            String code,
            String name,
            String description,
            String type,
            BigDecimal price,
            String currency,
            String status,
            LocalDate startDate,
            LocalDate endDate) {
        static PackageView of(TourPackage p) {
            return new PackageView(
                    p.getTourPackageId(),
                    p.getPackageCode(),
                    p.getPackageName(),
                    p.getDescription(),
                    p.getPackageType().name(),
                    p.getPrice(),
                    p.getCurrencyCode(),
                    p.getStatus().name(),
                    p.getStartDate(),
                    p.getEndDate());
        }
    }

    public record ServiceAvailabilityView(
            UUID serviceId, Integer requestedQuantity, boolean available) {}

    public record ServiceCategoryView(UUID id, String code, String name, UUID parentCategoryId) {
        static ServiceCategoryView of(ServiceCategory c) {
            return new ServiceCategoryView(
                    c.getServiceCategoryId(),
                    c.getCategoryCode(),
                    c.getCategoryName(),
                    c.getParentCategory() == null
                            ? null
                            : c.getParentCategory().getServiceCategoryId());
        }
    }

    public record ServiceScheduleView(
            UUID id,
            String code,
            UUID serviceId,
            Instant startsAt,
            Instant endsAt,
            String location,
            Integer capacity,
            Integer requiredStaffCount,
            Integer remainingCapacity,
            String status,
            UUID cruiseId, UUID responsibleUserId,
            String cruiseName, String shipName, UUID cruiseStopId, String portName, String timeZoneId) {
        static ServiceScheduleView of(ServiceSchedule s, int remaining) {
            var cruise = s.getCruise();
            var stop = s.getCruiseStop();
            var port = stop == null ? null : stop.getPort();
            return new ServiceScheduleView(
                    s.getServiceScheduleId(),
                    s.getScheduleCode(),
                    s.getService().getServiceId(),
                    s.getStartsAt(),
                    s.getEndsAt(),
                    s.getLocation(),
                    s.getCapacity(),
                    s.getRequiredStaffCount() == null ? 1 : s.getRequiredStaffCount(),
                    remaining,
                    s.getStatus(),
                    cruise == null ? null : cruise.getCruiseId(),
                    s.getResponsibleUserId(),
                    cruise == null ? null : cruise.getCruiseName(),
                    cruise == null || cruise.getShip() == null ? null : cruise.getShip().getShipName(),
                    stop == null ? null : stop.getCruiseStopId(),
                    port == null ? null : port.getPortName(),
                    port == null ? null : port.getTimeZoneId());
        }
    }

    public record PackageEntitlementView(
            UUID id,
            UUID packageId,
            UUID categoryId,
            String benefitType,
            Integer quantityLimit,
            String unitCode,
            BigDecimal discountPercent,
            String ownerScope) {
        static PackageEntitlementView of(PackageEntitlement e) {
            return new PackageEntitlementView(
                    e.getPackageEntitlementId(),
                    e.getTourPackage().getTourPackageId(),
                    e.getServiceCategory().getServiceCategoryId(),
                    e.getBenefitType(),
                    e.getQuantityLimit(),
                    e.getUnitCode(),
                    e.getDiscountPercent(),
                    e.getOwnerScope());
        }
    }

    public record PackageBenefitsView(
            PackageView packageInfo,
            List<PackageServiceView> services,
            List<PackageActivityView> activities,
            List<PackageExcursionView> excursions,
            List<PackageEntitlementView> entitlements) {}

    // ==========================================
    // SERVICES ENDPOINTS
    // ==========================================

    @PreAuthorize("hasAnyAuthority('SERVICE_READ', 'POS_MANAGE')")
    @GetMapping("/services")
    public ApiResponse<List<ServiceView>> services() {
        return ApiResponse.success(service.services().stream().map(ServiceView::of).toList());
    }

    @PreAuthorize("hasAuthority('SERVICE_READ')")
    @GetMapping("/services/{id}")
    public ApiResponse<ServiceView> service(@PathVariable UUID id) {
        return ApiResponse.success(ServiceView.of(service.service(id)));
    }

    @PreAuthorize("hasAuthority('SERVICE_READ')")
    @GetMapping("/services/{id}/availability")
    public ApiResponse<ServiceAvailabilityView> serviceAvailability(
            @PathVariable UUID id, @RequestParam(defaultValue = "1") Integer quantity) {
        return ApiResponse.success(
                new ServiceAvailabilityView(id, quantity, service.serviceAvailable(id, quantity)));
    }

    @PreAuthorize("hasAuthority('SERVICE_READ')")
    @GetMapping("/service-categories")
    public ApiResponse<List<ServiceCategoryView>> serviceCategories() {
        return ApiResponse.success(
                catalogReads.categories().stream().map(ServiceCategoryView::of).toList());
    }

    @PreAuthorize("hasAuthority('SERVICE_READ')")
    @GetMapping("/services/{id}/schedules")
    public ApiResponse<List<ServiceScheduleView>> serviceSchedules(@PathVariable UUID id) {
        return ApiResponse.success(
                catalogReads.openSchedules(id).stream()
                        .map(s -> ServiceScheduleView.of(s, catalogReads.remainingCapacity(s)))
                        .toList());
    }

    @PreAuthorize("hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_UPDATE_DRAFT')")
    @PostMapping("/schedules")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ServiceScheduleView> createServiceSchedule(
            @Valid @RequestBody ServiceScheduleCreateDto r) {
        var s =
                scheduleManagement.create(
                        r.serviceId(),
                        r.cruiseId(),
                        r.cruiseStopId(),
                        r.supplierId(),
                        r.startsAt(),
                        r.endsAt(),
                        r.location(),
                        r.capacity(),
                        r.requiredStaffCount(),
                        false);
        return ApiResponse.success(ServiceScheduleView.of(s, s.getCapacity()));
    }

    @PreAuthorize("hasRole('ACTIVITY_SERVICE_MANAGER') and hasAuthority('SERVICE_CREATE')")
    @PostMapping("/services")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ServiceView> createService(@Valid @RequestBody ServiceCatalogDto r) {
        var s = new Service();
        apply(s, r);
        return ApiResponse.success(ServiceView.of(service.saveService(s)));
    }

    @PreAuthorize("hasAuthority('SERVICE_UPDATE')")
    @PutMapping("/services/{id}")
    public ApiResponse<ServiceView> updateService(
            @PathVariable UUID id, @Valid @RequestBody ServiceCatalogDto r) {
        var s = service.service(id);
        apply(s, r);
        return ApiResponse.success(ServiceView.of(service.saveService(s)));
    }

    @PreAuthorize("hasAnyAuthority('SERVICE_ACTIVATE', 'SERVICE_SUSPEND')")
    @PostMapping("/services/{id}/{action}")
    public ApiResponse<ServiceView> serviceStatus(
            @PathVariable UUID id, @PathVariable String action) {
        return ApiResponse.success(ServiceView.of(service.serviceStatus(id, action)));
    }

    @PreAuthorize("hasAuthority('SERVICE_DELETE_UNUSED')")
    @DeleteMapping("/services/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteService(@PathVariable UUID id) {
        service.deleteService(id);
    }

    // ==========================================
    // PRODUCTS ENDPOINTS
    // ==========================================

    @PreAuthorize("hasAuthority('PRODUCT_MANAGE') or hasRole('OPERATIONS_MANAGER')")
    @GetMapping("/products")
    public ApiResponse<List<ProductView>> products() {
        return ApiResponse.success(service.products().stream().map(ProductView::of).toList());
    }

    @PreAuthorize("hasAuthority('PRODUCT_MANAGE') or hasRole('OPERATIONS_MANAGER')")
    @GetMapping("/products/{id}")
    public ApiResponse<ProductView> product(@PathVariable UUID id) {
        return ApiResponse.success(ProductView.of(service.product(id)));
    }

    @PreAuthorize("hasAuthority('PRODUCT_MANAGE')")
    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProductView> createProduct(@Valid @RequestBody ProductDto r) {
        var p = new Product();
        apply(p, r);
        return ApiResponse.success(ProductView.of(service.saveProduct(p)));
    }

    @PreAuthorize("hasAuthority('PRODUCT_MANAGE')")
    @PutMapping("/products/{id}")
    public ApiResponse<ProductView> updateProduct(
            @PathVariable UUID id, @Valid @RequestBody ProductDto r) {
        var p = service.product(id);
        apply(p, r);
        return ApiResponse.success(ProductView.of(service.saveProduct(p)));
    }

    @PreAuthorize("hasAuthority('PRODUCT_MANAGE')")
    @PostMapping("/products/{id}/status/{action}")
    public ApiResponse<ProductView> productStatus(
            @PathVariable UUID id, @PathVariable String action) {
        return ApiResponse.success(ProductView.of(service.productStatus(id, action)));
    }

    @PreAuthorize("hasAuthority('PRODUCT_SALE')")
    @PostMapping("/products/{id}/sales")
    public ResponseEntity<ApiResponse<Void>> recordSale(@PathVariable UUID id) {
        service.product(id);
        return ResponseEntity.status(HttpStatus.GONE)
                .body(
                        ApiResponse.error(
                                "Legacy global product sales are retired. Use POST /api/pos/sales with"
                                    + " saleKind=PRODUCT and an OPS-approved menuItemSelectionId."));
    }

    @PreAuthorize("hasAuthority('PRODUCT_MANAGE')")
    @DeleteMapping("/products/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProduct(@PathVariable UUID id) {
        service.deleteProduct(id);
    }

    // ==========================================
    // PACKAGES ENDPOINTS
    // ==========================================

    @PreAuthorize("permitAll()")
    @GetMapping("/packages")
    public ApiResponse<List<PackageView>> packages(Authentication auth) {
        boolean isStaff =
                auth != null
                        && auth.getAuthorities().stream()
                                .anyMatch(
                                        a ->
                                                a.getAuthority().equals("TOUR_PACKAGE_MANAGE")
                                                        || a.getAuthority()
                                                                .equals("TOUR_PACKAGE_ASSIGN"));
        if (!isStaff) {
            return ApiResponse.success(
                    service.packages().stream()
                            .filter(p -> p.getStatus() == TourPackageStatus.ACTIVE)
                            .map(PackageView::of)
                            .toList());
        }
        return ApiResponse.success(service.packages().stream().map(PackageView::of).toList());
    }

    @PreAuthorize("permitAll()")
    @GetMapping("/packages/{id}")
    public ApiResponse<PackageView> tourPackage(@PathVariable UUID id, Authentication auth) {
        var p = service.tourPackage(id);
        boolean isStaff =
                auth != null
                        && auth.getAuthorities().stream()
                                .anyMatch(
                                        a ->
                                                a.getAuthority().equals("TOUR_PACKAGE_MANAGE")
                                                        || a.getAuthority()
                                                                .equals("TOUR_PACKAGE_ASSIGN"));
        if (!isStaff && p.getStatus() != TourPackageStatus.ACTIVE) {
            throw new AccessDeniedException("Package is not active");
        }
        return ApiResponse.success(PackageView.of(p));
    }

    @PreAuthorize("hasAuthority('TOUR_PACKAGE_MANAGE')")
    @PostMapping("/packages")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PackageView> createPackage(@Valid @RequestBody PackageDto r) {
        var p = new TourPackage();
        apply(p, r);
        return ApiResponse.success(PackageView.of(service.savePackage(p)));
    }

    @PreAuthorize("hasAuthority('TOUR_PACKAGE_MANAGE')")
    @PutMapping("/packages/{id}")
    public ApiResponse<PackageView> updatePackage(
            @PathVariable UUID id, @Valid @RequestBody PackageDto r) {
        var p = service.tourPackage(id);
        if (p.getStatus() == TourPackageStatus.ACTIVE) {
            // For active catalog packages, allow descriptive metadata updates without breaking historical snapshots.
            if (r.price() != null && p.getPrice() != null && r.price().compareTo(p.getPrice()) != 0) {
                throw new BusinessException(HttpStatus.CONFLICT, "PACKAGE_ACTIVE_COMMERCIAL_LOCKED",
                        "Gói đang phát hành chỉ cho phép sửa thông tin mô tả; hãy ngừng kích hoạt hoặc tạo phiên bản mới để đổi giá.");
            }
            p.setPackageName(r.packageName());
            p.setDescription(r.description());
            p.setStartDate(r.startDate());
            p.setEndDate(r.endDate());
            return ApiResponse.success(PackageView.of(service.savePackage(p)));
        }
        apply(p, r);
        return ApiResponse.success(PackageView.of(service.savePackage(p)));
    }

    @PreAuthorize("permitAll()")
    @GetMapping("/packages/{id}/benefits")
    public ApiResponse<PackageBenefitsView> packageBenefits(
            @PathVariable UUID id, Authentication auth) {
        var p = service.tourPackage(id);
        boolean staff =
                auth != null
                        && auth.getAuthorities().stream()
                                .anyMatch(
                                        a ->
                                                a.getAuthority().equals("TOUR_PACKAGE_MANAGE")
                                                        || a.getAuthority()
                                                                .equals("TOUR_PACKAGE_ASSIGN"));
        if (!staff && p.getStatus() != TourPackageStatus.ACTIVE) {
            throw new AccessDeniedException("Package is not active");
        }
        return ApiResponse.success(
                new PackageBenefitsView(
                        PackageView.of(p),
                        service.packageServices(id).stream().map(PackageServiceView::of).toList(),
                        service.packageActivities(id).stream()
                                .map(PackageActivityView::of)
                                .toList(),
                        service.packageExcursions(id).stream()
                                .map(PackageExcursionView::of)
                                .toList(),
                        catalogReads.entitlements(id).stream()
                                .map(PackageEntitlementView::of)
                                .toList()));
    }

    @PreAuthorize("hasAuthority('TOUR_PACKAGE_MANAGE')")
    @PostMapping("/packages/{id}/{action}")
    public ApiResponse<PackageView> packageStatus(
            @PathVariable UUID id, @PathVariable String action) {
        return ApiResponse.success(PackageView.of(service.packageStatus(id, action)));
    }

    @PreAuthorize("hasAuthority('TOUR_PACKAGE_MANAGE')")
    @DeleteMapping("/packages/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deletePackage(@PathVariable UUID id) {
        service.deletePackage(id);
    }

    // ==========================================
    // SERVICE REQUESTS ENDPOINTS
    // ==========================================

    @PreAuthorize("hasAnyAuthority('SERVICE_REQUEST_READ', 'SERVICE_REQUEST_CREATE')")
    @GetMapping("/requests")
    public ApiResponse<List<ServiceRequestView>> requests(Authentication auth) {
        var principal = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                requestScope.list(principal).stream()
                        .map(ServiceRequestView::of)
                        .toList());
    }

    @PreAuthorize("hasAnyAuthority('SERVICE_REQUEST_READ', 'SERVICE_REQUEST_CREATE')")
    @GetMapping("/requests/{id}")
    public ApiResponse<ServiceRequestView> request(@PathVariable UUID id, Authentication auth) {
        var principal = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                ServiceRequestView.of(
                        requestScope.get(id, principal)));
    }

    @PreAuthorize("hasAuthority('SERVICE_REQUEST_CREATE')")
    @GetMapping("/requests/by-operation-key")
    public ApiResponse<ServiceRequestView> requestByOperationKey(
            @RequestParam @NotBlank
                    @Size(max = 100) String key, Authentication auth) {
        var principal = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(ServiceRequestView.of(
                serviceRequests.byOperationKey(key, principal.getUserId())));
    }

    @PreAuthorize("hasAuthority('SERVICE_REQUEST_CREATE')")
    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ServiceRequestView> createRequest(
            @Valid @RequestBody ServiceRequestDto r, Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(
                ServiceRequestView.of(
                        serviceRequests.create(
                                p.getUserId(),
                                r.serviceId(),
                                r.bookingPassengerId(),
                                r.serviceScheduleId(),
                                r.quantity(),
                                r.note(),
                                r.idempotencyKey())));
    }

    @PreAuthorize("hasAuthority('SERVICE_REQUEST_CREATE')")
    @PostMapping("/requests/{id}/reschedule")
    public ApiResponse<ServiceRequestService.ServiceRequestRescheduleResult> rescheduleRequest(
            @PathVariable UUID id, @Valid @RequestBody RescheduleServiceRequestInput input, Authentication auth) {
        var principal = (CasmsPrincipal) auth.getPrincipal();
        return ApiResponse.success(serviceRequests.reschedule(id, principal.getUserId(), input.expectedScheduleId(),
                input.scheduleId(), input.quantity(), input.idempotencyKey()));
    }

    @PreAuthorize("hasAnyAuthority('SERVICE_REQUEST_CREATE', 'SERVICE_REQUEST_EXECUTE')")
    @PutMapping("/requests/{id}")
    public ApiResponse<ServiceRequestView> updateRequest(
            @PathVariable UUID id,
            @Valid @RequestBody ServiceRequestUpdateDto r,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        requestScope.get(id, p);
        if (p.hasRole(Role.ONBOARD_STAFF))
            throw new AccessDeniedException("Nhân viên phục vụ không thay đổi nội dung yêu cầu của khách.");
        return ApiResponse.success(
                ServiceRequestView.of(
                        serviceRequests.updatePending(
                                id, p.getUserId(), p.isStaff(), r.quantity(), r.note())));
    }

    @PreAuthorize("hasAnyAuthority('SERVICE_REQUEST_ASSIGN', 'SERVICE_REQUEST_EXECUTE')")
    @PostMapping("/requests/{id}/actions/{action}")
    public ApiResponse<ServiceRequestView> serviceRequestAction(
            @PathVariable UUID id, @PathVariable String action, Authentication auth,
            @Valid @RequestBody(required = false) ServiceFulfillmentDto fulfillment) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        boolean canAssign = auth.getAuthorities().stream()
                .anyMatch(a -> "SERVICE_REQUEST_ASSIGN".equals(a.getAuthority()));
        boolean canExecute = auth.getAuthorities().stream()
                .anyMatch(a -> "SERVICE_REQUEST_EXECUTE".equals(a.getAuthority()));
        if ("assign".equals(action) && !canAssign) {
            throw new AccessDeniedException("Cần quyền phân công yêu cầu dịch vụ.");
        }
        if (!"assign".equals(action) && !canExecute) {
            throw new AccessDeniedException("Cần quyền thực hiện yêu cầu dịch vụ.");
        }
        requestScope.get(id, p);
        if ("assign".equals(action)) {
            if (!p.isStaff() || (p.hasRole(Role.ONBOARD_STAFF) && !p.hasRole(Role.ADMIN) && !p.hasRole(Role.OPERATIONS_MANAGER)))
                throw new AccessDeniedException("Phân công yêu cầu thuộc người quản lý có quyền phân công trên chuyến.");
            return ApiResponse.success(ServiceRequestView.of(serviceRequests.assignRequest(id,
                    fulfillment == null ? null : fulfillment.assignedUserId())));
        }
        if (p.hasRole(Role.ONBOARD_STAFF) && !p.hasRole(Role.ADMIN) && !p.hasRole(Role.OPERATIONS_MANAGER))
            return ApiResponse.success(ServiceRequestView.of(serviceRequests.transitionAssignedRequest(
                    id, p.getUserId(), action,
                    fulfillment == null ? null : fulfillment.fulfilledQuantity(),
                    fulfillment == null ? null : fulfillment.unitCode())));
        return ApiResponse.success(
                ServiceRequestView.of(serviceRequests.transitionFromRequestApi(
                        id, p.getUserId(), p.isStaff(), action,
                        fulfillment == null ? null : fulfillment.fulfilledQuantity(),
                        fulfillment == null ? null : fulfillment.unitCode())));
    }

    @PreAuthorize("hasAuthority('SERVICE_REQUEST_CREATE')")
    @PostMapping("/requests/{id}/cancel")
    public ApiResponse<ServiceRequestView> cancelRequest(
            @PathVariable UUID id, Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        requestScope.get(id, p);
        return ApiResponse.success(
                ServiceRequestView.of(serviceRequests.transition(id, p.getUserId(), "cancel")));
    }

    // ==========================================
    // PACKAGE ASSIGNMENTS ENDPOINTS
    // ==========================================

    @PreAuthorize("hasAnyAuthority('TOUR_PACKAGE_ASSIGN', 'TOUR_PACKAGE_MANAGE', 'BOOKING_READ')")
    @GetMapping("/package-assignments")
    public ApiResponse<List<AssignmentView>> packageAssignments(
            @RequestParam(required = false) UUID bookingId, Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        service.requireBookingAgentAssignment(bookingId, null, BookingAgentCruiseScope.assignee(p));
        return ApiResponse.success(
                service.packageAssignments(bookingId, p.getUserId(), p.isStaff()).stream()
                        .map(AssignmentView::of)
                        .toList());
    }

    @PreAuthorize("hasAnyAuthority('TOUR_PACKAGE_ASSIGN', 'TOUR_PACKAGE_MANAGE', 'BOOKING_READ')")
    @GetMapping("/package-assignments/{bookingPassengerId}")
    public ApiResponse<AssignmentView> packageAssignment(
            @PathVariable UUID bookingPassengerId, Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        service.requireBookingAgentAssignment(null, bookingPassengerId, BookingAgentCruiseScope.assignee(p));
        return ApiResponse.success(
                AssignmentView.of(
                        service.packageAssignment(bookingPassengerId, p.getUserId(), p.isStaff())));
    }

    @PreAuthorize("hasAuthority('TOUR_PACKAGE_ASSIGN')")
    @PostMapping("/package-assignments/{bookingPassengerId}")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AssignmentView> assignPackage(
            @PathVariable UUID bookingPassengerId,
            @Valid @RequestBody PackageAssignmentDto r,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        service.requireBookingAgentAssignment(null, bookingPassengerId, BookingAgentCruiseScope.assignee(p));
        return ApiResponse.success(
                AssignmentView.of(
                        service.assignPackage(
                                bookingPassengerId,
                                r.tourPackageId(),
                                p.getUserId(),
                                p.isStaff())));
    }

    @PreAuthorize("hasAuthority('TOUR_PACKAGE_ASSIGN')")
    @PutMapping("/package-assignments/{bookingPassengerId}")
    public ApiResponse<AssignmentView> changePackage(
            @PathVariable UUID bookingPassengerId,
            @Valid @RequestBody PackageAssignmentDto r,
            Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        service.requireBookingAgentAssignment(null, bookingPassengerId, BookingAgentCruiseScope.assignee(p));
        return ApiResponse.success(
                AssignmentView.of(
                        service.changePackage(
                                bookingPassengerId,
                                r.tourPackageId(),
                                p.getUserId(),
                                p.isStaff())));
    }

    @PreAuthorize("hasAuthority('TOUR_PACKAGE_ASSIGN')")
    @DeleteMapping("/package-assignments/{bookingPassengerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePackage(@PathVariable UUID bookingPassengerId, Authentication auth) {
        var p = (CasmsPrincipal) auth.getPrincipal();
        service.requireBookingAgentAssignment(null, bookingPassengerId, BookingAgentCruiseScope.assignee(p));
        service.removePackageAssignment(bookingPassengerId, p.getUserId(), p.isStaff());
    }

    // ==========================================
    // PACKAGE COMPONENTS: SERVICES
    // ==========================================

    @PreAuthorize("hasAnyAuthority('TOUR_PACKAGE_MANAGE', 'PACKAGE_COMPONENT_MANAGE')")
    @GetMapping("/packages/{id}/services")
    public ApiResponse<List<PackageServiceView>> packageServices(@PathVariable UUID id) {
        return ApiResponse.success(
                service.packageServices(id).stream().map(PackageServiceView::of).toList());
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @PostMapping("/packages/{id}/services/{serviceId}")
    public ApiResponse<PackageServiceView> addPackageService(
            @PathVariable UUID id, @PathVariable UUID serviceId, @Valid @RequestBody BenefitDto r) {
        return ApiResponse.success(
                PackageServiceView.of(service.addPackageService(id, serviceId, r.benefitType())));
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @PutMapping("/packages/{id}/services/{serviceId}")
    public ApiResponse<PackageServiceView> updatePackageService(
            @PathVariable UUID id, @PathVariable UUID serviceId, @Valid @RequestBody BenefitDto r) {
        return ApiResponse.success(
                PackageServiceView.of(
                        service.updatePackageService(id, serviceId, r.benefitType())));
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @DeleteMapping("/packages/{id}/services/{serviceId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePackageService(@PathVariable UUID id, @PathVariable UUID serviceId) {
        service.removePackageService(id, serviceId);
    }

    // ==========================================
    // PACKAGE COMPONENTS: ACTIVITIES
    // ==========================================

    @PreAuthorize("hasAnyAuthority('TOUR_PACKAGE_MANAGE', 'PACKAGE_COMPONENT_MANAGE')")
    @GetMapping("/packages/{id}/activities")
    public ApiResponse<List<PackageActivityView>> packageActivities(@PathVariable UUID id) {
        return ApiResponse.success(
                service.packageActivities(id).stream().map(PackageActivityView::of).toList());
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @PostMapping("/packages/{id}/activities/{activityId}")
    public ApiResponse<PackageActivityView> addPackageActivity(
            @PathVariable UUID id,
            @PathVariable UUID activityId,
            @Valid @RequestBody BenefitDto r) {
        return ApiResponse.success(
                PackageActivityView.of(
                        service.addPackageActivity(id, activityId, r.benefitType())));
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @PutMapping("/packages/{id}/activities/{activityId}")
    public ApiResponse<PackageActivityView> updatePackageActivity(
            @PathVariable UUID id,
            @PathVariable UUID activityId,
            @Valid @RequestBody BenefitDto r) {
        return ApiResponse.success(
                PackageActivityView.of(
                        service.updatePackageActivity(id, activityId, r.benefitType())));
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @DeleteMapping("/packages/{id}/activities/{activityId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePackageActivity(@PathVariable UUID id, @PathVariable UUID activityId) {
        service.removePackageActivity(id, activityId);
    }

    // ==========================================
    // PACKAGE COMPONENTS: EXCURSIONS
    // ==========================================

    @PreAuthorize("hasAnyAuthority('TOUR_PACKAGE_MANAGE', 'PACKAGE_COMPONENT_MANAGE')")
    @GetMapping("/packages/{id}/excursions")
    public ApiResponse<List<PackageExcursionView>> packageExcursions(@PathVariable UUID id) {
        return ApiResponse.success(
                service.packageExcursions(id).stream().map(PackageExcursionView::of).toList());
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @PostMapping("/packages/{id}/excursions/{excursionId}")
    public ApiResponse<PackageExcursionView> addPackageExcursion(
            @PathVariable UUID id,
            @PathVariable UUID excursionId,
            @Valid @RequestBody BenefitDto r) {
        return ApiResponse.success(
                PackageExcursionView.of(
                        service.addPackageExcursion(id, excursionId, r.benefitType())));
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @PutMapping("/packages/{id}/excursions/{excursionId}")
    public ApiResponse<PackageExcursionView> updatePackageExcursion(
            @PathVariable UUID id,
            @PathVariable UUID excursionId,
            @Valid @RequestBody BenefitDto r) {
        return ApiResponse.success(
                PackageExcursionView.of(
                        service.updatePackageExcursion(id, excursionId, r.benefitType())));
    }

    @PreAuthorize("hasAuthority('PACKAGE_COMPONENT_MANAGE')")
    @DeleteMapping("/packages/{id}/excursions/{excursionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePackageExcursion(@PathVariable UUID id, @PathVariable UUID excursionId) {
        service.removePackageExcursion(id, excursionId);
    }

    // ==========================================
    // INTERNAL HELPER METHODS
    // ==========================================

    private void apply(Service s, ServiceCatalogDto r) {
        if (r.operatingPeriods() != null) s.setOperatingPeriods(Set.copyOf(r.operatingPeriods()));
        if (r.operatingWindows() != null) s.setOperatingWindows(List.copyOf(r.operatingWindows()));
        if (r.canBuyPreCruise() != null) s.setCanBuyPreCruise(r.canBuyPreCruise());
        if (r.canBuyOnboard() != null) s.setCanBuyOnboard(r.canBuyOnboard());
        if (r.canSellIndependently() != null) s.setCanSellIndependently(r.canSellIndependently());
        if (r.unitCode() != null) {
            if (r.unitCode().isBlank()) throw new BusinessException(
                    "BENEFIT_USAGE_UNIT_UNSUPPORTED", "Đơn vị dịch vụ không được để trống khi cấu hình.");
            s.setUnitCode(r.unitCode().trim());
        }
        if (r.preCruiseUsagePolicy() != null) {
            s.setPreCruiseUsagePolicy(r.preCruiseUsagePolicy());
            s.setPreCruiseUsageLimit(r.preCruiseUsageLimit());
        } else if (r.preCruiseUsageLimit() != null) s.setPreCruiseUsageLimit(r.preCruiseUsageLimit());
        if (r.usageTimeZone() != null) s.setUsageTimeZone(r.usageTimeZone());
        s.setServiceName(r.serviceName());
        s.setDescription(r.description());
        s.setServiceType(r.serviceType());
        s.setPrice(r.price());
        s.setCurrencyCode(r.currencyCode());
        s.setCapacity(r.capacity());
        if (r.defaultRequiredStaff() != null) {
            s.setDefaultRequiredStaff(r.defaultRequiredStaff());
        } else if (s.getDefaultRequiredStaff() == null || s.getDefaultRequiredStaff() < 1) {
            s.setDefaultRequiredStaff(1);
        }
        if (r.requiresSchedule() != null) {
            s.setRequiresSchedule(r.requiresSchedule());
        }
        if (r.durationMinutes() != null) s.setDurationMinutes(r.durationMinutes());
        if (r.advanceNoticeMinutes() != null) s.setAdvanceNoticeMinutes(r.advanceNoticeMinutes());
        if (s.isRequiresSchedule() && (s.getDurationMinutes() == null || s.getDurationMinutes() < 1
                || s.getCapacity() == null || s.getCapacity() < 1)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FIXED_SLOT_CATALOG_INCOMPLETE",
                    "Dịch vụ đặt trước cần có thời lượng và công suất dương.");
        }
        if (r.categoryId() != null) {
            var cat =
                    categoryRepository
                            .findById(r.categoryId())
                            .orElseThrow(
                                    () ->
                                            new ResourceNotFoundException(
                                                    "ServiceCategory not found: "
                                                            + r.categoryId()));
            s.setCategory(cat);
        }
    }

    private static void apply(Product p, ProductDto r) {
        p.setProductName(r.productName());
        p.setDescription(r.description());
        p.setProductType(r.productType());
        p.setUnitPrice(r.unitPrice());
        p.setCurrencyCode(r.currencyCode());
    }

    private static void apply(TourPackage p, PackageDto r) {
        p.setPackageName(r.packageName());
        p.setDescription(r.description());
        p.setPackageType(r.packageType());
        p.setPrice(r.price());
        p.setCurrencyCode(r.currencyCode());
        p.setStartDate(r.startDate());
        p.setEndDate(r.endDate());
    }
}
