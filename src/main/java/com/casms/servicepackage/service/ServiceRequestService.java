package com.casms.servicepackage.service;

import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.service.CruisePackageEntitlementService;
import com.casms.ship.service.ApprovedProgramPriceService;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.pos.PosLedgerService;
import com.casms.servicepackage.entity.Service;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.enums.ServiceRequestStatus;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.servicepackage.repository.ServiceRepository;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import com.casms.servicepackage.repository.ServiceUsageRepository;
import com.casms.ship.service.PortCallBookingPolicy;
import com.casms.ship.repository.ItineraryDayRepository;
import com.casms.ship.util.PortTimeZoneHelper;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import com.casms.common.util.NewWriteCurrency;
import com.casms.cruisepackage.dto.CruisePackageContracts;
import com.casms.servicepackage.entity.ServiceUsage;
import com.casms.servicepackage.enums.ServiceUsagePolicy;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.entity.Cruise;
import java.time.temporal.ChronoUnit;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@org.springframework.stereotype.Service
@RequiredArgsConstructor
@Transactional
public class ServiceRequestService {
    private final ServiceRequestRepository requests;
    private final ServiceRepository services;
    private final BookingPassengerRepository bookingPassengers;
    private final PassengerRepository passengers;
    private final UserRepository users;
    private final ServiceScheduleRepository schedules;
    private final PosLedgerService posLedger;

    private final ServiceUsageQuotaService usageQuotas;
    private final ServiceUsageRepository usages;
    private final CruisePackageEntitlementService fareEntitlements;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovedProgramPriceService approvedProgramPrices;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final ShipServiceAvailability shipServices;
    private final PortCallBookingPolicy portCallBooking;
    private final ServiceOperatingHours operatingHours;
    private final ItineraryDayRepository itineraryDays;

    public List<ServiceRequest> list(UUID passengerId, boolean staff) {
        if (!staff) return requests.findByPassenger_User_UserId(passengerId);
        return requests.findAll();
    }

    public List<ServiceRequest> listForActor(UUID userId, boolean staff, boolean assignedOnly) {
        return assignedOnly ? requests.findAssignedWork(userId) : list(userId, staff);
    }

    public ServiceRequest getForActor(UUID id, UUID userId, boolean staff, boolean assignedOnly) {
        if (assignedOnly) requireAssignedWork(id, userId);
        return get(id, userId, staff);
    }

    private void requireAssignedWork(UUID id, UUID userId) {
        if (!requests.isAssignedWork(id, userId))
            throw new AccessDeniedException("Yêu cầu không thuộc công việc được giao trên chuyến của bạn.");
    }

    public ServiceRequest get(UUID id, UUID userId, boolean staff) {
        ServiceRequest r = requests.findById(id).orElseThrow(() -> missing("Service request", id));
        assertOwner(r, userId, staff);
        return r;
    }

    public ServiceRequest byOperationKey(String key, UUID userId) {
        if (key == null || key.isBlank() || key.length() > 100)
            throw new IllegalArgumentException("Operation key must contain 1 to 100 characters");
        var request = requests.findByIdempotencyKey(key)
                .orElseThrow(() -> new EntityNotFoundException("Service request operation not found"));
        assertOwner(request, userId, false);
        return request;
    }

    public ServiceRequest create(
            UUID userId, UUID serviceId, UUID bookingPassengerId, Integer quantity, String note) {
        return create(userId, serviceId, bookingPassengerId, null, quantity, note, null);
    }

    public ServiceRequest create(
            UUID userId,
            UUID serviceId,
            UUID bookingPassengerId,
            UUID scheduleId,
            Integer quantity,
            String note,
            String idempotencyKey) {
        var replay = replayRequest(userId, serviceId, bookingPassengerId, scheduleId, quantity, note, idempotencyKey);
        if (replay != null) return replay;
        Passenger passenger =
                passengers
                        .findByUser_UserId(userId)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Authenticated user has no passenger profile"));
        return reserve(
                passenger,
                serviceId,
                bookingPassengerId,
                scheduleId,
                quantity,
                note,
                idempotencyKey, false);
    }

    private ServiceRequest replayRequest(UUID userId, UUID serviceId, UUID bookingPassengerId,
            UUID scheduleId, Integer quantity, String note, String idempotencyKey) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            var existing = requests.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                ServiceRequest request = existing.get();
                assertOwner(request, userId, false);
                var savedHash = requests.findCreateHash(userId, idempotencyKey, request.getServiceRequestId());
                if (savedHash.isPresent()) {
                    if (!savedHash.get().equals(createHash(serviceId, bookingPassengerId, scheduleId, quantity, note)))
                        throw replayConflict();
                    return request;
                }

                if (!request.getService().getServiceId().equals(serviceId)
                        || bookingPassengerId != null && (request.getBookingPassenger() == null
                            || !bookingPassengerId.equals(request.getBookingPassenger().getBookingPassengerId()))
                        || !Objects.equals(
                                request.getServiceSchedule() == null
                                        ? null
                                        : request.getServiceSchedule().getServiceScheduleId(),
                                scheduleId)
                        || request.getQuantity() != (quantity == null ? 1 : quantity)
                        || !Objects.equals(request.getNote(), note)) {
                    throw replayConflict();
                }
                return request;
            }
        }
        return null;
    }

    private static BusinessException replayConflict() {
        return new BusinessException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                "Idempotency key was already used for a different service request");
    }

    private static String createHash(UUID serviceId, UUID bookingPassengerId, UUID scheduleId,
                                     Integer quantity, String note) {
        // Fixed-width IDs and scalar fields precede the final, nullable free-text field.
        String canonical = serviceId + "|" + bookingPassengerId + "|" + scheduleId + "|"
                + (quantity == null ? 1 : quantity) + "|" + (note == null ? "N" : "S" + note);
        return hash(canonical);
    }

    private static String hash(String canonical) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * The POS caller must validate employee/device scope and spending membership before reserving.
     */
    public ServiceRequest createForPos(
            UUID bookingPassengerId, UUID serviceId, UUID scheduleId, Integer quantity) {
        var bp =
                bookingPassengers
                        .findById(bookingPassengerId)
                        .orElseThrow(() -> missing("Booking passenger", bookingPassengerId));
        return reserve(
                bp.getPassenger(), serviceId, bookingPassengerId, scheduleId, quantity, null, null, true);
    }

    private ServiceRequest reserve(
            Passenger passenger,
            UUID serviceId,
            UUID bookingPassengerId,
            UUID scheduleId,
            Integer quantity,
            String note,
            String idempotencyKey, boolean onboardSale) {
        // Serialize capacity checks for this service to prevent concurrent reservations exceeding
        // capacity.
        var s =
                services.findByIdForUpdate(serviceId)
                        .orElseThrow(() -> missing("Service", serviceId));
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            // The initial lookup can miss a request committed while this transaction waits for the service lock.
            var replay = replayRequest(passenger.getUser().getUserId(), serviceId, bookingPassengerId,
                    scheduleId, quantity, note, idempotencyKey);
            if (replay != null) return replay;
        }
        if (s.getStatus() != ServiceStatus.ACTIVE)
            throw new IllegalStateException("Service is not available");
        if (s.getCurrencyCode() != null && !s.getCurrencyCode().isBlank())
            NewWriteCurrency.requireSupportedCurrency(s.getCurrencyCode());
        int effectiveQuantity = quantity == null ? 1 : quantity;
        if (effectiveQuantity < 1) throw new IllegalArgumentException("Quantity must be positive");
        if (scheduleId == null) assertCapacity(s, effectiveQuantity, 0);
        ServiceSchedule schedule = null;
        if (scheduleId != null) {
            schedule =
                    schedules
                            .lockById(scheduleId)
                            .orElseThrow(() -> missing("Service schedule", scheduleId));
            if (!schedule.getService().getServiceId().equals(serviceId))
                throw new IllegalArgumentException(
                        "Schedule does not belong to the requested service");
            if (!"OPEN".equals(schedule.getStatus()))
                throw new IllegalStateException("Service schedule is not open");
            long reserved =
                    requests.sumActiveQuantityForSchedule(
                            scheduleId,
                            List.of(
                                    ServiceRequestStatus.REQUESTED,
                                    ServiceRequestStatus.ACCEPTED,
                                    ServiceRequestStatus.IN_PROGRESS));
            if (reserved + effectiveQuantity > schedule.getCapacity())
                throw new IllegalStateException(
                        "Requested quantity exceeds remaining schedule capacity");
            if (jdbc != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM "CruiseSupplyAssignment" a
                        JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                        WHERE a.service_schedule_id=? AND a.status IN ('DRAFT','CONFIRMED')
                          AND o.fulfillment_mode='MENU_ONLY'
                    )
                    """, Boolean.class, scheduleId))) {
                throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_MENU_ONLY_NO_SERVICE_REQUEST",
                        "Lịch dịch vụ bán theo menu (MENU_ONLY) không tạo ServiceRequest; vui lòng bán sản phẩm theo menu.");
            }
        } else if (s.isRequiresSchedule()) {
            throw new IllegalArgumentException("This service requires a schedule reservation");
        }
        BookingPassenger bp = null;
        if (bookingPassengerId != null) {
            bp =
                    bookingPassengers
                            .findById(bookingPassengerId)
                            .orElseThrow(() -> missing("Booking passenger", bookingPassengerId));
            assertSamePassenger(bp, passenger);
            if (bp.getBooking().getBookingStatus() != BookingStatus.Confirmed
                || bp.getParticipationStatus() != BookingPassengerParticipationStatus.Active)
                throw new IllegalStateException("An active passenger on a confirmed booking is required");
        } else {
            var candidates =
                    bookingPassengers
                            .findByPassenger_PassengerId(passenger.getPassengerId())
                            .stream()
                            .filter(
                                    b ->
                                            b.getBooking().getBookingStatus()
                                                    == BookingStatus.Confirmed
                                            && b.getParticipationStatus() == BookingPassengerParticipationStatus.Active)
                            .toList();
            if (candidates.size() == 1) {
                bp = candidates.get(0);
            }
        }
        if (schedule != null
                && (bp == null
                        || schedule.getCruise() == null
                        || bp.getBooking().getCruise() == null
                        || !schedule.getCruise()
                                .getCruiseId()
                                .equals(bp.getBooking().getCruise().getCruiseId()))) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "SERVICE_SCHEDULE_CRUISE_MISMATCH",
                    "Lịch phục vụ không thuộc chuyến khởi hành của hành khách.");
        }
        if (bp == null || bp.getBooking().getCruise() == null)
            throw new BusinessException("SERVICE_BOOKING_REQUIRED", "Select a confirmed booking passenger for the service");
        var cruise = bp.getBooking().getCruise();
        var now = Instant.now();
        if (cruise.getStatus() == CruiseStatus.CANCELLED
                || cruise.getStatus() == CruiseStatus.COMPLETED)
            throw new IllegalStateException("Service booking cruise is no longer active");
        requireBookingPhase(cruise);
        if (schedule != null) {
            requireBookableSlot(cruise, s, schedule, now);
        }
        if (!onboardSale) shipServices.requireServiceRegisteredForCruise(cruise.getCruiseId(), serviceId);
        shipServices.requireServiceForRequest(cruise.getCruiseId(), serviceId);
        portCallBooking.requireOnboardBooking(cruise, now);
        if (onboardSale) {
            if (!s.isCanBuyOnboard() || !s.isCanSellIndependently()
                    || cruise.getStatus() != CruiseStatus.IN_PROGRESS)
                throw new BusinessException("SERVICE_NOT_RETAIL_ONBOARD", "Service cannot be sold onboard this cruise");
            if (effectiveQuantity != 1)
                throw new IllegalArgumentException("Each onboard service sale records exactly one use");
        } else if (cruise.getDepartureDatetime() == null || now.isBefore(cruise.getDepartureDatetime())) {
            if (!s.isCanBuyPreCruise())
                throw new BusinessException("SERVICE_NOT_PRE_CRUISE", "Service does not allow pre-cruise registration");
        } else if (cruise.getStatus() != CruiseStatus.IN_PROGRESS) {
            throw new IllegalStateException("Cruise is not accepting service requests");
        }
        if (!onboardSale && s.getPreCruiseUsagePolicy() == ServiceUsagePolicy.PER_DAY && schedule == null)
            throw new IllegalArgumentException("PER_DAY prepaid services require a schedule to identify the usage day");
        if (!onboardSale && schedule == null
                && (cruise.getDepartureDatetime() == null || now.isBefore(cruise.getDepartureDatetime()))
                && ServiceOperatingHours.isRestricted(s.getOperatingWindows(), s.getOperatingPeriods())) {
            throw new BusinessException("SERVICE_USAGE_TIME_REQUIRED",
                    "Select a service schedule so its operating hours can be checked");
        }
        requireOperatingHours(s, cruise.getCruiseId(), schedule, now);
        ServiceRequest r = new ServiceRequest();
        r.setUsageMode(onboardSale ? "ONBOARD" : "PRE_CRUISE");
        r.setUsagePolicySnapshot(onboardSale ? ServiceUsagePolicy.UNLIMITED : s.getPreCruiseUsagePolicy());
        r.setUsageLimitSnapshot(onboardSale ? null : s.getPreCruiseUsageLimit());
        r.setUsageTimeZoneSnapshot(s.getUsageTimeZone());
        if (!onboardSale && (bp.getFareOfferId() != null || fareEntitlements.hasPurchasedBenefits(bp.getBookingPassengerId()))) {
            r.setFareBenefitSnapshotId(fareEntitlements.reserve(bp,
                    CruisePackageContracts.ResourceType.SERVICE, serviceId, effectiveQuantity));
            if (schedule != null) fareEntitlements.validateServiceWindow(r.getFareBenefitSnapshotId(), schedule);
        }
        r.setFulfillmentUnitCodeSnapshot(r.getFareBenefitSnapshotId() == null ? s.getUnitCode()
                : fareEntitlements.serviceUnitForReservation(r.getFareBenefitSnapshotId(), bp, serviceId));
        r.setPassenger(passenger);
        r.setService(s);
        r.setServiceSchedule(schedule);
        java.math.BigDecimal resolvedUnitPrice = s.getPrice();
        String resolvedCurrency = s.getCurrencyCode();
        if (approvedProgramPrices != null && cruise != null && approvedProgramPrices.hasApprovedV3ProgramPrices(cruise.getCruiseId())) {
            var approvedOpt = schedule != null
                    ? approvedProgramPrices.resolveServiceSchedulePrice(cruise.getCruiseId(), schedule.getServiceScheduleId())
                    : approvedProgramPrices.resolveSingleServicePrice(cruise.getCruiseId(), serviceId);
            if (approvedOpt.isPresent()) {
                resolvedUnitPrice = approvedOpt.get().amount();
                resolvedCurrency = approvedOpt.get().currency();
            }
        }
        r.setUnitPriceSnapshot(resolvedUnitPrice);
        r.setCurrencySnapshot(resolvedCurrency);
        r.setIdempotencyKey(
                idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey);
        r.setBookingPassenger(bp);
        r.setBooking(bp == null ? null : bp.getBooking());
        r.setQuantity(effectiveQuantity);
        r.setNote(note);
        r.setRequestTime(Instant.now());
        r.setStatus(ServiceRequestStatus.REQUESTED);
        requireLegacyPrepaid(r);
        usageQuotas.requireAvailable(r, schedule == null ? now : schedule.getStartsAt());
        requireEdgeWriteAllowed(r);
        if (r.getIdempotencyKey() == null) {
            var saved = requests.save(r);
            if (!onboardSale) {
                recordServiceRequestOutbox(saved, "SERVICE_REQUEST_CREATED", passenger != null && passenger.getUser() != null ? passenger.getUser().getUserId() : null);
            }
            return saved;
        }
        // Commit the globally unique request and its original payload identity together.
        var saved = requests.saveAndFlush(r);
        requests.recordCreateHash(passenger.getUser().getUserId(), r.getIdempotencyKey(),
                createHash(serviceId, bookingPassengerId, scheduleId, quantity, note),
                saved.getServiceRequestId());
        if (!onboardSale) {
            recordServiceRequestOutbox(saved, "SERVICE_REQUEST_CREATED", passenger != null && passenger.getUser() != null ? passenger.getUser().getUserId() : null);
        }
        return saved;
    }

    private void requireOperatingHours(Service service, UUID cruiseId, ServiceSchedule schedule, Instant now) {
        if (!ServiceOperatingHours.isRestricted(service.getOperatingWindows(), service.getOperatingPeriods())) return;
        var facts = schedule == null || schedule.getCruiseStop() == null
                ? null : schedule.getCruiseStop().getPortFacts();
        Instant start = schedule == null ? now : schedule.getStartsAt();
        var zone = facts == null
                ? itineraryDays.findByItineraryCruiseCruiseIdOrderByDayNumberAsc(cruiseId).stream()
                        .filter(day -> day.getDate() != null && day.getShipTimeZoneId() != null)
                        .filter(day -> day.getDate().equals(start.atZone(
                                PortTimeZoneHelper.resolveZone(day.getShipTimeZoneId())).toLocalDate()))
                        .map(day -> PortTimeZoneHelper.resolveZone(day.getShipTimeZoneId()))
                        .findFirst().orElse(PortTimeZoneHelper.SHIP_TIME_ZONE)
                : PortTimeZoneHelper.resolveZone(facts.timeZoneId());
        operatingHours.requireOpen(service.getOperatingWindows(), service.getOperatingPeriods(), start,
                schedule == null ? null : schedule.getEndsAt(), zone);
    }

    public ServiceRequest updatePending(
            UUID id, UUID userId, boolean staff, Integer quantity, String note) {
        ServiceRequest r = requests.lockById(id).orElseThrow(() -> missing("Service request", id));
        assertOwner(r, userId, staff);
        if (r.getStatus() != ServiceRequestStatus.REQUESTED)
            throw new IllegalStateException("Only requested service requests may be edited");
        if (posLedger.isPosRequest(id))
            throw new BusinessException(
                    "POS_CHARGE_IMMUTABLE",
                    "Cancel the POS request to restore its allowance, then record a new one;"
                        + " charged quantities cannot be edited");
        if (quantity == null || quantity < 1)
            throw new IllegalArgumentException("Quantity must be positive");
        var service =
                services.findByIdForUpdate(r.getService().getServiceId())
                        .orElseThrow(() -> missing("Service", r.getService().getServiceId()));
        if (r.getBooking() == null || r.getBooking().getCruise() == null)
            throw new BusinessException("SERVICE_BOOKING_REQUIRED", "Select a confirmed booking passenger for the service");
        var cruise = r.getBooking().getCruise();
        requireBookingPhase(cruise);
        if (r.getBooking().getBookingStatus() != BookingStatus.Confirmed || r.getBookingPassenger() == null
                || r.getBookingPassenger().getParticipationStatus() != BookingPassengerParticipationStatus.Active)
            throw new BusinessException("SERVICE_BOOKING_REQUIRED", "Đặt chỗ và hành khách phải còn hiệu lực.");
        if (service.getStatus() != ServiceStatus.ACTIVE)
            throw new BusinessException("SERVICE_NOT_AVAILABLE_ON_SHIP", "Dịch vụ hiện không còn hoạt động.");
        Instant now = Instant.now();
        if (cruise.getStatus() != CruiseStatus.IN_PROGRESS && !service.isCanBuyPreCruise())
            throw new BusinessException("SERVICE_NOT_PRE_CRUISE", "Dịch vụ không nhận đặt trước chuyến.");
        shipServices.requireServiceRegisteredForCruise(cruise.getCruiseId(), service.getServiceId());
        shipServices.requireServiceForRequest(cruise.getCruiseId(), service.getServiceId());
        portCallBooking.requireOnboardBooking(cruise, now);
        ServiceSchedule lockedSchedule = null;
        if (r.getServiceSchedule() == null) {
            assertCapacity(service, quantity, r.getQuantity());
            requireOperatingHours(service, cruise.getCruiseId(), null, now);
        } else {
            lockedSchedule =
                    schedules
                            .lockById(r.getServiceSchedule().getServiceScheduleId())
                            .orElseThrow(
                                    () ->
                                            missing(
                                                    "Service schedule",
                                                    r.getServiceSchedule().getServiceScheduleId()));
            if (!lockedSchedule.getService().getServiceId().equals(service.getServiceId())
                    || !"OPEN".equals(lockedSchedule.getStatus()))
                throw new IllegalStateException("Service schedule is not open for this service");
            requireBookableSlot(cruise, service, lockedSchedule, now);
            requireOperatingHours(service, cruise.getCruiseId(), lockedSchedule, now);
            long other =
                    requests.sumActiveQuantityForSchedule(
                                    lockedSchedule.getServiceScheduleId(),
                                    List.of(
                                            ServiceRequestStatus.REQUESTED,
                                            ServiceRequestStatus.ACCEPTED,
                                            ServiceRequestStatus.IN_PROGRESS))
                            - r.getQuantity();
            if (other + quantity > lockedSchedule.getCapacity())
                throw new IllegalStateException(
                        "Requested quantity exceeds remaining schedule capacity");
        }
        r.setQuantity(quantity);
        requireLegacyPrepaid(r);
        usageQuotas.requireAvailable(r, lockedSchedule == null ? r.getRequestTime() : lockedSchedule.getStartsAt());
        if (r.getFareBenefitSnapshotId() != null) {
            if (lockedSchedule != null) fareEntitlements.validateServiceWindow(r.getFareBenefitSnapshotId(), lockedSchedule);
            fareEntitlements.validateServiceReservation(r.getFareBenefitSnapshotId(), r.getBookingPassenger(), service.getServiceId(), quantity, id);
        }
        r.setNote(note);
        return r;
    }

    public record ServiceRequestRescheduleResult(UUID requestId, UUID scheduleId, int quantity) {}

    public ServiceRequestRescheduleResult reschedule(UUID id, UUID userId, UUID expectedScheduleId,
            UUID targetScheduleId, int quantity, String operationKey) {
        var request = requests.lockById(id).orElseThrow(() -> missing("Service request", id));
        assertOwner(request, userId, false);
        String payloadHash = hash(id + "|" + expectedScheduleId + "|" + targetScheduleId + "|" + quantity);
        var outcome = new ServiceRequestRescheduleResult(id, targetScheduleId, quantity);
        if (requests.claimRescheduleKey(userId, operationKey, payloadHash, id) == 0) {
            if (requests.findRescheduleHash(userId, operationKey).filter(payloadHash::equals).isEmpty()) {
                throw replayConflict();
            }
            return outcome;
        }

        if (request.getStatus() != ServiceRequestStatus.REQUESTED || request.getServiceSchedule() == null
                || request.getAssignedUser() != null) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_REQUEST_RESCHEDULE_BLOCKED",
                    "Chỉ đổi được yêu cầu có lượt đặt đang chờ và chưa phân công.");
        }
        if (posLedger.isPosRequest(id)) {
            throw new BusinessException(HttpStatus.CONFLICT, "POS_CHARGE_IMMUTABLE",
                    "Không thể đổi lượt của yêu cầu đã ghi nhận thanh toán qua POS.");
        }

        UUID oldScheduleId = request.getServiceSchedule().getServiceScheduleId();
        if (!oldScheduleId.equals(expectedScheduleId)) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_REQUEST_SLOT_CHANGED",
                    "Lượt hiện tại đã thay đổi. Vui lòng tải lại yêu cầu.");
        }
        UUID serviceId = request.getService().getServiceId();
        var service = services.findByIdForUpdate(serviceId).orElseThrow(() -> missing("Service", serviceId));
        var first = lockSchedule(oldScheduleId.compareTo(targetScheduleId) <= 0 ? oldScheduleId : targetScheduleId);
        var second = oldScheduleId.equals(targetScheduleId) ? first
                : lockSchedule(first.getServiceScheduleId().equals(oldScheduleId) ? targetScheduleId : oldScheduleId);
        var oldSchedule = oldScheduleId.equals(first.getServiceScheduleId()) ? first : second;
        var target = oldScheduleId.equals(targetScheduleId) ? oldSchedule
                : oldScheduleId.equals(first.getServiceScheduleId()) ? second : first;

        var passenger = request.getBookingPassenger();
        var booking = request.getBooking();
        if (passenger == null || booking == null || booking.getCruise() == null
                || booking.getBookingStatus() != BookingStatus.Confirmed
                || passenger.getParticipationStatus() != BookingPassengerParticipationStatus.Active) {
            throw new BusinessException("SERVICE_BOOKING_REQUIRED", "Đặt chỗ và hành khách phải còn hiệu lực.");
        }
        var cruise = booking.getCruise();
        Instant now = Instant.now();
        if (!oldSchedule.getStartsAt().isAfter(now)) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_REQUEST_SLOT_STARTED",
                    "Lượt đặt hiện tại đã bắt đầu.");
        }
        if (!serviceId.equals(target.getService().getServiceId()) || target.getCruise() == null
                || !cruise.getCruiseId().equals(target.getCruise().getCruiseId())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_SCHEDULE_CRUISE_MISMATCH",
                    "Lượt mới phải thuộc đúng dịch vụ và chuyến của hành khách.");
        }
        requireBookingPhase(cruise);
        if (!"OPEN".equals(target.getStatus()) || service.getStatus() != ServiceStatus.ACTIVE) {
            throw new BusinessException(HttpStatus.CONFLICT, "FIXED_SLOT_NOT_BOOKABLE",
                    "Lượt mới hoặc dịch vụ không mở nhận đặt.");
        }
        requireBookableSlot(cruise, service, target, now);
        if (cruise.getStatus() != CruiseStatus.IN_PROGRESS && !service.isCanBuyPreCruise()) {
            throw new BusinessException("SERVICE_NOT_PRE_CRUISE", "Dịch vụ không nhận đặt trước chuyến.");
        }
        shipServices.requireServiceRegisteredForCruise(cruise.getCruiseId(), serviceId);
        shipServices.requireServiceForRequest(cruise.getCruiseId(), serviceId);
        portCallBooking.requireOnboardBooking(cruise, now);
        requireOperatingHours(service, cruise.getCruiseId(), target, now);

        long reserved = requests.sumActiveQuantityForSchedule(targetScheduleId, List.of(
                ServiceRequestStatus.REQUESTED, ServiceRequestStatus.ACCEPTED, ServiceRequestStatus.IN_PROGRESS));
        long existing = oldScheduleId.equals(targetScheduleId) ? request.getQuantity() : 0;
        if (reserved - existing + quantity > target.getCapacity()) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_SCHEDULE_FULL",
                    "Lượt mới không còn đủ chỗ.");
        }

        if (request.getFareBenefitSnapshotId() != null) {
            fareEntitlements.validateServiceWindow(request.getFareBenefitSnapshotId(), target);
            fareEntitlements.validateServiceReservation(request.getFareBenefitSnapshotId(), passenger,
                    serviceId, quantity, id);
        }
        request.setQuantity(quantity);
        requireLegacyPrepaid(request);
        usageQuotas.requireAvailable(request, target.getStartsAt());
        request.setServiceSchedule(target);
        return outcome;
    }

    private ServiceSchedule lockSchedule(UUID id) {
        return schedules.lockById(id).orElseThrow(() -> missing("Service schedule", id));
    }

    static void requireBookingPhase(Cruise cruise) {
        if (cruise == null || (cruise.getStatus() != CruiseStatus.PUBLISHED && cruise.getStatus() != CruiseStatus.IN_PROGRESS))
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_BOOKING_NOT_OPEN",
                    "Chuyến chưa mở nhận đặt dịch vụ hoặc đã kết thúc. Không nhận đăng ký khi đang chuẩn bị.");
    }

    private void requireBookableSlot(Cruise cruise, Service service, ServiceSchedule schedule, Instant now) {
        if ((cruise.getStatus() != CruiseStatus.PUBLISHED && cruise.getStatus() != CruiseStatus.IN_PROGRESS)
                || schedule.isNeedsRevalidation()) {
            throw new BusinessException(HttpStatus.CONFLICT, "FIXED_SLOT_NOT_BOOKABLE",
                    "Lượt đặt chưa sẵn sàng cho chuyến này.");
        }
        int notice = service.getAdvanceNoticeMinutes() == null ? 0 : service.getAdvanceNoticeMinutes();
        if (!schedule.getStartsAt().isAfter(now.plus(notice, ChronoUnit.MINUTES))) {
            throw new BusinessException(HttpStatus.CONFLICT, "FIXED_SLOT_NOTICE_EXPIRED",
                    "Đã hết thời hạn đăng ký lượt này.");
        }
    }

    public ServiceRequest transition(UUID id, UUID userId, String action) {
        return transition(id, userId, action, false, false, null, null);
    }

    /** Web Admin explicitly chooses an employee; caller scope and assignment permission are checked by the endpoint. */
    public ServiceRequest assignRequest(UUID id, UUID assigneeId) {
        var request = requests.lockById(id).orElseThrow(() -> missing("Service request", id));
        assignTo(request, assigneeId);
        return request;
    }

    private void assignTo(ServiceRequest request, UUID assigneeId) {
        if (assigneeId == null)
            throw new BusinessException(HttpStatus.BAD_REQUEST, "SERVICE_ASSIGNEE_REQUIRED", "Chọn nhân viên nhận yêu cầu dịch vụ.");
        if (request.getStatus() != ServiceRequestStatus.REQUESTED && request.getStatus() != ServiceRequestStatus.ACCEPTED) invalid();
        var employee = users.findById(assigneeId).orElseThrow(() -> missing("User", assigneeId));
        if (employee.getStatus() != com.casms.identity.enums.UserStatus.ACTIVE
                || !requests.isEligibleAssignee(request.getServiceRequestId(), assigneeId))
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_ASSIGNEE_INELIGIBLE",
                    "Nhân viên phải đang hoạt động, có vai trò phục vụ trên tàu và được phân công trên đúng chuyến.");
        request.setAssignedUser(employee);
    }

    private void requireStartAllowed(ServiceRequest request) {
        var booking = request.getBooking();
        var cruise = booking == null ? null : booking.getCruise();
        Instant now = Instant.now();
        if (booking == null || booking.getBookingStatus() != BookingStatus.Confirmed || cruise == null
                || cruise.getStatus() != CruiseStatus.IN_PROGRESS
                || (request.getBookingPassenger() != null && request.getBookingPassenger().getParticipationStatus() != BookingPassengerParticipationStatus.Active))
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_START_NOT_ALLOWED",
                    "Chỉ bắt đầu phục vụ khi chuyến đang khởi hành và đặt chỗ/hành khách còn hiệu lực.");
        if (cruise.getDepartureDatetime() == null || cruise.getReturnDatetime() == null
                || now.isBefore(cruise.getDepartureDatetime()) || !now.isBefore(cruise.getReturnDatetime()))
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_START_OUTSIDE_WINDOW", "Chưa đến hoặc đã qua thời gian phục vụ của chuyến.");
        var slot = request.getServiceSchedule();
        if (slot != null && (slot.getStartsAt() == null || slot.getEndsAt() == null
                || now.isBefore(slot.getStartsAt()) || !now.isBefore(slot.getEndsAt())
                || "CANCELLED".equals(slot.getStatus()) || slot.isNeedsRevalidation()))
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_START_OUTSIDE_WINDOW",
                    "Chỉ bắt đầu trong giờ đã đặt; lượt đã hủy hoặc cần kiểm tra lại chưa thể phục vụ.");
        if (request.getService().getStatus() != ServiceStatus.ACTIVE
                || !requests.isEligibleAssignee(request.getServiceRequestId(), request.getAssignedUser().getUserId()))
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_START_NOT_ALLOWED", "Dịch vụ hoặc phân công nhân viên hiện không còn hợp lệ.");
    }

    public ServiceRequest transitionFromRequestApi(UUID id, UUID userId, boolean staff, String action,
            Integer fulfilledQuantity, String unitCode) {
        return transition(id, userId, action, true, staff, fulfilledQuantity, unitCode);
    }

    public ServiceRequest transitionAssignedRequest(UUID id, UUID userId, String action,
            Integer fulfilledQuantity, String unitCode) {
        // Scope is checked after acquiring the same row lock used by the command.
        requests.lockById(id).orElseThrow(() -> missing("Service request", id));
        requireAssignedWork(id, userId);
        if (!List.of("accept", "reject", "start", "complete").contains(action))
            throw new AccessDeniedException("Nhân viên chỉ thực hiện yêu cầu đã được phân công.");
        return transition(id, userId, action, true, true, fulfilledQuantity, unitCode);
    }

    private ServiceRequest transition(UUID id, UUID userId, String action, boolean requestApi,
            boolean staff, Integer fulfilledQuantity, String unitCode) {
        ServiceRequest r = requests.lockById(id).orElseThrow(() -> missing("Service request", id));
        if (requestApi && "complete".equals(action)) assertOwner(r, userId, staff);
        if ("complete".equals(action) && r.getStatus() == ServiceRequestStatus.COMPLETED
                && r.getAssignedUser() != null && r.getAssignedUser().getUserId().equals(userId)) {
            if (requestApi) validateFareFulfillment(r, fulfilledQuantity, unitCode);
            return r;
        }
        if ("cancel".equals(action) && r.getStatus() == ServiceRequestStatus.CANCELLED) {
            return r;
        }
        if ("reject".equals(action) && r.getStatus() == ServiceRequestStatus.REJECTED) {
            return r;
        }
        switch (action) {
            // POS/internal callers may explicitly claim work for their authenticated employee.
            case "assign" -> assignTo(r, userId);
            case "accept" -> {
                if (r.getStatus() != ServiceRequestStatus.REQUESTED) invalid();
                r.setStatus(ServiceRequestStatus.ACCEPTED);
            }
            case "reject" -> {
                if (r.getStatus() != ServiceRequestStatus.REQUESTED) invalid();
                r.setStatus(ServiceRequestStatus.REJECTED);
            }
            case "start" -> {
                if (r.getStatus() != ServiceRequestStatus.ACCEPTED
                        || r.getAssignedUser() == null
                        || !r.getAssignedUser().getUserId().equals(userId)) invalid();
                requireStartAllowed(r);
                r.setStatus(ServiceRequestStatus.IN_PROGRESS);
            }
            case "complete" -> {
                if (r.getStatus() != ServiceRequestStatus.IN_PROGRESS
                        || r.getAssignedUser() == null
                        || !r.getAssignedUser().getUserId().equals(userId)) invalid();
                var serviceId = r.getService().getServiceId();
                services.findByIdForUpdate(serviceId).orElseThrow(() -> missing("Service", serviceId));
                if (requestApi) validateFareFulfillment(r, fulfilledQuantity, unitCode);
                recordUsage(r, userId);
                r.setStatus(ServiceRequestStatus.COMPLETED);
                r.setCompletedAt(Instant.now());
            }
            case "cancel" -> {
                if (r.getStatus() != ServiceRequestStatus.REQUESTED
                        && r.getStatus() != ServiceRequestStatus.ACCEPTED) invalid();
                r.setStatus(ServiceRequestStatus.CANCELLED);
            }
            default -> throw new IllegalArgumentException("Unsupported request action");
        }
        if (r.getStatus() == ServiceRequestStatus.REJECTED
                || r.getStatus() == ServiceRequestStatus.CANCELLED)
            posLedger.reverseForRequest(id, userId);
        requireEdgeWriteAllowed(r);
        recordServiceRequestOutbox(r, "SERVICE_REQUEST_STATUS_CHANGED", userId);
        return r;
    }

    private static void validateFareFulfillment(ServiceRequest request, Integer fulfilledQuantity, String unitCode) {
        if (request.getFareBenefitSnapshotId() != null
                && (fulfilledQuantity == null || unitCode == null
                        || !Objects.equals(fulfilledQuantity, request.getQuantity())
                        || !Objects.equals(unitCode, request.getFareFulfillmentUnitCode()))) {
            throw new BusinessException("BENEFIT_FULFILLMENT_QUANTITY_INVALID",
                    "Cần xác nhận đã phục vụ toàn bộ số lượng yêu cầu và đúng đơn vị.");
        }
    }

    private void requireLegacyPrepaid(ServiceRequest request) {
        if ("PRE_CRUISE".equals(request.getUsageMode()) && request.getFareBenefitSnapshotId() == null
                && request.getUnitPriceSnapshot() != null && request.getUnitPriceSnapshot().signum() > 0)
            usageQuotas.requireLegacyPrepaid(request);
    }

    /** Called under the request row lock after endpoint role and record-scope checks. */
    public ServiceRequest markNoShow(UUID id, UUID actorId) {
        var request = requests.lockById(id).orElseThrow(() -> missing("Service request", id));
        if (request.getStatus() == ServiceRequestStatus.NO_SHOW) return request;
        if (request.getStatus() != ServiceRequestStatus.REQUESTED && request.getStatus() != ServiceRequestStatus.ACCEPTED)
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_NO_SHOW_INVALID_STATE", "Chỉ ghi nhận không đến cho yêu cầu đang chờ hoặc đã nhận, chưa bắt đầu phục vụ.");
        var slot = request.getServiceSchedule();
        if (slot == null || slot.getEndsAt() == null || Instant.now().isBefore(slot.getEndsAt()))
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_NO_SHOW_TOO_EARLY", "Chỉ ghi nhận khách không đến sau khi lượt phục vụ kết thúc.");
        services.findByIdForUpdate(request.getService().getServiceId())
                .orElseThrow(() -> missing("Service", request.getService().getServiceId()));
        recordUsage(request, actorId, true);
        request.setStatus(ServiceRequestStatus.NO_SHOW);
        request.setNoShowAt(Instant.now());
        requireEdgeWriteAllowed(request);
        recordServiceRequestOutbox(request, "SERVICE_REQUEST_NO_SHOW", actorId);
        return request;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.casms.edge.EdgeOwnershipService edgeOwnershipService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.casms.edge.EdgeSyncService edgeSyncService;

    private void requireEdgeWriteAllowed(ServiceRequest request) {
        UUID cruiseId = request != null && request.getBooking() != null && request.getBooking().getCruise() != null
                ? request.getBooking().getCruise().getCruiseId() : null;
        if (edgeOwnershipService != null && cruiseId != null) {
            edgeOwnershipService.requireWriteAllowed(cruiseId);
        }
    }

    private void recordServiceRequestOutbox(ServiceRequest request, String eventType, UUID actorId) {
        UUID cruiseId = request != null && request.getBooking() != null && request.getBooking().getCruise() != null
                ? request.getBooking().getCruise().getCruiseId() : null;
        if (edgeSyncService != null && cruiseId != null && request.getServiceRequestId() != null) {
            java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("serviceRequestId", request.getServiceRequestId().toString());
            payload.put("cruiseId", cruiseId.toString());
            if (request.getStatus() != null) payload.put("status", request.getStatus().name());
            if (request.getService() != null) payload.put("serviceId", request.getService().getServiceId().toString());
            if (request.getQuantity() != null) payload.put("quantity", request.getQuantity());
            edgeSyncService.recordOutboxEvent(
                    cruiseId, eventType, "SERVICE_REQUEST", request.getServiceRequestId(), 1L, actorId, payload);
        }
    }

    private void recordUsage(ServiceRequest r, UUID userId) {
        recordUsage(r, userId, false);
    }

    private void recordUsage(ServiceRequest r, UUID userId, boolean noShow) {
        if (r.getBooking() == null || r.getBooking().getBookingStatus() != BookingStatus.Confirmed)
            throw new IllegalStateException("Usage requires a confirmed booking");
        var cruise = r.getBooking().getCruise();
        if (cruise.getStatus() != CruiseStatus.IN_PROGRESS && !(noShow && cruise.getStatus() == CruiseStatus.COMPLETED))
            throw new IllegalStateException("Usage requires an in-progress cruise; late no-show may be recorded after completion");
        Instant now = Instant.now();
        if (!noShow && (now.isBefore(cruise.getDepartureDatetime()) || !now.isBefore(cruise.getReturnDatetime())))
            throw new IllegalStateException("Usage must be within the cruise dates");
        if (!noShow && r.getServiceSchedule() != null && (now.isBefore(r.getServiceSchedule().getStartsAt())
                || now.isAfter(r.getServiceSchedule().getEndsAt())))
            throw new IllegalStateException("Usage must be within the service schedule window");
        // One consumption identity is shared by completion and no-show. Row lock serializes terminal actions.
        String operation = "SERVICE_COMPLETE:" + r.getServiceRequestId();
        if (usages.findByOperationIdentity(operation).isPresent()) return;
        // Scheduled requests always consume quota on the booked slot's start day (handles cross-midnight & late no-show).
        Instant usageAt = r.getServiceSchedule() != null ? r.getServiceSchedule().getStartsAt() : now;
        requireLegacyPrepaid(r);
        usageQuotas.requireAvailable(r, usageAt);
        String unit = r.getFulfillmentUnitCodeSnapshot() != null
                ? r.getFulfillmentUnitCodeSnapshot()
                : r.getService().getUnitCode();
        if (r.getFareBenefitSnapshotId() != null) {
            fareEntitlements.validateServiceWindow(r.getFareBenefitSnapshotId(), r.getServiceSchedule());
            fareEntitlements.fulfill(r.getFareBenefitSnapshotId(), r.getBookingPassenger(),
                    CruisePackageContracts.ResourceType.SERVICE,
                    r.getService().getServiceId(), r.getQuantity(), unit, usageAt);
        }
        var usage = new ServiceUsage();
        usage.setServiceRequest(r); usage.setQuantity(r.getQuantity()); usage.setUsedAt(usageAt);
        usage.setRecordedBy(users.findById(userId).orElseThrow(() -> missing("User", userId)));
        usage.setFareBenefitSnapshotId(r.getFareBenefitSnapshotId());
        usage.setOperationIdentity(operation); usage.setUnitCodeSnapshot(unit);
        if (noShow) usage.setNote("NO_SHOW: khách không đến; quyền lợi được tính đã sử dụng.");
        usages.save(usage); r.getUsageRecords().add(usage);
    }

    public void assertOwner(ServiceRequest r, UUID userId, boolean staff) {
        if (staff) return;
        if (r.getPassenger().getUser() == null
                || !r.getPassenger().getUser().getUserId().equals(userId))
            throw new AccessDeniedException("Service request belongs to another passenger");
    }

    private void assertCapacity(Service service, long requestedQuantity, int existingQuantity) {
        if (service.getCapacity() == null) return;
        long used = activeQuantity(service.getServiceId()) - existingQuantity;
        if (used + requestedQuantity > service.getCapacity()) {
            throw new IllegalStateException(
                    "Requested quantity exceeds remaining service capacity");
        }
    }

    private long activeQuantity(UUID serviceId) {
        return requests.sumActiveQuantity(
                serviceId,
                List.of(
                        ServiceRequestStatus.REQUESTED,
                        ServiceRequestStatus.ACCEPTED,
                        ServiceRequestStatus.IN_PROGRESS));
    }

    private void assertSamePassenger(BookingPassenger bp, Passenger passenger) {
        if (!bp.getPassenger().getPassengerId().equals(passenger.getPassengerId()))
            throw new AccessDeniedException(
                    "Booking passenger does not belong to authenticated passenger");
    }

    private static void invalid() {
        throw new IllegalStateException("Invalid service request transition");
    }

    private static EntityNotFoundException missing(String what, UUID id) {
        return new EntityNotFoundException(what + " not found: " + id);
    }
}
