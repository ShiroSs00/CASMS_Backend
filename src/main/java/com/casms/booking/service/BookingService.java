package com.casms.booking.service;

import com.casms.booking.dto.request.CabinPricePreviewRequest;
import com.casms.booking.dto.response.CabinPricePreviewResponse;
import com.casms.booking.dto.request.BookingCancelRequest;
import com.casms.booking.dto.request.BookingContractAcceptRequest;
import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.BookingQuoteRequest;
import com.casms.booking.dto.request.CabinChangeRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.dto.response.AvailableCabinResponse;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.BookingPassengerResponse;
import com.casms.booking.dto.response.BookingQuoteResponse;
import com.casms.booking.dto.response.BookingSummaryResponse;
import com.casms.booking.dto.response.InstallmentResponse;
import com.casms.booking.dto.response.QuoteLineItem;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.BookingQuote;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingQuoteRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.cruisepackage.dto.CruisePackagePurchaseSelection;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.ship.repository.BookingAgentCruiseScope;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.notification.entity.Notification;
import com.casms.notification.repository.NotificationRepository;
import com.casms.notification.service.BookingEmailService;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.InstallmentStatus;
import com.casms.payment.enums.InstallmentType;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.entity.BookingPassengerPackage;
import com.casms.servicepackage.entity.TourPackage;
import com.casms.servicepackage.enums.TourPackageStatus;
import com.casms.servicepackage.repository.BookingPassengerPackageRepository;
import com.casms.servicepackage.service.CruiseServiceBundleService;
import com.casms.servicepackage.repository.TourPackageRepository;
import com.casms.ship.dto.response.Ship3dConfigurationResponse.Vector3;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruisePricingPolicy;
import com.casms.ship.entity.Itinerary;
import com.casms.ship.entity.ShipModel;
import com.casms.ship.entity.ShipModelObject;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.ItineraryStatus;
import com.casms.ship.enums.PricingPolicyStatus;
import com.casms.ship.enums.ShipModelStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruisePricingPolicyRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseTourPackageRepository;
import com.casms.ship.repository.ItineraryRepository;
import com.casms.ship.repository.ShipModelObjectRepository;
import com.casms.ship.repository.ShipModelRepository;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.trip.entity.IdempotencyRecord;
import com.casms.trip.repository.IdempotencyRecordRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.cruisepackage.service.CruisePackageCabinMappingService;
import com.casms.cruisepackage.service.CruisePackageEntitlementService;
import com.casms.cruisepackage.service.CruisePackagePurchaseSnapshotService;
import com.casms.cruisepackage.service.CruisePackageService;
import com.casms.notification.service.NotificationService;
import com.casms.payment.dto.request.RefundCreateRequest;
import com.casms.payment.service.BookingPaymentBalanceHelper;
import com.casms.payment.service.HoldExpiryRefundRecoveryService;
import com.casms.payment.service.RefundService;
import org.springframework.beans.factory.annotation.Autowired;
import com.casms.ship.service.DepartureSaleTermsService;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingService {

    private final BookingRepository bookingRepository;
    private final BookingPassengerRepository bookingPassengerRepository;
    private final CabinAssignmentRepository cabinAssignmentRepository;
    private final BookingContractRepository bookingContractRepository;
    private final CruiseRepository cruiseRepository;
    private final CabinRepository cabinRepository;
    private final ShipModelRepository shipModelRepository;
    private final ShipModelObjectRepository shipModelObjectRepository;
    private final PassengerRepository passengerRepository;
    private final TourPackageRepository tourPackageRepository;
    private final BookingPassengerPackageRepository bookingPassengerPackageRepository;
    @Autowired(required = false)
    private CruiseServiceBundleService serviceBundleService;
    @Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final InstallmentRepository installmentRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final NotificationRepository notificationRepository;
    private final BusinessCodeGenerator businessCodeGenerator;
    private final CruiseTourPackageRepository cruiseTourPackageRepository;
    private final ItineraryRepository itineraryRepository;
    private final CruisePricingPolicyRepository cruisePricingPolicyRepository;

    @Value("${casms.commercial-terms.approved-package-payment-terms:false}")
    private boolean approvedPackagePaymentTerms;
    private final BookingQuoteRepository bookingQuoteRepository;
    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final ObjectMapper objectMapper;
    private final BookingEmailService bookingEmailService;
    private final NotificationService notificationService;
    @Autowired(required = false)
    private RefundService refundService;
    @Autowired(required = false)
    private HoldExpiryRefundRecoveryService holdExpiryRefundRecoveryService;

    private final CruiseMainflowService mainflow;
    private final JdbcTemplate jdbcTemplate;
    private final CruisePackageService cruisePackageService;
    private final CruisePackageCabinMappingService cruisePackageCabinMappings;
    private final CruisePackagePurchaseSnapshotService cruisePackagePurchaseSnapshotService;
    private final CruisePackageEntitlementService cruisePackageEntitlementService;
    private final DepartureSaleTermsService departureSaleTermsService;
    private final FareHoldInventory fareHoldInventory;
    private final CruiseCheckinRepository cruiseCheckinRepository;

    /** Tra cứu danh sách các phòng còn trống trên tàu của chuyến đi để khách hàng tự chọn. */
    @Transactional(readOnly = true)
    public List<AvailableCabinResponse> getAvailableCabins(
            UUID cruiseId, UUID deckId, CabinType cabinType, Integer minCapacity) {
        return findAvailableCabins(cruiseId, deckId, cabinType, minCapacity, false);
    }

    @Transactional(readOnly = true)
    public List<AvailableCabinResponse> getThreeDimensionalAvailableCabins(
            UUID cruiseId, UUID deckId, CabinType cabinType, Integer minCapacity) {
        return findAvailableCabins(cruiseId, deckId, cabinType, minCapacity, true);
    }

    @Transactional(readOnly = true)
    public boolean hasMappedCabinInventory(UUID cruiseId, Set<UUID> cabinIds) {
        if (cruiseId == null || cabinIds == null || cabinIds.isEmpty()) {
            return false;
        }
        Cruise cruise = cruiseRepository.findById(cruiseId).orElse(null);
        if (cruise == null || cruise.getShip() == null) {
            return false;
        }
        return fareHoldInventory.hasAvailableCabinInPool(cruise, cabinIds);
    }

    @Transactional(readOnly = true)
    public CabinPricePreviewResponse previewCabinPrices(CabinPricePreviewRequest request, CasmsPrincipal principal) {
        UUID cruiseId = request.cruiseId();
        if (principal != null) requireAssignedCruise(cruiseId, principal);
        Cruise cruise = requireCabinSale(cruiseId);
        var available = cabinRepository.findAllById(request.rooms().stream()
                        .map(CabinPricePreviewRequest.Room::cabinId).toList()).stream()
                .collect(Collectors.toMap(Cabin::getCabinId, cabin -> cabin));
        var rates = mainflow.approvedRoomRates(cruiseId);
        if (rates.isEmpty()) {
            throw new BusinessException(HttpStatus.CONFLICT, "CABIN_ROOM_RATE_NOT_APPROVED",
                    "Chuyến chưa có giá phòng VND V3 được phê duyệt.");
        }
        var seen = new HashSet<UUID>();
        var rooms = new ArrayList<CabinPricePreviewResponse.Room>();
        BigDecimal subtotal = BigDecimal.ZERO;
        long approvedRevision = 0;
        for (var room : request.rooms()) {
            if (!seen.add(room.cabinId())) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "CABIN_ROOM_DUPLICATE",
                        "Mỗi phòng chỉ được chọn một lần trong bản tính giá.");
            }
            var cabin = available.get(room.cabinId());
            if (cabin == null || cabin.getStatus() != CabinStatus.AVAILABLE || cabin.getShip() == null
                    || !cruise.getShip().getShipId().equals(cabin.getShip().getShipId())
                    || cabin.getCapacity() == null || cabin.getCapacity() > 20
                    || cabin.getCapacity() < room.passengerCount()
                    || cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(room.cabinId(), cruiseId)>0) {
                throw new BusinessException(HttpStatus.CONFLICT, "CABIN_ROOM_UNAVAILABLE",
                        "Phòng đã chọn không trống nguyên phòng hoặc không đủ sức chứa.");
            }
            var rate = rates.get(cabin.getCabinType());
            if (rate == null) {
                throw new BusinessException(HttpStatus.CONFLICT, "CABIN_ROOM_RATE_NOT_APPROVED",
                        "Loại phòng đã chọn chưa có giá VND V3 được phê duyệt.");
            }
            approvedRevision = rate.approvedRevision();
            subtotal = subtotal.add(rate.roomAmountVnd());
            rooms.add(new CabinPricePreviewResponse.Room(room.cabinId(), cabin.getCabinType(),
                    room.passengerCount(), rate.roomAmountVnd()));
        }
        return new CabinPricePreviewResponse(cruiseId, "VND", approvedRevision, List.copyOf(rooms), subtotal);
    }

    private Cruise requireCabinSale(UUID cruiseId) {
        Cruise cruise = getCruise(cruiseId);
        if ("CABIN_ONLY".equals(cruise.getSaleScope()) && mainflow.isApprovedCabinOnly(cruiseId))
            mainflow.requireCabinOnlyBookable(cruiseId);
        else mainflow.requireBookable(cruiseId);
        if (cruise.getOpenedForSaleAt() == null || cruise.getStatus() != CruiseStatus.PUBLISHED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CRUISE_NOT_OPEN_FOR_SALE",
                    "Chuyến khởi hành chưa được công bố mở bán (Trạng thái: "
                            + cruise.getStatus()
                            + ")");
        }
        if (cruise.getStoppedAt() != null) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CRUISE_SALE_STOPPED",
                    "Chuyến khởi hành đang tạm dừng mở bán, không thể tra cứu hoặc đặt phòng");
        }
        Itinerary itinerary =
                itineraryRepository
                        .findByCruiseCruiseId(cruise.getCruiseId())
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                HttpStatus.CONFLICT,
                                                "CRUISE_NOT_OPEN_FOR_SALE",
                                                "Chuyến khởi hành chưa có lịch trình mở bán"));
        if (itinerary.getStatus() == ItineraryStatus.SUSPENDED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SALE_SUSPENDED",
                    "Chuyến khởi hành đang tạm dừng mở bán, không thể tra cứu hoặc đặt phòng");
        }
        if (itinerary.getStatus() != ItineraryStatus.OPEN_FOR_SALE) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CRUISE_NOT_OPEN_FOR_SALE",
                    "Lịch trình chuyến khởi hành chưa mở bán thương mại");
        }
        if (cruise.getDepartureDatetime() != null
                && cruise.getDepartureDatetime().isBefore(Instant.now())) {
            throw new BusinessException(
                    "CRUISE_ALREADY_DEPARTED",
                    "Chuyến khởi hành đã khởi hành, không thể đặt phòng");
        }
        if (cruise.getShip() == null) {
            throw new BusinessException(
                    "CRUISE_NO_SHIP", "Cruise does not have an assigned ship yet");
        }

        if (!mainflow.usesUnifiedPackages(cruiseId)) {
            Optional<CruisePricingPolicy> policyOpt =
                    cruisePricingPolicyRepository
                            .findByCruise_CruiseId(cruiseId)
                            .filter(p -> p.getStatus() == PricingPolicyStatus.APPROVED);
            if (policyOpt.isEmpty()) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "PRICING_POLICY_NOT_APPROVED",
                        "Chính sách giá của chuyến khởi hành chưa được phê duyệt, không thể tra cứu giá"
                            + " hoặc phòng mở bán");
            }
        }

        return cruise;
    }

    private List<AvailableCabinResponse> findAvailableCabins(
            UUID cruiseId,
            UUID deckId,
            CabinType cabinType,
            Integer minCapacity,
            boolean includeModelPlacement) {
        Cruise cruise = requireCabinSale(cruiseId);
        UUID shipId = cruise.getShip().getShipId();

        ShipModel model =
                includeModelPlacement
                        ? shipModelRepository
                                .findByShipShipIdAndModelKeyIsNotNullAndStatusOrderByCreatedAtDesc(
                                        shipId, ShipModelStatus.READY)
                                .stream()
                                .findFirst()
                                .orElse(null)
                        : null;
        Map<UUID, ShipModelObject> modelObjectsByCabinId =
                model == null
                        ? Map.of()
                        : shipModelObjectRepository
                                .findByShipModelShipModelId(model.getShipModelId())
                                .stream()
                                .filter(object -> object.getCabin() != null)
                                .collect(
                                        Collectors.toMap(
                                                object -> object.getCabin().getCabinId(),
                                                object -> object,
                                                (first, ignored) -> first));

        List<Cabin> cabins =
                cabinRepository.searchAvailable(shipId, deckId, cabinType, minCapacity, null);
        var approvedRoomRates = mainflow.approvedRoomRates(cruiseId);
        List<AvailableCabinResponse> results = new ArrayList<>();

        for (Cabin cabin : cabins) {
            if (cabin.getCapacity() != null && cabin.getCapacity() > 20) {
                continue;
            }
            long currentOccupied =
                    cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                            cabin.getCabinId(), cruiseId);
            int remaining = cabin.getCapacity() - (int) currentOccupied;

            if (currentOccupied>0 && "CABIN_ONLY".equals(cruise.getSaleScope())
                    && approvedRoomRates.containsKey(cabin.getCabinType())) continue;
            if (remaining > 0 && (minCapacity == null || remaining >= minCapacity)) {
                AvailableCabinResponse res = new AvailableCabinResponse();
                res.setCabinId(cabin.getCabinId());
                res.setCabinNumber(cabin.getCabinNumber());
                res.setDeckId(cabin.getDeck() != null ? cabin.getDeck().getDeckId() : null);
                res.setDeckNumber(cabin.getDeck() != null ? cabin.getDeck().getDeckNumber() : null);
                res.setDeckName(cabin.getDeck() != null ? cabin.getDeck().getDeckName() : null);
                res.setCabinType(cabin.getCabinType());
                res.setCapacity(cabin.getCapacity());
                res.setRemainingCapacity(remaining);
                res.setIsAccessible(cabin.getIsAccessible());
                BigDecimal multiplier =
                        (cabin.getDeck() != null && cabin.getDeck().getPriceMultiplier() != null)
                                ? cabin.getDeck().getPriceMultiplier()
                                : BigDecimal.valueOf(1.00);
                res.setPriceMultiplier(multiplier);
                BigDecimal baseFare = getBaseCabinFareForCruise(cruiseId, cabin.getCabinType());
                res.setEstimatedPrice(
                        baseFare != null
                                ? baseFare.multiply(multiplier).setScale(2, RoundingMode.HALF_UP)
                                : null);
                var approvedRoomRate = approvedRoomRates.get(cabin.getCabinType());
                if (approvedRoomRate != null) {
                    res.setApprovedRoomPriceVnd(approvedRoomRate.roomAmountVnd());
                }
                if (includeModelPlacement) {
                    ShipModelObject mapping = modelObjectsByCabinId.get(cabin.getCabinId());
                    if (model != null) res.setModelId(model.getShipModelId());
                    if (mapping != null) {
                        res.setModelNodeKey(mapping.getNodeKey());
                    }
                    Double x =
                            mapping != null && mapping.getPositionX() != null
                                    ? mapping.getPositionX()
                                    : cabin.getModelPositionX();
                    Double y =
                            mapping != null && mapping.getPositionY() != null
                                    ? mapping.getPositionY()
                                    : cabin.getModelPositionY();
                    Double z =
                            mapping != null && mapping.getPositionZ() != null
                                    ? mapping.getPositionZ()
                                    : cabin.getModelPositionZ();
                    Double rx =
                            mapping != null && mapping.getRotationX() != null
                                    ? mapping.getRotationX()
                                    : cabin.getModelRotationX();
                    Double ry =
                            mapping != null && mapping.getRotationY() != null
                                    ? mapping.getRotationY()
                                    : cabin.getModelRotationY();
                    Double rz =
                            mapping != null && mapping.getRotationZ() != null
                                    ? mapping.getRotationZ()
                                    : cabin.getModelRotationZ();
                    if (x != null || y != null || z != null) {
                        res.setModelPosition(new Vector3(x, y, z));
                    }
                    if (rx != null || ry != null || rz != null) {
                        res.setModelRotation(new Vector3(rx, ry, rz));
                    }
                    if (cabin.getModelWidth() != null
                            || cabin.getModelHeight() != null
                            || cabin.getModelDepth() != null) {
                        res.setModelDimensions(
                                new Vector3(
                                        cabin.getModelWidth(),
                                        cabin.getModelHeight(),
                                        cabin.getModelDepth()));
                    }
                }
                results.add(res);
            }
        }

        return results;
    }

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    /** Tự động giải phóng các đơn đặt chỗ tạm (Draft/Hold) đã quá hạn giữ chỗ (Hold TTL). */
    @Transactional
    public int releaseExpiredHolds() {
        Instant scanTime = Instant.now();
        List<Booking> expired = bookingRepository.findExpiredHoldBookings(scanTime);
        int count = 0;
        for (Booking candidate : expired) {
            Booking b =
                    candidate.getBookingId() != null
                            ? bookingRepository.findByIdForUpdate(candidate.getBookingId()).orElse(candidate)
                            : candidate;
            if (entityManager != null && entityManager.contains(b)) {
                entityManager.refresh(b);
            }
            Instant now = Instant.now();
            if (b.getBookingStatus() != BookingStatus.Draft
                    || !BookingPaymentBalanceHelper.isHoldExpired(b, now)) {
                continue;
            }
            // B01-DEC-EXPIRED-PAID (Option A): Terminate expired Draft bookings even when
            // confirmed payments exist; preserve payment evidence, release inventory, and hand off
            // eligible refundable balance to Finance via Refund.Requested (HOLD_EXPIRED:{bookingId}:{paymentId}).
            b.setBookingStatus(BookingStatus.Cancelled);
            b.setCancelledAt(now);
            b.setCancellationReason("HOLD_EXPIRED");
            bookingRepository.save(b);

            List<BookingPassenger> passengers =
                    bookingPassengerRepository.findByBookingBookingId(b.getBookingId());
            for (BookingPassenger bp : passengers) {
                bp.setParticipationStatus(BookingPassengerParticipationStatus.Cancelled);
                bookingPassengerRepository.save(bp);

                cabinAssignmentRepository
                        .findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                                bp.getBookingPassengerId())
                        .ifPresent(
                                ca -> {
                                    ca.setValidTo(now);
                                    ca.setChangeReason("Đơn giữ chỗ đã hết hạn (Hold TTL expired)");
                                    cabinAssignmentRepository.save(ca);
                                });
            }

            bookingContractRepository
                    .findByBookingBookingId(b.getBookingId())
                    .ifPresent(
                            c -> {
                                if (c.getStatus() != BookingContractStatus.Cancelled) {
                                    c.setStatus(BookingContractStatus.Cancelled);
                                    bookingContractRepository.save(c);
                                }
                            });

            List<Installment> installments =
                    installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(b.getBookingId());
            for (Installment inst : installments) {
                if (inst.getStatus() != InstallmentStatus.Cancelled) {
                    inst.setStatus(InstallmentStatus.Cancelled);
                    installmentRepository.save(inst);
                }
            }

            createHoldExpiredRefunds(b);
            count++;
        }
        if (count > 0) {
            log.info("Released {} expired booking holds", count);
        }
        return count;
    }

    /**
     * B01-DEC-EXPIRED-PAID (Option A) & R01: Immediate best-effort post-commit trigger delegating
     * to {@link HoldExpiryRefundRecoveryService}, which is the single source of truth for
     * hold-expired refund eligibility, balance calculation, locking, and idempotency. If this
     * callback fails or the JVM crashes after booking cancellation commits, the periodic durable
     * recovery scan in {@code PaymentScheduler} recovers the same persisted booking.
     */
    private void createHoldExpiredRefunds(Booking booking) {
        if (holdExpiryRefundRecoveryService == null
                || booking == null
                || booking.getBookingId() == null) {
            return;
        }
        UUID bookingId = booking.getBookingId();
        Runnable dispatch = () -> {
            try {
                holdExpiryRefundRecoveryService.recoverForBooking(bookingId);
            } catch (Exception ex) {
                log.error(
                        "Immediate hold-expiry refund handoff failed for booking {}; booking"
                            + " cancellation and cabin release preserved for durable scheduler"
                            + " recovery: {}",
                        bookingId,
                        ex.getMessage(),
                        ex);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            dispatch.run();
                        }
                    });
        } else {
            dispatch.run();
        }
    }

    /** Đặt chỗ chuyến đi mới - Hành khách tự chọn phòng cụ thể và gói dịch vụ. */
    @Transactional
    public BookingDetailResponse createBooking(
            BookingCreateRequest request, CasmsPrincipal principal) {
        requireSupportedSaleCurrency(request.getCurrency());
        requireAssignedCruise(request.getCruiseId(), principal);
        log.info("Creating new booking for cruise: {}", request.getCruiseId());
        releaseExpiredHolds();

        if (request.getPassengers() == null || request.getPassengers().isEmpty()) {
            throw new BusinessException(
                    "PASSENGERS_REQUIRED",
                    "At least one passenger must be included in the booking");
        }

        if (request.getPassengers().stream().anyMatch(Objects::isNull))
            throw new BusinessException("PASSENGERS_REQUIRED", "Passenger details cannot be null");

        // Validate primary passenger contact information for guest booking
        PassengerBookingItemRequest primaryPassenger = request.getPassengers().get(0);
        if ((principal == null || principal.isStaff() || principal.isAdmin())
                && (primaryPassenger.getEmail() == null || primaryPassenger.getEmail().isBlank())) {
            throw new BusinessException(
                    "PRIMARY_EMAIL_REQUIRED",
                    "Email of the primary passenger is required for booking confirmation and"
                        + " contract signing");
        }

        // Validate document numbers, cabin assignment presence, and consistency within the booking
        // request
        Set<String> documentNumbers = new HashSet<>();
        for (PassengerBookingItemRequest pReq : request.getPassengers()) {
            if (pReq.getDocumentNumber() != null && !pReq.getDocumentNumber().isBlank()) {
                String doc = pReq.getDocumentNumber().trim().toUpperCase();
                if (!documentNumbers.add(doc)) {
                    throw new BusinessException(
                            "DUPLICATE_PASSENGER_DOCUMENT",
                            "Duplicate passenger document number in the same booking: "
                                    + pReq.getDocumentNumber());
                }
            }
            if (pReq.getDocumentType() != null
                    && (pReq.getDocumentNumber() == null || pReq.getDocumentNumber().isBlank())) {
                throw new BusinessException(
                        "DOCUMENT_NUMBER_REQUIRED",
                        "Document number is required when document type is specified for passenger:"
                            + " "
                                + pReq.getFullName());
            }
        }

        User bookedByUser;
        if (principal != null && principal.getUserId() != null && !principal.isStaff() && !principal.isAdmin()) {
            bookedByUser = getUser(principal.getUserId());
            if (!bookedByUser.hasRole(Role.PASSENGER)) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "PASSENGER_ACCOUNT_REQUIRED",
                        "Booking requires a passenger account or authorized booking staff");
            }
            if (!Boolean.TRUE.equals(request.getBookForOthers())
                    && primaryPassenger.getEmail() != null && !primaryPassenger.getEmail().isBlank()
                    && !primaryPassenger.getEmail().trim().equalsIgnoreCase(bookedByUser.getEmail())) {
                throw new BusinessException(HttpStatus.CONFLICT, "PASSENGER_IDENTITY_MISMATCH",
                        "Primary passenger contact must match the authenticated passenger account");
            }
        } else {
            // Guest booking: Hành khách đặt tour khi chưa đăng nhập
            bookedByUser = resolveOrCreateGuestUser(primaryPassenger);
        }

        // 1. Kiểm tra Chuyến đi (Cruise)
        Cruise cruise =
                cruiseRepository
                        .findByIdForUpdate(request.getCruiseId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Cruise", request.getCruiseId()));
        boolean cabinOnly = Boolean.TRUE.equals(request.getCabinOnly());
        if (cabinOnly) mainflow.requireCabinOnlyBookable(cruise.getCruiseId());
        else mainflow.requireBookable(cruise.getCruiseId());
        if (cruise.getOpenedForSaleAt() == null || cruise.getStatus() != CruiseStatus.PUBLISHED) {
            throw new BusinessException(
                    "INVALID_CRUISE_STATUS",
                    "Bookings can only be created for PUBLISHED cruises (Current: "
                            + cruise.getStatus()
                            + ")");
        }
        // BE-08B / BE-R00: Gating - Check if itinerary exists and is OPEN_FOR_SALE
        Itinerary itinerary =
                itineraryRepository
                        .findByCruiseCruiseId(cruise.getCruiseId())
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                "CRUISE_NOT_OPEN_FOR_SALE",
                                                "Chuyến khởi hành chưa có lịch trình mở bán thương"
                                                    + " mại"));
        if (itinerary.getStatus() == ItineraryStatus.SUSPENDED) {
            throw new BusinessException(
                    "SALE_SUSPENDED",
                    "Chuyến khởi hành đang tạm dừng mở bán, không thể tiếp nhận đặt chỗ mới");
        }
        if (itinerary.getStatus() != ItineraryStatus.OPEN_FOR_SALE) {
            throw new BusinessException(
                    "CRUISE_NOT_OPEN_FOR_SALE",
                    "Chuyến khởi hành chưa mở bán thương mại (Trạng thái lịch trình: "
                            + itinerary.getStatus()
                            + ")");
        }
        if (cruise.getDepartureDatetime().isBefore(Instant.now())) {
            throw new BusinessException(
                    "CRUISE_ALREADY_DEPARTED", "Cannot book a cruise that has already departed");
        }
        if (cruise.getShip() == null) {
            throw new BusinessException(
                    "CRUISE_NO_SHIP", "Cruise does not have an assigned ship yet");
        }

        boolean unified = mainflow.usesUnifiedPackages(cruise.getCruiseId());
        List<BookingResourceSelection> requested = request.getPassengers().stream()
                .map(BookingResourceSelection::from)
                .map(selection -> cabinOnly ? selection.validateCabinOnly(unified) : selection.validate(unified))
                .toList();
        if (unified) cruisePackageCabinMappings.lockShip(cruise.getShip().getShipId());

        // 2. Kiểm tra tổng sức chứa tàu
        int totalNewPassengers = request.getPassengers().size();
        long currentBookedPassengers =
                bookingPassengerRepository.countActivePassengersByCruiseId(cruise.getCruiseId());
        if (currentBookedPassengers + totalNewPassengers > cruise.getShip().getTotalCapacity()) {
            throw new BusinessException(
                    "EXCEEDS_SHIP_CAPACITY",
                    String.format(
                            "Not enough capacity on ship (Total: %d, Booked: %d, Requested: %d)",
                            cruise.getShip().getTotalCapacity(),
                            currentBookedPassengers,
                            totalNewPassengers));
        }

        // 3. Kiểm tra các cabin khách hàng tự chọn
        // Gom nhóm hành khách theo cabinId để kiểm tra sức chứa phòng
        Map<UUID, List<PassengerBookingItemRequest>> cabinPassengersMap =
                request.getPassengers().stream()
                        .filter(passenger -> passenger.getCabinId() != null)
                        .collect(Collectors.groupingBy(PassengerBookingItemRequest::getCabinId));

        List<UUID> sortedCabinIds = cabinPassengersMap.keySet().stream().sorted().toList();

        Map<UUID, Cabin> validatedCabins = new HashMap<>();
        for (UUID cabinId : sortedCabinIds) {
            List<PassengerBookingItemRequest> passengersInCabin = cabinPassengersMap.get(cabinId);

            Cabin cabin =
                    cabinRepository
                            .findByIdForUpdate(cabinId)
                            .orElseThrow(() -> new ResourceNotFoundException("Cabin", cabinId));

            if (!cabin.getShip().getShipId().equals(cruise.getShip().getShipId())) {
                throw new BusinessException(
                        "CABIN_SHIP_MISMATCH",
                        "Cabin "
                                + cabin.getCabinNumber()
                                + " does not belong to the cruise ship: "
                                + cruise.getShip().getShipName());
            }

            if (cabin.getStatus() != CabinStatus.AVAILABLE) {
                throw new BusinessException(
                        "CABIN_NOT_AVAILABLE",
                        "Cabin "
                                + cabin.getCabinNumber()
                                + " is currently in status: "
                                + cabin.getStatus());
            }

            long currentOccupied =
                    cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                            cabinId, cruise.getCruiseId());
            int remaining = cabin.getCapacity() - (int) currentOccupied;

            if (unified && currentOccupied > 0) {
                throw new BusinessException(
                        "CABIN_OVERCAPACITY",
                        String.format(
                                "Cabin %s is already occupied by another booking and cannot be"
                                    + " shared across independent cruise-package groups",
                                cabin.getCabinNumber()));
            }
            if (passengersInCabin.size() > remaining || (cabinOnly && passengersInCabin.size()>2)) {
                throw new BusinessException(
                        "CABIN_OVERCAPACITY",
                        String.format(
                                "Cabin %s has only %d available slot(s), but %d passengers were"
                                    + " assigned to it",
                                cabin.getCabinNumber(), remaining, passengersInCabin.size()));
            }

            validatedCabins.put(cabinId, cabin);
        }

        // Legacy category limits. Unified inventory is checked with mapped cabins and unassigned holds below.
        if (!unified) {
            Map<CabinType, Long> requestedPassengersByType =
                    request.getPassengers().stream()
                            .map(p -> validatedCabins.get(p.getCabinId()).getCabinType())
                            .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));

            for (Map.Entry<CabinType, Long> entry : requestedPassengersByType.entrySet()) {
                CabinType type = entry.getKey();
                Long requestedSlots = entry.getValue();
                Long totalSlotsForType =
                        cabinRepository.sumCapacityByShipIdAndCabinType(
                                cruise.getShip().getShipId(), type);
                if (totalSlotsForType == null || totalSlotsForType == 0) {
                    throw new BusinessException(
                            "CABIN_TYPE_NOT_CONFIGURED",
                            "Hạng phòng "
                                    + type
                                    + " chưa có chỗ khả dụng trên tàu: "
                                    + cruise.getShip().getShipName());
                }
                long activeAssignmentsForType =
                        cabinAssignmentRepository.countActiveAssignmentsByCabinTypeAndCruise(
                                type, cruise.getCruiseId());
                long remainingSlotsForType = Math.max(0, totalSlotsForType - activeAssignmentsForType);
                if (requestedSlots > remainingSlotsForType) {
                    throw new BusinessException(
                            "CABIN_TYPE_EXHAUSTED",
                            String.format(
                                    "Hạng phòng %s không còn đủ chỗ khả dụng (Còn lại: %d, Yêu cầu:"
                                        + " %d). Hệ thống từ chối bán để chống oversell.",
                                    type, remainingSlotsForType, requestedSlots));
                }
        }

        }

        // 4. Kiểm tra các gói tour (TourPackage) và tính tổng tiền vé
        Map<UUID, TourPackage> validatedPackages = new HashMap<>();
        BigDecimal totalPackageAmount = BigDecimal.ZERO;
        BigDecimal totalCabinBaseAmount = BigDecimal.ZERO;

        BookingQuote validatedQuote = null;
        EffectiveCommercialTermsService.SaleTerms acceptedSaleTerms = null;
        List<QuoteLineItem> quoteLineItems = null;
        List<QuoteLineItem> matchedQuoteLines = List.of();
        boolean isStaff =
                principal != null
                        && (principal.hasAuthority("BOOKING_MANAGE")
                                || principal.hasAuthority("ROLE_ADMIN"));
        if (request.getQuoteId() == null && (unified || !isStaff)) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "QUOTE_REQUIRED",
                    "Báo giá (quoteId) là bắt buộc đối với khách hàng khi tạo đơn đặt chỗ.");
        }

        if (request.getQuoteId() != null) {
            validatedQuote =
                    bookingQuoteRepository
                            .findById(request.getQuoteId())
                            .orElseThrow(
                                    () ->
                                            new ResourceNotFoundException(
                                                    "BookingQuote", request.getQuoteId()));

            if ("COMMITTED".equalsIgnoreCase(validatedQuote.getStatus())) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "QUOTE_ALREADY_COMMITTED",
                        "Báo giá này đã được sử dụng để tạo đơn đặt chỗ trước đó. Không thể tái sử"
                            + " dụng.");
            }
            if (!validatedQuote.getCruise().getCruiseId().equals(cruise.getCruiseId())) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "QUOTE_CRUISE_MISMATCH",
                        "Báo giá không thuộc về chuyến khởi hành này");
            }
            if ("INVALIDATED".equalsIgnoreCase(validatedQuote.getStatus())
                    || "CANCELLED".equalsIgnoreCase(validatedQuote.getStatus())) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "QUOTE_INVALIDATED",
                        "Báo giá không còn hiệu lực do chính sách giá đã thay đổi hoặc đã bị hủy");
            }
            if (validatedQuote.isExpired()) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "QUOTE_EXPIRED",
                        "Báo giá đã hết hạn, vui lòng yêu cầu báo giá mới trước khi hoàn tất đặt"
                            + " vé");
            }
            if (validatedQuote.getUser() != null) {
                boolean isOwner =
                        principal != null
                                && validatedQuote
                                        .getUser()
                                        .getUserId()
                                        .equals(principal.getUserId());
                if (!isOwner && !isStaff) {
                    throw new BusinessException(
                            HttpStatus.FORBIDDEN,
                            "QUOTE_OWNERSHIP_MISMATCH",
                            "Không thể sử dụng báo giá của tài khoản người dùng khác");
                }
            } else if (!isStaff
                    && (validatedQuote.getGuestToken() == null
                            || validatedQuote.getGuestToken().isBlank()
                            || request.getQuoteGuestToken() == null
                            || !MessageDigest.isEqual(
                                    request.getQuoteGuestToken()
                                            .getBytes(StandardCharsets.UTF_8),
                                    Objects.toString(validatedQuote.getGuestToken(), "")
                                            .getBytes(StandardCharsets.UTF_8)))) {
                throw new BusinessException(
                        HttpStatus.FORBIDDEN,
                        "QUOTE_OWNERSHIP_MISMATCH",
                        "Không thể sử dụng báo giá của khách vãng lai khác");
            }

            quoteLineItems = readQuoteLines(validatedQuote);
            if (cabinOnly != isCabinOnlyQuote(quoteLineItems)) throw quoteSelectionMismatch();
            matchedQuoteLines = matchQuoteLines(requested, quoteLineItems);
            if (unified) {
                acceptedSaleTerms = verifyUnifiedQuote(cruise, validatedQuote, quoteLineItems);
                verifyFareGroupIntegrity(matchedQuoteLines);
                for (QuoteLineItem line : matchedQuoteLines) {
                    Cabin cabin = validatedCabins.get(line.getCabinId());
                    if (cabinOnly) {
                        if (cabin == null || cabin.getCabinType()!=line.getCabinType()) throw quoteSelectionMismatch();
                    } else {
                        verifyFareCabin(cruise, cabin, line.getFareSelection());
                    }
                }
                fareHoldInventory.verify(cruise, matchedQuoteLines);
            }
        }

        CruisePricingPolicy policy = approvedPricingPolicy(cruise.getCruiseId(), unified);
        EffectiveCommercialTermsService.Terms terms = resolveEffectiveTerms(cruise, acceptedSaleTerms, policy);
        String initialCurrency = terms.currency();
        if (validatedQuote != null) {
            requireMatchingCurrency(initialCurrency, validatedQuote.getCurrency());
            verifyEffectiveTerms(validatedQuote, terms);
            if (!unified && !terms.version().equals(validatedQuote.getPolicyVersion())) {
                throw staleCommercialTerms();
            }
        }

        if (!unified) {
            for (PassengerBookingItemRequest pReq : request.getPassengers()) {
                Cabin cabin = validatedCabins.get(pReq.getCabinId());
                BigDecimal baseFare = policy.getBaseFareForCabinType(cabin.getCabinType());
                if (baseFare == null) {
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "CABIN_TYPE_UNPRICED",
                            "Hạng phòng "
                                    + cabin.getCabinType()
                                    + " chưa được định giá trong chính sách hoặc gói của chuyến khởi hành");
                }
                BigDecimal multiplier =
                        (cabin.getDeck() != null && cabin.getDeck().getPriceMultiplier() != null)
                                ? cabin.getDeck().getPriceMultiplier()
                                : BigDecimal.valueOf(1.00);
                BigDecimal cabinPrice = baseFare.multiply(multiplier).setScale(currencyScale(initialCurrency, 2), RoundingMode.HALF_UP);
                totalCabinBaseAmount = totalCabinBaseAmount.add(cabinPrice);

                if (pReq.getTourPackageId() != null) {
                    TourPackage pkg =
                            tourPackageRepository
                                    .findById(pReq.getTourPackageId())
                                    .orElseThrow(
                                            () ->
                                                    new ResourceNotFoundException(
                                                            "TourPackage", pReq.getTourPackageId()));
                    if (pkg.getStatus() != TourPackageStatus.ACTIVE) {
                        throw new BusinessException(
                                "PACKAGE_NOT_ACTIVE",
                                "Tour package is not currently ACTIVE: " + pkg.getPackageName());
                    }
                    // BE-07 / BE-08B / BE-12: Product gate - Package must be assigned to this Cruise
                    // and active for sale
                    boolean assignedToCruise =
                            cruiseTourPackageRepository
                                    .existsByCruise_CruiseIdAndTourPackage_TourPackageIdAndActiveTrue(
                                            cruise.getCruiseId(), pkg.getTourPackageId());
                    if (!assignedToCruise) {
                        throw new BusinessException(
                                "PACKAGE_NOT_AVAILABLE_FOR_CRUISE",
                                "Gói dịch vụ "
                                        + pkg.getPackageName()
                                        + " chưa được mở bán cho chuyến khởi hành này");
                    }
                    validatedPackages.put(pReq.getTourPackageId(), pkg);
                    requireMatchingCurrency(initialCurrency, pkg.getCurrencyCode());
                    totalPackageAmount =
                            totalPackageAmount.add(
                                    pkg.getPrice() != null ? pkg.getPrice() : BigDecimal.ZERO);
                }
            }
        }

        if (request.getCurrency() != null && !request.getCurrency().isBlank()) {
            requireMatchingCurrency(initialCurrency, request.getCurrency());
        }
        if (validatedQuote != null) requireMatchingCurrency(initialCurrency, validatedQuote.getCurrency());

        // 5. Xác định hình thức thanh toán & mức cọc (hỗ trợ quote authoritative hoặc dynamic
        // policy)
        PaymentPlan paymentPlan =
                request.getPaymentPlan() != null ? request.getPaymentPlan() : PaymentPlan.DEPOSIT;
        BigDecimal agreedFareAmount;
        BigDecimal requiredDepositAmount;
        String currency;
        Instant scheduleCreatedAt = Instant.now();
        Instant finalPaymentDueAt;

        if (validatedQuote != null) {
            agreedFareAmount = validatedQuote.getTotalAmount();
            requiredDepositAmount = validatedQuote.getDepositAmount();
            paymentPlan = validatedQuote.getPaymentPlan();
            finalPaymentDueAt = validatedQuote.getFinalPaymentDueAt();
            currency = validatedQuote.getCurrency();

            validatedQuote.setStatus("COMMITTED");
            bookingQuoteRepository.save(validatedQuote);
        } else {
            BigDecimal subtotalAmount = totalCabinBaseAmount.add(totalPackageAmount);
            BigDecimal portFeesAmount =
                    terms.portFee().multiply(
                            BigDecimal.valueOf(request.getPassengers().size()));
            BigDecimal taxesAmount =
                    subtotalAmount.multiply(terms.taxRate()).setScale(currencyScale(initialCurrency, 4), RoundingMode.HALF_UP);
            BigDecimal taxesAndFeesAmount = portFeesAmount.add(taxesAmount);
            agreedFareAmount = subtotalAmount.add(taxesAndFeesAmount);

            if (cruise.getDepartureDatetime()
                    .isBefore(scheduleCreatedAt.plus(Duration.ofDays(terms.cutoffDays())))) {
                paymentPlan =
                        PaymentPlan
                                .FULL; // BE-11: booking vượt hạn cutoff phải áp đúng FULL theo
                                       // policy
            }

            if (paymentPlan == PaymentPlan.FULL) {
                requiredDepositAmount = agreedFareAmount;
            } else {
                requiredDepositAmount =
                        agreedFareAmount.multiply(terms.depositRate()).setScale(currencyScale(initialCurrency, 4), RoundingMode.HALF_UP);
            }

            currency =
                    (request.getCurrency() != null && !request.getCurrency().isBlank())
                            ? request.getCurrency().strip().toUpperCase(Locale.ROOT)
                            : initialCurrency;

            finalPaymentDueAt = cruise.getDepartureDatetime().minus(Duration.ofDays(terms.dueDays()));
            if (finalPaymentDueAt.isBefore(scheduleCreatedAt)) {
                finalPaymentDueAt = scheduleCreatedAt;
            }
        }

        validatePaymentSchedule(
                paymentPlan,
                scheduleCreatedAt,
                finalPaymentDueAt,
                cruise.getDepartureDatetime(),
                terms.depositRate());

        // Tạo đơn Booking
        Booking booking = new Booking();
        booking.setCruise(cruise);
        booking.setBookedByUser(bookedByUser);
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setAgreedFareAmount(agreedFareAmount);
        booking.setCurrency(currency);
        booking.setRequiredDepositAmount(requiredDepositAmount);
        booking.setFinalPaymentDueAt(finalPaymentDueAt);
        booking.setHoldExpiresAt(resolveInitialPaymentDueAt(scheduleCreatedAt));
        booking.setBookingReference(businessCodeGenerator.next("BK"));
        if (validatedQuote != null) {
            booking.setQuote(validatedQuote);
            booking.setPricingPolicyVersion(validatedQuote.getPolicyVersion());
        } else {
            booking.setPricingPolicyVersion(policy.getPolicyVersion());
        }
        if (validatedQuote == null || validatedQuote.getCommercialTermsFingerprint() != null) {
            booking.setCommercialTermsSnapshot(writeQuoteData(EffectiveCommercialTermsService.snapshot(
                    terms, validatedQuote == null ? null : validatedQuote.getQuoteId(), paymentPlan,
                    agreedFareAmount, requiredDepositAmount, finalPaymentDueAt, scheduleCreatedAt)));
        }
        booking = bookingRepository.save(booking);

        // 6. Tạo danh sách hành khách, gán phòng tự chọn, gán gói dịch vụ
        List<BookingPassenger> createdBookingPassengers = new ArrayList<>();
        BookingPassenger representative = null;

        for (int i = 0; i < request.getPassengers().size(); i++) {
            PassengerBookingItemRequest pReq = request.getPassengers().get(i);
            Cabin cabin = validatedCabins.get(pReq.getCabinId());

            // Lưu hồ sơ Passenger (nếu là hành khách đại diện đầu tiên và có bookedByUser thì liên
            // kết user)
            Passenger passenger;
            if (representative == null && bookedByUser != null && !Boolean.TRUE.equals(request.getBookForOthers())) {
                passenger =
                        passengerRepository
                                .findByUser_UserId(bookedByUser.getUserId())
                                .orElseGet(
                                        () -> {
                                            Passenger p = new Passenger();
                                            p.setUser(bookedByUser);
                                            return p;
                                        });
            } else {
                passenger = new Passenger();
            }
            if (passenger.getPassengerId() != null) {
                String documentNumber = pReq.getDocumentNumber();
                if (!Objects.equals(passenger.getFullName(), pReq.getFullName().trim())
                        || (pReq.getDateOfBirth() != null
                                && !Objects.equals(passenger.getDateOfBirth(), pReq.getDateOfBirth()))
                        || (pReq.getDocumentType() != null
                                && !Objects.equals(passenger.getDocumentType(), pReq.getDocumentType()))
                        || (documentNumber != null && !documentNumber.isBlank()
                                && !Objects.equals(passenger.getDocumentNumberProtected(),
                                        documentNumber.trim().toUpperCase(Locale.ROOT)))) {
                    throw new BusinessException(HttpStatus.CONFLICT, "PASSENGER_IDENTITY_MISMATCH",
                            "Existing passenger identity must be verified and updated separately");
                }
            } else {
                passenger.setFullName(pReq.getFullName().trim());
                passenger.setDateOfBirth(pReq.getDateOfBirth());
                passenger.setNationality(
                        pReq.getNationality() != null
                                ? pReq.getNationality().trim().toUpperCase()
                                : null);
                passenger.setDocumentType(pReq.getDocumentType());
                passenger.setDocumentNumberProtected(
                        pReq.getDocumentNumber() != null
                                ? pReq.getDocumentNumber().trim().toUpperCase()
                                : null);
                passenger.setEmail(
                        pReq.getEmail() != null ? pReq.getEmail().trim().toLowerCase() : null);
                passenger.setPhoneNumber(
                        pReq.getPhoneNumber() != null ? pReq.getPhoneNumber().trim() : null);
            }
            passenger = passengerRepository.save(passenger);

            // Lưu BookingPassenger
            BookingPassenger bp = new BookingPassenger();
            bp.setBooking(booking);
            bp.setPassenger(passenger);
            bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
            if (cabinOnly) {
                QuoteLineItem line = matchedQuoteLines.get(i);
                bp.setRequestedCabinCategory(line.getCabinType().name());
                bp.setCabinSelectionMode(line.getCabinSelectionMode());
                bp.setCabinGroupKey(line.getCabinGroupKey());
            } else if (unified) {
                QuoteLineItem line = matchedQuoteLines.get(i);
                var selection = line.getFareSelection();
                bp.setRequestedCabinCategory(selection.cabinType().name());
                bp.setCabinSelectionMode(line.getCabinSelectionMode());
                bp.setCabinGroupKey(line.getCabinGroupKey());
                bp.setFareOfferId(selection.offerId());
                bp.setFareTemplateVersionId(selection.templateVersionId());
                bp.setFarePriceRevisionId(selection.priceRevisionId());
                bp.setFareCabinCategory(selection.cabinType().name());
                bp.setFareSelectionPayload(writeQuoteData(selection));
            } else {
                bp.setRequestedCabinCategory(cabin.getCabinType().name());
            }
            bp = bookingPassengerRepository.save(bp);
            createdBookingPassengers.add(bp);

            if (representative == null) {
                representative = bp;
            }

            if (cabin != null) {
                // Gán phòng tự chọn (CabinAssignment)
                CabinAssignment assignment = new CabinAssignment();
                assignment.setBookingPassenger(bp);
                assignment.setCabin(cabin);
                assignment.setValidFrom(Instant.now());
                assignment.setValidTo(null);
                assignment.setAssignedByUser(bookedByUser);
                assignment.setChangeReason("Khách hàng tự chọn phòng khi đặt tour");
                cabinAssignmentRepository.save(assignment);
            }

            // Gán gói dịch vụ (BookingPassengerPackage) nếu có chọn (legacy hoặc V3 SERVICE_BUNDLE)
            if (pReq.getTourPackageId() != null) {
                TourPackage pkg = validatedPackages.get(pReq.getTourPackageId());
                BookingPassengerPackage bpp = new BookingPassengerPackage();
                bpp.setBookingPassenger(bp);
                bpp.setTourPackage(pkg);
                bpp.setAssignedAt(Instant.now());
                bpp.setAgreedPrice(pkg.getPrice());
                bpp.setCurrency(currency);
                bookingPassengerPackageRepository.save(bpp);
            } else if (cabinOnly && i < matchedQuoteLines.size()
                    && matchedQuoteLines.get(i).getServicePackageId() != null && jdbc != null) {
                bookingPassengerRepository.flush();
                QuoteLineItem qLine = matchedQuoteLines.get(i);
                BigDecimal agreedNet = qLine.getPackagePrice() != null ? qLine.getPackagePrice() : BigDecimal.ZERO;
                BigDecimal gross = qLine.getServicePackageGrossPrice() != null ? qLine.getServicePackageGrossPrice() : agreedNet;
                BigDecimal disc = qLine.getServicePackageDiscountAmount() != null ? qLine.getServicePackageDiscountAmount() : BigDecimal.ZERO;
                jdbc.update("""
                        INSERT INTO "BookingPassengerPackage" (
                            booking_passenger_id, tour_package_id, assigned_at, agreed_price, currency,
                            commercial_revision, gross_price, discount_amount, voucher_code, snapshot_payload
                        ) VALUES (?, ?, now(), ?, ?, ?, ?, ?, ?, CAST(? AS jsonb))
                        """,
                        bp.getBookingPassengerId(), qLine.getServicePackageId(), agreedNet, currency,
                        qLine.getServicePackageRevision(), gross, disc,
                        BookingResourceSelection.normalizeVoucher(qLine.getServicePackageVoucherCode()),
                        writeQuoteData(qLine));
            }
            if (cabinOnly && i < matchedQuoteLines.size()
                    && matchedQuoteLines.get(i).getOptionalInsuranceSelectionId() != null && jdbc != null) {
                bookingPassengerRepository.flush();
                QuoteLineItem qLine = matchedQuoteLines.get(i);
                BigDecimal optPremium = qLine.getOptionalInsuranceAmount() != null
                        ? qLine.getOptionalInsuranceAmount()
                        : resolveOptionalInsurancePremium(cruise.getCruiseId(), qLine.getOptionalInsuranceSelectionId());
                jdbc.update("""
                        INSERT INTO "CruisePassengerCoverage" (
                            selection_id, booking_passenger_id, status, premium_snapshot_vnd, updated_at
                        ) VALUES (?, ?, 'PENDING', ?, now())
                        ON CONFLICT (selection_id, booking_passenger_id) DO UPDATE
                        SET status='PENDING', premium_snapshot_vnd=EXCLUDED.premium_snapshot_vnd, updated_at=now()
                        """,
                        qLine.getOptionalInsuranceSelectionId(), bp.getBookingPassengerId(), optPremium);
            }
        }

        // Cập nhật người đại diện booking
        if (representative != null) {
            booking.setRepresentativeBookingPassengerId(representative.getBookingPassengerId());
            booking = bookingRepository.save(booking);
        }

        // 7. Tạo hợp đồng dự thảo (BookingContract)
        // Lưu ý bảo mật: Hợp đồng chỉ lưu mã tham chiếu đối chiếu, KHÔNG lưu file/nội dung thô vào
        // Database
        BookingContract contract = new BookingContract();
        contract.setBooking(booking);
        contract.setContractReference("CTR-" + booking.getBookingReference());
        contract.setDocumentReference("DOC-REF-SECURE-" + booking.getBookingReference());
        contract.setStatus(BookingContractStatus.Draft);
        bookingContractRepository.save(contract);

        // 8. Khởi tạo các đợt thanh toán (Installments) dựa theo hình thức khách chọn
        createInstallmentsForPlan(
                booking,
                paymentPlan,
                agreedFareAmount,
                requiredDepositAmount,
                finalPaymentDueAt,
                cruise.getDepartureDatetime(),
                scheduleCreatedAt);

        // 9. Tạo thông báo liên lạc mời hành khách tới văn phòng ký hợp đồng bản cứng
        createContractSigningNotification(booking, contract, representative, paymentPlan, cruise);
        bookingRepository.flush();
        bookingEmailService.enqueueBookingCreated(booking);
        notificationService.notifyUser(
                booking.getBookedByUser(),
                "BOOKING_CREATED",
                "Đã tạo đặt chỗ " + booking.getBookingReference(),
                "Hành trình: " + cruise.getCruiseName() + ". Vui lòng hoàn tất thanh toán đúng hạn để giữ cabin.",
                representative != null ? representative.getBookingPassengerId() : null);
        notificationService.notifyRole(
                Role.BOOKING_AGENT,
                "NEW_BOOKING",
                "Đơn đặt chỗ mới " + booking.getBookingReference(),
                "Chuyến " + cruise.getCruiseName() + " vừa có đơn mới (" + request.getPassengers().size() + " hành khách).");

        log.info(
                "Booking created successfully with reference: {}, PaymentPlan: {}",
                booking.getBookingReference(),
                paymentPlan);
        return mapToDetailResponse(booking);
    }

    /** Lấy chi tiết đơn đặt chỗ theo ID. */
    @Transactional(readOnly = true)
    public BookingDetailResponse detail(UUID bookingId, CasmsPrincipal principal) {
        Booking booking = getBooking(bookingId);
        validateAccess(booking, principal);
        return mapToDetailResponse(booking);
    }

    @Transactional(readOnly = true)
    public List<CruisePackageEntitlementService.EntitlementView> entitlements(
            UUID bookingId, CasmsPrincipal principal) {
        validateAccess(getBooking(bookingId), principal);
        return cruisePackageEntitlementService.list(bookingId);
    }

    /** Tra cứu danh sách đơn đặt chỗ (có phân quyền khách hàng xem của mình, agent xem toàn bộ). */
    @Transactional(readOnly = true)
    public Page<BookingSummaryResponse> list(
            UUID cruiseId, BookingStatus status, Pageable pageable, CasmsPrincipal principal) {
        return list(cruiseId, status, null, pageable, principal);
    }

    public Page<BookingSummaryResponse> list(
            UUID cruiseId, BookingStatus status, String reference, Pageable pageable, CasmsPrincipal principal) {
        if (principal == null || principal.getUserId() == null) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication required");
        }
        UUID agentId = BookingAgentCruiseScope.assignee(principal);
        if (agentId != null) {
            return bookingRepository.searchAssignedBookings(cruiseId, status, agentId, reference, pageable)
                    .map(this::mapToSummaryResponse);
        }
        boolean isStaffOrAgent =
                principal != null
                        && (principal.isAdmin()
                                || principal.getAuthorities().stream()
                                        .anyMatch(
                                                a ->
                                                        a.getAuthority().equals("ROLE_ADMIN")
                                                                || a.getAuthority()
                                                                        .equals(
                                                                                "ROLE_BOOKING_AGENT")
                                                                || a.getAuthority()
                                                                        .equals(
                                                                                "ROLE_FINANCE_OFFICER")
                                                                || a.getAuthority()
                                                                        .equals(
                                                                                "ROLE_OPERATIONS_MANAGER")
                                                                || (principal.isStaff()
                                                                        && a.getAuthority()
                                                                                .equals(
                                                                                        "BOOKING_READ"))));

        UUID filterUserId = null;
        if (!isStaffOrAgent && principal != null) {
            filterUserId = principal.getUserId();
        }

        Page<Booking> page =
                bookingRepository.searchBookings(cruiseId, status, filterUserId, reference, pageable);
        return page.map(this::mapToSummaryResponse);
    }

    /** Xác nhận hợp đồng (bản cứng bởi nhân viên hoặc hợp đồng điện tử bởi chủ đơn đặt chỗ). */
    @Transactional
    public BookingDetailResponse acceptContract(
            UUID bookingId, BookingContractAcceptRequest request, CasmsPrincipal principal) {
        if (principal == null || principal.getUserId() == null) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "BOOKING_CONTRACT_FORBIDDEN",
                    "Authentication is required to accept a booking contract");
        }
        Booking booking =
                bookingRepository
                        .findByIdForUpdate(bookingId)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));

        boolean isStaffContractManager =
                principal.getAuthorities().stream()
                        .anyMatch(
                                a ->
                                        a.getAuthority().equals("BOOKING_CONTRACT_MANAGE")
                                                || a.getAuthority().equals("ROLE_ADMIN"));
        boolean isBookingOwner =
                booking.getBookedByUser() != null
                        && Objects.equals(
                                booking.getBookedByUser().getUserId(), principal.getUserId());

        if (!isStaffContractManager && !isBookingOwner) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "BOOKING_CONTRACT_FORBIDDEN",
                    "Accepting contract requires BOOKING_CONTRACT_MANAGE permission or booking"
                        + " ownership");
        }
        if (isStaffContractManager) {
            requireAssignedCruise(booking.getCruise().getCruiseId(), principal);
        }

        if (booking.getBookingStatus() == BookingStatus.Cancelled) {
            throw new BusinessException(
                    "BOOKING_CANCELLED", "Cannot accept contract for a cancelled booking");
        }

        BookingContract contract =
                bookingContractRepository
                        .findByBookingBookingId(bookingId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                "BOOKING_CONTRACT_REQUIRED",
                                                "Booking contract is required"));

        String rawDocRef = request.getDocumentReference();
        String trimmedDocRef = (rawDocRef != null && !rawDocRef.isBlank()) ? rawDocRef.trim() : null;
        final UUID requestedSignerId = request.getAcceptedByBookingPassengerId();

        if (contract.getStatus() == BookingContractStatus.Cancelled) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CONTRACT_CANCELLED",
                    "Hợp đồng đã bị hủy; không thể chấp nhận lại hợp đồng này.");
        }

        if (contract.getStatus() == BookingContractStatus.Accepted) {
            boolean docConflict =
                    trimmedDocRef != null
                            && !Objects.equals(trimmedDocRef, contract.getDocumentReference());
            boolean signerConflict =
                    requestedSignerId != null
                            && !Objects.equals(
                                    requestedSignerId, contract.getAcceptedByBookingPassengerId());
            if (docConflict || signerConflict) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "CONTRACT_ALREADY_ACCEPTED_CONFLICT",
                        "Hợp đồng đã được chấp nhận với hồ sơ khác; không thể ghi đè chứng từ đã ký.");
            }
            return mapToDetailResponse(booking);
        }

        if (BookingPaymentBalanceHelper.isHoldExpired(booking, Instant.now())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "BOOKING_HOLD_EXPIRED",
                    "Thời hạn giữ chỗ đã kết thúc; không thể chấp nhận hợp đồng để xác nhận đặt chỗ này.");
        }

        if (isStaffContractManager && trimmedDocRef == null) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "DOCUMENT_REFERENCE_REQUIRED",
                    "Document reference / physical filing code is required");
        }
        String effectiveDocRef =
                trimmedDocRef != null
                        ? trimmedDocRef
                        : ("E-CONTRACT-" + booking.getBookingReference());

        List<BookingPassenger> passengers =
                bookingPassengerRepository.findByBookingBookingId(bookingId);
        UUID signerId = requestedSignerId;
        if (requestedSignerId != null) {
            boolean belongs =
                    passengers.stream()
                            .anyMatch(bp -> bp.getBookingPassengerId().equals(requestedSignerId));
            if (!belongs) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "PASSENGER_MISMATCH",
                        "The signer must be an active passenger in this booking");
            }
        } else {
            signerId = booking.getRepresentativeBookingPassengerId();
            if (signerId == null && !passengers.isEmpty()) {
                signerId =
                        passengers.stream()
                                .filter(
                                        bp ->
                                                bp.getParticipationStatus()
                                                        == BookingPassengerParticipationStatus.Active)
                                .map(BookingPassenger::getBookingPassengerId)
                                .findFirst()
                                .orElse(null);
            }
        }
        final UUID effectiveSignerId = signerId;
        if (passengers.stream().noneMatch(bp -> Objects.equals(bp.getBookingPassengerId(), effectiveSignerId)
                && bp.getParticipationStatus() == BookingPassengerParticipationStatus.Active)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "PASSENGER_MISMATCH",
                    "The signer must be an active passenger in this booking");
        }
        if (request.getAcceptedAt() != null && request.getAcceptedAt().isAfter(Instant.now())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "CONTRACT_SIGNED_AT_INVALID",
                    "Physical contract signing cannot be in the future");
        }

        contract.setStatus(BookingContractStatus.Accepted);
        contract.setDocumentReference(effectiveDocRef);
        contract.setAcceptedAt(
                request.getAcceptedAt() != null ? request.getAcceptedAt() : Instant.now());
        contract.setAcceptedByBookingPassengerId(signerId);
        bookingContractRepository.save(contract);
        bookingContractRepository.flush();
        if (jdbc != null) {
            jdbc.update("""
                    UPDATE "BookingContract"
                    SET regulation_snapshot = jsonb_build_object(
                        'capturedAt', now(),
                        'cruiseId', ?::text,
                        'documents', COALESCE((
                            SELECT jsonb_agg(jsonb_build_object(
                                'documentVersionId', crd.document_version_id,
                                'displayOrder', crd.display_order
                            ) ORDER BY crd.display_order, crd.document_version_id)
                            FROM "CruiseRegulationDocument" crd
                            WHERE crd.cruise_id = ?
                        ), '[]'::jsonb)
                    )
                    WHERE booking_contract_id = ?
                      AND regulation_snapshot IS NULL
                    """,
                    booking.getCruise().getCruiseId().toString(),
                    booking.getCruise().getCruiseId(),
                    contract.getBookingContractId());
        }

        log.info(
                "Contract {} accepted for booking {} by {} with document ref {}",
                contract.getContractReference(),
                bookingId,
                principal.getUsername(),
                effectiveDocRef);

        // Check if deposit is already paid; if so, auto-confirm booking!
        tryAutoConfirm(booking);

        return mapToDetailResponse(booking);
    }

    /** Xác nhận đơn đặt chỗ (sau khi cọc hoặc thanh toán thành công). */
    @Transactional
    public BookingDetailResponse confirm(UUID bookingId, CasmsPrincipal principal) {
        if (principal == null
                || principal.getUserId() == null
                || principal.getAuthorities().stream()
                        .noneMatch(
                                authority -> authority.getAuthority().equals("BOOKING_CONFIRM"))) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "BOOKING_CONFIRM_FORBIDDEN",
                    "Booking confirmation requires the BOOKING_CONFIRM permission");
        }
        if (BookingAgentCruiseScope.assignee(principal) != null) {
            requireAssignedCruise(getBooking(bookingId).getCruise().getCruiseId(), principal);
        }
        return confirmInternal(bookingId);
    }

    /** Thực hiện logic xác nhận đơn đặt chỗ bên trong hệ thống. */
    @Transactional
    public BookingDetailResponse confirmInternal(UUID bookingId) {
        Booking booking =
                bookingRepository
                        .findByIdForUpdate(bookingId)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));

        if (booking.getBookingStatus() == BookingStatus.Confirmed) {
            return mapToDetailResponse(booking);
        }
        if (booking.getBookingStatus() == BookingStatus.Cancelled) {
            throw new BusinessException("BOOKING_CANCELLED", "Cannot confirm a cancelled booking");
        }

        BookingContract contract =
                bookingContractRepository
                        .findByBookingBookingId(bookingId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                "BOOKING_CONTRACT_REQUIRED",
                                                "Booking contract is required"));
        if (contract.getStatus() != BookingContractStatus.Accepted) {
            throw new BusinessException(
                    "BOOKING_CONTRACT_NOT_ACCEPTED",
                    "Booking contract must be accepted before confirmation");
        }

        UUID capacityCruiseId = booking.getCruise().getCruiseId();
        Cruise capacityLockedCruise =
                cruiseRepository
                        .findByIdForUpdate(capacityCruiseId)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Cruise", capacityCruiseId));
        if (capacityLockedCruise.getStatus() == CruiseStatus.CANCELLED) {
            throw new BusinessException(
                    "CRUISE_CANCELLED", "Cannot confirm booking on a cancelled cruise");
        }
        if (capacityLockedCruise.getStoppedAt() != null) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CRUISE_SALE_STOPPED",
                    "Cannot confirm booking when cruise sale is stopped");
        }
        itineraryRepository
                .findByCruiseCruiseId(capacityCruiseId)
                .ifPresent(
                        itinerary -> {
                            if (itinerary.getStatus() == ItineraryStatus.SUSPENDED) {
                                throw new BusinessException(
                                        HttpStatus.CONFLICT,
                                        "SALE_SUSPENDED",
                                        "Cannot confirm booking when cruise sale is suspended");
                            }
                            if (itinerary.getStatus() != ItineraryStatus.OPEN_FOR_SALE) {
                                throw new BusinessException(
                                        HttpStatus.CONFLICT,
                                        "CRUISE_NOT_OPEN_FOR_SALE",
                                        "Cruise is not currently open for sale");
                            }
                        });
        BigDecimal collectedAmount = BookingPaymentBalanceHelper.verifiedNetPaid(
                booking, paymentRepository.findForBooking(bookingId),
                refundRepository.findForBooking(bookingId));
        if (collectedAmount.compareTo(booking.getRequiredDepositAmount()) < 0) {
            throw new BusinessException(
                    "BOOKING_DEPOSIT_NOT_PAID",
                    "Verified collected payments do not cover the required booking deposit");
        }

        if (capacityLockedCruise.getShip() == null
                || bookingPassengerRepository.countActivePassengersByCruiseId(
                                capacityLockedCruise.getCruiseId())
                        > capacityLockedCruise.getShip().getTotalCapacity()) {
            throw new BusinessException(
                    "BOOKING_CAPACITY_INVALID", "Booking capacity is no longer valid");
        }
        List<BookingPassenger> capacityPassengers =
                bookingPassengerRepository.findByBookingBookingId(bookingId);
        boolean unifiedPurchase = capacityPassengers.stream().anyMatch(p -> p.getFareOfferId() != null)
                || (booking.getQuote() != null && booking.getQuote().getPolicyVersion() != null
                        && booking.getQuote().getPolicyVersion().startsWith("TERMS-"));
        if (BookingPaymentBalanceHelper.isHoldExpired(booking, Instant.now())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "BOOKING_HOLD_EXPIRED",
                    "Giữ chỗ theo báo giá đã hết hạn. Cần đối soát trước khi xác nhận.");
        }
        if (unifiedPurchase) {
            fareHoldInventory.verify(capacityLockedCruise, List.of());
        }
        List<UUID> cabinIds =
                capacityPassengers.stream()
                        .filter(
                                passenger ->
                                        passenger.getParticipationStatus()
                                                == BookingPassengerParticipationStatus.Active)
                        .filter(passenger -> !isCategoryHold(passenger))
                        .map(
                                passenger ->
                                        cabinAssignmentRepository
                                                .findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                                                        passenger.getBookingPassengerId())
                                                .map(
                                                        assignment ->
                                                                assignment.getCabin().getCabinId())
                                                .orElseThrow(
                                                        () ->
                                                                new BusinessException(
                                                                        "BOOKING_CABIN_ASSIGNMENT_MISSING",
                                                                        "An active booking"
                                                                            + " passenger no longer"
                                                                            + " has a cabin"
                                                                            + " assignment")))
                        .distinct()
                        .sorted()
                        .toList();
        Map<UUID, Cabin> capacityLockedCabins = new HashMap<>();
        for (UUID cabinId : cabinIds) {
            capacityLockedCabins.put(
                    cabinId,
                    cabinRepository
                            .findByIdForUpdate(cabinId)
                            .orElseThrow(() -> new ResourceNotFoundException("Cabin", cabinId)));
        }
        Map<UUID, String> confirmedCabinGroups = new HashMap<>();
        Map<UUID, Long> confirmedBookingCabinCounts = new HashMap<>();
        for (BookingPassenger passenger : capacityPassengers) {
            if (passenger.getParticipationStatus() != BookingPassengerParticipationStatus.Active)
                continue;
            if (isCategoryHold(passenger)) continue;
            CabinAssignment assignment =
                    cabinAssignmentRepository
                            .findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                                    passenger.getBookingPassengerId())
                            .orElseThrow(
                                    () ->
                                            new BusinessException(
                                                    "BOOKING_CABIN_ASSIGNMENT_MISSING",
                                                    "An active booking passenger no longer has a"
                                                        + " cabin assignment"));
            Cabin lockedCabin =
                    assignment.getCabin() == null
                            ? null
                            : capacityLockedCabins.get(assignment.getCabin().getCabinId());
            if (lockedCabin == null
                    || cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                                    lockedCabin.getCabinId(), capacityLockedCruise.getCruiseId())
                            > lockedCabin.getCapacity()) {
                throw new BusinessException(
                        "BOOKING_CAPACITY_INVALID", "A cabin no longer has sufficient capacity");
            }
            if (unifiedPurchase) {
                String rawGroup = passenger.getCabinGroupKey() == null ? "" : passenger.getCabinGroupKey().trim();
                String normalizedGroup = rawGroup.isEmpty() ? "CABIN:" + lockedCabin.getCabinId() : rawGroup;
                String previousGroup = confirmedCabinGroups.putIfAbsent(lockedCabin.getCabinId(), normalizedGroup);
                if (previousGroup != null && !previousGroup.equals(normalizedGroup)) {
                    throw quoteSelectionMismatch();
                }
                confirmedBookingCabinCounts.merge(lockedCabin.getCabinId(), 1L, Long::sum);
            }
            if (passenger.getFareOfferId() != null)
                verifyFareCabin(capacityLockedCruise, lockedCabin, cruisePackagePurchaseSnapshotService.intent(passenger));
        }
        if (unifiedPurchase) {
            for (Map.Entry<UUID, Long> entry : confirmedBookingCabinCounts.entrySet()) {
                long totalActiveInCabin = cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                        entry.getKey(), capacityLockedCruise.getCruiseId());
                if (totalActiveInCabin != entry.getValue()) {
                    throw new BusinessException(
                            "BOOKING_CAPACITY_INVALID",
                            "A physical cabin cannot be shared across independent cruise-package bookings");
                }
            }
        }

        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setConfirmedAt(Instant.now());
        booking.setHoldExpiresAt(null);
        booking = bookingRepository.save(booking);
        bookingRepository.flush();

        if (unifiedPurchase && (capacityPassengers.stream().anyMatch(p -> p.getFareOfferId()!=null)
                || !isCommittedCabinOnly(booking))) {
            cruisePackagePurchaseSnapshotService.captureConfirmed(booking.getBookingId());
        } else if (serviceBundleService != null && isCommittedCabinOnly(booking)) {
            serviceBundleService.captureConfirmedBundles(booking.getBookingId(), booking.getConfirmedAt());
        }
        if (jdbc != null) {
            jdbc.update("""
                    UPDATE "CruisePassengerCoverage" c
                    SET status='CONFIRMED',
                        certificate_reference=COALESCE(NULLIF(btrim(c.certificate_reference), ''), 'CERT-' || left(c.booking_passenger_id::text, 8)),
                        updated_at=now()
                    FROM "BookingPassenger" bp
                    WHERE c.booking_passenger_id=bp.booking_passenger_id
                      AND bp.booking_id=? AND c.status='PENDING'
                    """, booking.getBookingId());
        }

        log.info("Confirmed booking reference: {}", booking.getBookingReference());
        bookingEmailService.enqueueConfirmation(booking, verifiedNetPaid(booking));
        notificationService.notifyUser(
                booking.getBookedByUser(),
                "BOOKING_CONFIRMED",
                "Đặt chỗ " + booking.getBookingReference() + " đã được xác nhận",
                "Thanh toán và hợp đồng cho chuyến " + booking.getCruise().getCruiseName() + " đã được ghi nhận.",
                null);
        notificationService.notifyRole(
                Role.FINANCE_OFFICER,
                "PAYMENT_CONFIRMED",
                "Đã xác nhận thanh toán đơn " + booking.getBookingReference(),
                "Đơn đặt chỗ trên chuyến " + booking.getCruise().getCruiseName() + " đã chuyển sang Đã xác nhận.");
        return mapToDetailResponse(booking);
    }

    /** Tự động xác nhận đơn nếu hợp đồng đã chấp thuận và số tiền cọc đã thu đủ (chưa quá hạn giữ chỗ). */
    public boolean tryAutoConfirm(Booking booking) {
        if (booking.getBookingStatus() != BookingStatus.Draft) {
            return false;
        }
        // RG-11 (CASMS-E2E-001): Never auto-confirm a Draft booking whose hold has already expired
        if (BookingPaymentBalanceHelper.isHoldExpired(booking, Instant.now())) {
            log.warn(
                    "Skipping auto-confirm for booking {} because hold expired at {}",
                    booking.getBookingReference(),
                    booking.getHoldExpiresAt());
            return false;
        }
        BookingContract contract =
                bookingContractRepository
                        .findByBookingBookingId(booking.getBookingId())
                        .orElse(null);
        if (contract == null || contract.getStatus() != BookingContractStatus.Accepted) {
            return false;
        }
        BigDecimal collectedAmount =
                BookingPaymentBalanceHelper.verifiedNetPaid(
                        booking,
                        paymentRepository.findForBooking(booking.getBookingId()),
                        refundRepository.findForBooking(booking.getBookingId()));

        BigDecimal requiredDeposit =
                booking.getRequiredDepositAmount() != null
                        ? booking.getRequiredDepositAmount()
                        : booking.getAgreedFareAmount();
        if (requiredDeposit != null && collectedAmount.compareTo(requiredDeposit) >= 0) {
            // Do not swallow a failure after changing booking state or writing the outbox.
            // The caller must roll back and retry/reconcile the entire transaction.
            confirmInternal(booking.getBookingId());
            return true;
        }
        return false;
    }

    private boolean isCategoryHold(BookingPassenger passenger) {
        return passenger.getFareOfferId() != null && passenger.getCabinSelectionMode() == CabinSelectionMode.CATEGORY_HOLD;
    }

    /** Hủy đơn đặt chỗ. */
    @Transactional
    public BookingDetailResponse cancel(
            UUID bookingId, BookingCancelRequest request, CasmsPrincipal principal) {
        Booking booking =
                bookingRepository
                        .findByIdForUpdate(bookingId)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
        validateAccess(booking, principal);

        if (booking.getBookingStatus() == BookingStatus.Cancelled) {
            return mapToDetailResponse(booking);
        }

        // RG-05 (CASMS-BOOKING-001): Block direct cancel on Confirmed bookings once cruise is
        // IN_PROGRESS/COMPLETED or any passenger has already reached BoardingReady/boarded.
        if (booking.getBookingStatus() == BookingStatus.Confirmed) {
            Cruise cruise = booking.getCruise();
            if (cruise != null && cruise.getStatus() == CruiseStatus.IN_PROGRESS) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "BOOKING_CANCEL_CRUISE_IN_PROGRESS",
                        "Chuyến đi đang khởi hành, không thể hủy đặt chỗ theo luồng thông thường."
                            + " Vui lòng xử lý qua luồng sự cố vận hành.");
            }
            if (cruise != null && cruise.getStatus() == CruiseStatus.COMPLETED) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "BOOKING_CANCEL_CRUISE_COMPLETED",
                        "Chuyến đi đã hoàn thành, không thể hủy đặt chỗ. Vui lòng xử lý qua"
                            + " khiếu nại/bồi hoàn.");
            }
            if (cruiseCheckinRepository != null
                    && cruiseCheckinRepository.existsBoardedByBookingId(bookingId)) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "BOOKING_CANCEL_PASSENGER_BOARDED",
                        "Hành khách trong đặt chỗ này đã hoàn tất lên tàu (BoardingReady), không"
                            + " thể hủy trực tiếp.");
            }
        }

        booking.setBookingStatus(BookingStatus.Cancelled);
        booking.setCancelledAt(Instant.now());
        booking.setCancellationReason(request.getReason());
        booking = bookingRepository.save(booking);

        // Hủy trạng thái tham gia của tất cả hành khách
        List<BookingPassenger> passengers =
                bookingPassengerRepository.findByBookingBookingId(bookingId);
        for (BookingPassenger bp : passengers) {
            bp.setParticipationStatus(BookingPassengerParticipationStatus.Cancelled);
            bookingPassengerRepository.save(bp);

            // Đóng hiệu lực gán phòng hiện hành
            cabinAssignmentRepository
                    .findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                            bp.getBookingPassengerId())
                    .ifPresent(
                            ca -> {
                                ca.setValidTo(Instant.now());
                                ca.setChangeReason("Đơn đặt chỗ đã bị hủy: " + request.getReason());
                                cabinAssignmentRepository.save(ca);
                            });
        }

        // Hủy hợp đồng nếu có
        bookingContractRepository
                .findByBookingBookingId(bookingId)
                .ifPresent(
                        c -> {
                            c.setStatus(BookingContractStatus.Cancelled);
                            bookingContractRepository.save(c);
                        });

        // BP-018: Hủy các đợt trả góp chưa hủy và các lệnh VietQR/SePay Pending (giữ nguyên mọi giao dịch đã thu)
        List<Installment> installments =
                installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(bookingId);
        if (installments != null) {
            for (Installment inst : installments) {
                if (inst.getStatus() != InstallmentStatus.Cancelled) {
                    inst.setStatus(InstallmentStatus.Cancelled);
                    installmentRepository.save(inst);
                }
            }
        }
        List<Payment> bookingPayments = paymentRepository.findForBooking(bookingId);
        if (bookingPayments != null) {
            for (Payment p : bookingPayments) {
                if (p != null
                        && p.getStatus() == PaymentStatus.Pending
                        && p.getPaymentMethod() == com.casms.payment.enums.PaymentMethod.Sepay
                        && p.getOnboardAccount() == null) {
                    p.setStatus(PaymentStatus.Cancelled);
                    p.setFailureReason("BOOKING_CANCELLED");
                    paymentRepository.save(p);
                }
            }
        }

        log.info(
                "Cancelled booking reference: {} with reason: {}",
                booking.getBookingReference(),
                request.getReason());
        return mapToDetailResponse(booking);
    }

    /** Đổi phòng cho hành khách đã đặt. */
    @Transactional
    public BookingDetailResponse changeCabin(CabinChangeRequest request, CasmsPrincipal principal) {
        BookingPassenger passengerSnapshot =
                bookingPassengerRepository
                        .findById(request.getBookingPassengerId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "BookingPassenger",
                                                request.getBookingPassengerId()));

        UUID bookingId = passengerSnapshot.getBooking().getBookingId();
        Booking booking =
                bookingRepository
                        .findByIdForUpdate(bookingId)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
        BookingPassenger bp =
                bookingPassengerRepository
                        .lockById(request.getBookingPassengerId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "BookingPassenger",
                                                request.getBookingPassengerId()));
        validateAccess(booking, principal);

        if (booking.getBookingStatus() == BookingStatus.Cancelled) {
            throw new BusinessException(
                    "BOOKING_CANCELLED", "Cannot change cabin for a cancelled booking");
        }
        if (bp.getFareOfferId() != null)
            throw new BusinessException(HttpStatus.CONFLICT, "FARE_CABIN_CHANGE_NOT_SUPPORTED",
                    "Đổi cabin của gói du thuyền cần kiểm tra lại nhóm và mapping đã mua.");

        Cruise cruise =
                cruiseRepository
                        .findByIdForUpdate(booking.getCruise().getCruiseId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Cruise", booking.getCruise().getCruiseId()));
        if (isCommittedCabinOnly(booking))
            return changeCabinOnlyGroup(booking, bp, cruise, request, principal);
        Cabin newCabin =
                cabinRepository
                        .findByIdForUpdate(request.getNewCabinId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Cabin", request.getNewCabinId()));

        if (!newCabin.getShip().getShipId().equals(cruise.getShip().getShipId())) {
            throw new BusinessException(
                    "CABIN_SHIP_MISMATCH", "New cabin does not belong to the cruise's ship");
        }
        if (newCabin.getStatus() != CabinStatus.AVAILABLE) {
            throw new BusinessException("CABIN_NOT_AVAILABLE", "New cabin is not AVAILABLE");
        }

        long currentOccupied =
                cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                        newCabin.getCabinId(), cruise.getCruiseId());
        if (currentOccupied >= newCabin.getCapacity()
                || (currentOccupied>0 && mainflow.usesUnifiedPackages(cruise.getCruiseId()))) {
            throw new BusinessException("CABIN_FULL", "New cabin is already at full capacity");
        }

        // Kết thúc gán phòng cũ
        cabinAssignmentRepository
                .findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                        bp.getBookingPassengerId())
                .ifPresent(
                        oldAssignment -> {
                            oldAssignment.setValidTo(Instant.now());
                            oldAssignment.setChangeReason(
                                    request.getChangeReason() != null
                                            ? request.getChangeReason()
                                            : "Chuyển sang phòng " + newCabin.getCabinNumber());
                            cabinAssignmentRepository.save(oldAssignment);
                        });

        // Tạo bản ghi gán phòng mới
        User currentUser = getUser(principal.getUserId());
        CabinAssignment newAssignment = new CabinAssignment();
        newAssignment.setBookingPassenger(bp);
        newAssignment.setCabin(newCabin);
        newAssignment.setValidFrom(Instant.now());
        newAssignment.setValidTo(null);
        newAssignment.setAssignedByUser(currentUser);
        newAssignment.setChangeReason(
                request.getChangeReason() != null
                        ? request.getChangeReason()
                        : "Đổi phòng theo yêu cầu");
        cabinAssignmentRepository.save(newAssignment);

        bp.setRequestedCabinCategory(newCabin.getCabinType().name());
        bookingPassengerRepository.save(bp);
        if (mainflow.usesUnifiedPackages(cruise.getCruiseId())) {
            cabinAssignmentRepository.flush();
            fareHoldInventory.verify(cruise, List.of());
        }

        log.info(
                "Changed cabin for passenger: {} to cabin: {}",
                bp.getBookingPassengerId(),
                newCabin.getCabinNumber());
        return mapToDetailResponse(booking);
    }

    private BookingDetailResponse changeCabinOnlyGroup(Booking booking, BookingPassenger selected,
            Cruise cruise, CabinChangeRequest request, CasmsPrincipal principal) {
        Instant now = Instant.now();
        if (cruise.getStatus()!=CruiseStatus.PUBLISHED || cruise.getActualDepartureDatetime()!=null
                || cruise.getDepartureDatetime()==null || !now.isBefore(cruise.getDepartureDatetime())
                || BookingPaymentBalanceHelper.isHoldExpired(booking, now)) {
            throw new BusinessException(HttpStatus.CONFLICT, "CABIN_GROUP_MOVE_CLOSED",
                    "Chỉ chuyển phòng trước khởi hành khi giữ chỗ còn hiệu lực.");
        }
        String groupKey = selected.getCabinGroupKey();
        if (groupKey==null || selected.getParticipationStatus()!=BookingPassengerParticipationStatus.Active)
            throw cabinGroupMoveInvalid();
        var members = bookingPassengerRepository.findByBookingBookingId(booking.getBookingId()).stream()
                .filter(member -> member.getParticipationStatus()==BookingPassengerParticipationStatus.Active
                        && groupKey.equals(member.getCabinGroupKey()))
                .toList();
        if (members.isEmpty() || members.size()>2) throw cabinGroupMoveInvalid();
        var assignments = members.stream().map(member -> cabinAssignmentRepository
                .findByBookingPassengerBookingPassengerIdAndValidToIsNull(member.getBookingPassengerId())
                .orElseThrow(this::cabinGroupMoveInvalid)).toList();
        UUID sourceId = assignments.getFirst().getCabin().getCabinId();
        if (assignments.stream().anyMatch(assignment -> !sourceId.equals(assignment.getCabin().getCabinId())))
            throw cabinGroupMoveInvalid();
        UUID destinationId = request.getNewCabinId();
        if (sourceId.equals(destinationId)) return mapToDetailResponse(booking);
        if (members.size()>1 && !Boolean.TRUE.equals(request.getAssignWholeGroup())) {
            throw new BusinessException(HttpStatus.CONFLICT, "CABIN_GROUP_MOVE_CONFIRMATION_REQUIRED",
                    "Xác nhận chuyển cả nhóm đang ở chung phòng.");
        }
        if (cruiseCheckinRepository.existsBoardedOrDisembarkedByPassengerIds(
                members.stream().map(BookingPassenger::getBookingPassengerId).toList())) {
            throw new BusinessException(HttpStatus.CONFLICT, "CABIN_GROUP_ALREADY_BOARDED",
                    "Không chuyển phòng khi nhóm đã qua bước lên hoặc rời tàu.");
        }
        var pinnedType = readQuoteLines(booking.getQuote()).stream()
                .filter(line -> groupKey.equals(line.getCabinGroupKey()))
                .map(QuoteLineItem::getCabinType).filter(Objects::nonNull).findFirst()
                .orElseThrow(this::cabinGroupMoveInvalid);
        Map<UUID, Cabin> locked = new HashMap<>();
        for (UUID id : List.of(sourceId,destinationId).stream().sorted().toList()) {
            locked.put(id, cabinRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Cabin", id)));
        }
        Cabin destination = locked.get(destinationId);
        if (destination.getShip()==null || cruise.getShip()==null
                || !cruise.getShip().getShipId().equals(destination.getShip().getShipId())
                || destination.getStatus()!=CabinStatus.AVAILABLE || destination.getCabinType()!=pinnedType
                || destination.getCapacity()==null || destination.getCapacity()<members.size()
                || destination.getCapacity()>20
                || cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(destinationId,cruise.getCruiseId())>0) {
            throw new BusinessException(HttpStatus.CONFLICT, "CABIN_ROOM_UNAVAILABLE",
                    "Chọn cabin còn trống cùng hạng đã mua và đủ sức chứa.");
        }
        String reason = Objects.requireNonNullElse(request.getChangeReason(), "Chuyển cả nhóm sang phòng khác");
        User actor = getUser(principal.getUserId());
        for (CabinAssignment assignment : assignments) {
            assignment.setValidTo(now);
            assignment.setChangeReason(reason);
        }
        cabinAssignmentRepository.flush();
        for (BookingPassenger member : members) {
            CabinAssignment assignment = new CabinAssignment();
            assignment.setBookingPassenger(member);
            assignment.setCabin(destination);
            assignment.setValidFrom(now);
            assignment.setAssignedByUser(actor);
            assignment.setChangeReason(reason);
            cabinAssignmentRepository.save(assignment);
        }
        cabinAssignmentRepository.flush();
        fareHoldInventory.verify(cruise, List.of());
        return mapToDetailResponse(booking);
    }

    private BusinessException cabinGroupMoveInvalid() {
        return new BusinessException(HttpStatus.CONFLICT, "CABIN_GROUP_ASSIGNMENT_INVALID",
                "Nhóm cabin không còn được phân cùng một phòng hợp lệ.");
    }

    // ==========================================
    // Helper Methods & Mappings
    // ==========================================

    private BookingDetailResponse mapToDetailResponse(Booking booking) {
        BookingDetailResponse res = new BookingDetailResponse();
        res.setBookingId(booking.getBookingId());
        res.setRepresentativeBookingPassengerId(booking.getRepresentativeBookingPassengerId());
        res.setBookingReference(booking.getBookingReference());
        res.setBookingStatus(booking.getBookingStatus());

        Cruise cruise = booking.getCruise();
        res.setCruiseId(cruise.getCruiseId());
        res.setCruiseCode(cruise.getCruiseCode());
        res.setCruiseName(cruise.getCruiseName());
        res.setShipName(cruise.getShip() != null ? cruise.getShip().getShipName() : null);
        res.setDepartureDatetime(cruise.getDepartureDatetime());
        res.setReturnDatetime(cruise.getReturnDatetime());
        String scope = cruise.getPlannedScope() != null ? cruise.getPlannedScope() : "DOMESTIC";
        boolean isInter = "INTERNATIONAL".equalsIgnoreCase(scope);
        res.setPlannedScope(scope);
        res.setIsInternational(isInter);

        res.setAgreedFareAmount(booking.getAgreedFareAmount());
        res.setCurrency(booking.getCurrency());
        res.setRequiredDepositAmount(booking.getRequiredDepositAmount());
        res.setFinalPaymentDueAt(booking.getFinalPaymentDueAt());
        res.setHoldExpiresAt(booking.getHoldExpiresAt());
        List<Payment> bookingPayments = paymentRepository.findForBookingReadOnly(booking.getBookingId());
        List<Refund> bookingRefunds = refundRepository.findForBooking(booking.getBookingId());
        BookingPaymentBalanceHelper.FinancialSummary fin =
                BookingPaymentBalanceHelper.summarize(booking, bookingPayments, bookingRefunds, Instant.now());
        BigDecimal netPaid = fin.verifiedNetPaid();
        res.setGrossCollectedAmount(fin.verifiedGrossPaid());
        res.setCompletedRefundAmount(fin.completedRefunds());
        res.setTotalPaidAmount(netPaid);
        res.setOutstandingBalance(fin.outstandingBalance());
        res.setCollectibleOutstanding(fin.collectibleOutstanding());
        res.setFullyPaid(fin.fullyPaid());

        res.setBookedByUserId(booking.getBookedByUser().getUserId());
        res.setBookedByUsername(booking.getBookedByUser().getUsername());
        res.setCreatedAt(booking.getCreatedAt());
        res.setConfirmedAt(booking.getConfirmedAt());
        res.setCancelledAt(booking.getCancelledAt());
        res.setCancellationReason(booking.getCancellationReason());

        bookingContractRepository
                .findByBookingBookingId(booking.getBookingId())
                .ifPresent(
                        c -> {
                            res.setContractReference(c.getContractReference());
                            res.setContractStatus(c.getStatus());
                            res.setContractDocumentReference(c.getDocumentReference());
                            res.setContractAcceptedAt(c.getAcceptedAt());
                        });

        List<BookingPassenger> bookingPassengers =
                bookingPassengerRepository.findByBookingBookingId(booking.getBookingId());
        List<BookingPassengerPackage> packages =
                bookingPassengerPackageRepository.findByBookingPassengerBookingBookingId(
                        booking.getBookingId());
        Map<UUID, BookingPassengerPackage> packageMap =
                packages.stream()
                        .collect(
                                Collectors.toMap(
                                        BookingPassengerPackage::getBookingPassengerId,
                                        p -> p,
                                        (p1, p2) -> p1));

        List<BookingPassengerResponse> passengerResponses = new ArrayList<>();
        for (BookingPassenger bp : bookingPassengers) {
            BookingPassengerResponse pRes = new BookingPassengerResponse();
            pRes.setBookingPassengerId(bp.getBookingPassengerId());

            Passenger p = bp.getPassenger();
            if (p != null) {
                pRes.setPassengerId(p.getPassengerId());
                pRes.setFullName(p.getFullName());
                pRes.setDateOfBirth(p.getDateOfBirth());
                pRes.setNationality(p.getNationality());
                pRes.setDocumentType(p.getDocumentType());
                pRes.setDocumentNumber(p.getDocumentNumberProtected());
                pRes.setEmail(p.getEmail());
                pRes.setPhoneNumber(p.getPhoneNumber());
                UUID currentUserId = null;
                var auth =
                        SecurityContextHolder.getContext()
                                .getAuthentication();
                if (auth != null && auth.getPrincipal() instanceof CasmsPrincipal principal) {
                    currentUserId = principal.getUserId();
                }
                boolean owned =
                        (p.getUser() != null
                                        && currentUserId != null
                                        && p.getUser().getUserId().equals(currentUserId))
                                || (p.getUser() != null
                                        && currentUserId == null
                                        && booking.getBookedByUser() != null
                                        && p.getUser()
                                                .getUserId()
                                                .equals(booking.getBookedByUser().getUserId()));
                pRes.setOwnedByCurrentUser(owned);
            } else {
                pRes.setOwnedByCurrentUser(false);
            }

            pRes.setParticipationStatus(bp.getParticipationStatus());
            pRes.setRequestedCabinCategory(bp.getRequestedCabinCategory());
            if (bp.getFareOfferId() != null) {
                pRes.setCabinSelectionMode(bp.getCabinSelectionMode());
                pRes.setCabinGroupKey(bp.getCabinGroupKey());
                pRes.setFarePackageOfferId(bp.getFareOfferId());
                pRes.setFareCabinCategory(bp.getFareCabinCategory());
                pRes.setSelectedFare(cruisePackagePurchaseSnapshotService.intent(bp));
                pRes.setCanSelectFareCabin(false);
                if (booking.getBookingStatus() == BookingStatus.Confirmed)
                    pRes.setPurchasedFare(cruisePackagePurchaseSnapshotService.purchased(bp.getBookingPassengerId()));
            }

            // Thông tin phòng gán hiện hành
            cabinAssignmentRepository
                    .findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                            bp.getBookingPassengerId())
                    .ifPresent(
                            ca -> {
                                Cabin c = ca.getCabin();
                                pRes.setCabinId(c.getCabinId());
                                pRes.setCabinNumber(c.getCabinNumber());
                                pRes.setCabinType(c.getCabinType());
                                if (c.getDeck() != null) {
                                    pRes.setDeckNumber(c.getDeck().getDeckNumber());
                                }
                            });

            // Thông tin gói dịch vụ
            BookingPassengerPackage bpp = packageMap.get(bp.getBookingPassengerId());
            if (bpp != null && bpp.getTourPackage() != null) {
                TourPackage tp = bpp.getTourPackage();
                pRes.setTourPackageId(tp.getTourPackageId());
                pRes.setTourPackageName(tp.getPackageName());
                pRes.setTourPackageType(tp.getPackageType());
                pRes.setAgreedPackagePrice(bpp.getAgreedPrice());
            }

            passengerResponses.add(pRes);
        }
        res.setPassengers(passengerResponses);

        // Lộ trình các đợt thanh toán (Installments) — authoritative waterfall from BookingPaymentBalanceHelper
        List<Installment> installments =
                installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(
                        booking.getBookingId());
        Map<UUID, BigDecimal> allocatedMap =
                BookingPaymentBalanceHelper.allocateWaterfall(netPaid, installments);
        boolean bookingCancelled = booking.getBookingStatus() == BookingStatus.Cancelled;
        List<InstallmentResponse> installmentResponses = new ArrayList<>();
        for (Installment inst : installments) {
            InstallmentResponse iRes = new InstallmentResponse();
            iRes.setInstallmentId(inst.getInstallmentId());
            iRes.setSequenceNo(inst.getSequenceNo());
            iRes.setInstallmentType(inst.getInstallmentType());
            iRes.setRequiredAmount(inst.getRequiredAmount());
            iRes.setCurrency(inst.getCurrency());
            iRes.setDueAt(inst.getDueAt());
            iRes.setStatus(inst.getStatus());
            boolean cancelled = bookingCancelled || inst.getStatus() == InstallmentStatus.Cancelled;
            BigDecimal allocated =
                    inst.getStatus() == InstallmentStatus.Cancelled
                            ? BigDecimal.ZERO
                            : allocatedMap.getOrDefault(inst.getInstallmentId(), BigDecimal.ZERO);
            iRes.setPaidAmount(allocated);
            if (cancelled) {
                iRes.setOutstandingAmount(BigDecimal.ZERO);
                iRes.setPaid(false);
            } else {
                BigDecimal rem = inst.getRequiredAmount().subtract(allocated).max(BigDecimal.ZERO);
                iRes.setOutstandingAmount(rem);
                iRes.setPaid(rem.signum() == 0);
            }

            if (installments.size() == 1) {
                iRes.setDescription("Thanh toán toàn bộ tiền vé");
            } else if (installments.size() == 2) {
                iRes.setDescription(
                        inst.getSequenceNo() == 1
                                ? "Đợt 1: Đặt cọc giữ chỗ"
                                : "Đợt 2: Thanh toán phần còn lại");
            } else {
                if (inst.getSequenceNo() == 1)
                    iRes.setDescription("Đợt 1: Đặt cọc giữ chỗ");
                else if (inst.getSequenceNo() == 2)
                    iRes.setDescription("Đợt 2: Thanh toán giữa kỳ");
                else iRes.setDescription("Đợt 3: Thanh toán phần còn lại");
            }
            installmentResponses.add(iRes);
        }
        res.setInstallments(installmentResponses);

        if (installments.size() == 1) {
            res.setPaymentPlan(PaymentPlan.FULL);
        } else if (installments.size() == 2) {
            res.setPaymentPlan(PaymentPlan.DEPOSIT);
        } else if (installments.size() == 3) {
            res.setPaymentPlan(PaymentPlan.STAGES);
        }

        String contractRef =
                res.getContractReference() != null
                        ? res.getContractReference()
                        : "CTR-" + booking.getBookingReference();
        res.setContractSigningInstructions(
                "Bạn có thể chấp nhận hợp đồng điện tử trực tuyến (RG-11) trên trang chi tiết đặt"
                    + " chỗ, hoặc ký hợp đồng bản cứng với mã đối chiếu "
                        + contractRef
                        + " để nhân viên OceVie đối chiếu và xác nhận.");

        return res;
    }

    private static final Duration BOOKING_HOLD_DURATION = Duration.ofMinutes(30);

    private Instant resolveInitialPaymentDueAt(Instant createdAt) {
        return createdAt.plus(BOOKING_HOLD_DURATION);
    }

    private void createInstallmentsForPlan(
            Booking booking,
            PaymentPlan plan,
            BigDecimal agreedFare,
            BigDecimal depositAmount,
            Instant finalDue,
            Instant departure,
            Instant scheduleCreatedAt) {
        String currency = booking.getCurrency();
        Instant firstDue =
                booking.getHoldExpiresAt() != null
                        ? booking.getHoldExpiresAt()
                        : resolveInitialPaymentDueAt(scheduleCreatedAt);

        switch (plan) {
            case FULL -> {
                Installment inst = new Installment();
                inst.setBooking(booking);
                inst.setSequenceNo(1);
                inst.setInstallmentType(InstallmentType.FinalFare);
                inst.setRequiredAmount(agreedFare);
                inst.setCurrency(currency);
                inst.setDueAt(firstDue);
                inst.setStatus(InstallmentStatus.Scheduled);
                installmentRepository.save(inst);
            }
            case DEPOSIT -> {
                // Đợt 1: Cọc giữ chỗ (hạn thanh toán đồng bộ với holdExpiresAt theo BK-DEC-01)
                Installment inst1 = new Installment();
                inst1.setBooking(booking);
                inst1.setSequenceNo(1);
                inst1.setInstallmentType(InstallmentType.Deposit);
                inst1.setRequiredAmount(depositAmount);
                inst1.setCurrency(currency);
                inst1.setDueAt(firstDue);
                inst1.setStatus(InstallmentStatus.Scheduled);
                installmentRepository.save(inst1);

                // Đợt 2: Phần còn lại theo điều khoản thương mại đã duyệt
                Installment inst2 = new Installment();
                inst2.setBooking(booking);
                inst2.setSequenceNo(2);
                inst2.setInstallmentType(InstallmentType.FinalFare);
                inst2.setRequiredAmount(agreedFare.subtract(depositAmount));
                inst2.setCurrency(currency);
                inst2.setDueAt(finalDue);
                inst2.setStatus(InstallmentStatus.Scheduled);
                installmentRepository.save(inst2);
            }
            case STAGES -> {
                BigDecimal s1 =
                        agreedFare
                                .multiply(BigDecimal.valueOf(0.30))
                                .setScale(currencyScale(currency, 4), RoundingMode.HALF_UP);
                BigDecimal s2 =
                        agreedFare
                                .multiply(BigDecimal.valueOf(0.40))
                                .setScale(currencyScale(currency, 4), RoundingMode.HALF_UP);
                BigDecimal s3 = agreedFare.subtract(s1).subtract(s2);

                // Đợt 1: Cọc giữ chỗ (hạn thanh toán đồng bộ với holdExpiresAt theo BK-DEC-01)
                Installment inst1 = new Installment();
                inst1.setBooking(booking);
                inst1.setSequenceNo(1);
                inst1.setInstallmentType(InstallmentType.Deposit);
                inst1.setRequiredAmount(s1);
                inst1.setCurrency(currency);
                inst1.setDueAt(firstDue);
                inst1.setStatus(InstallmentStatus.Scheduled);
                installmentRepository.save(inst1);

                // Đợt 2: 40% giữa kỳ
                Instant s2Due = resolveSecondStageDue(scheduleCreatedAt, departure);
                Installment inst2 = new Installment();
                inst2.setBooking(booking);
                inst2.setSequenceNo(2);
                inst2.setInstallmentType(InstallmentType.Deposit);
                inst2.setRequiredAmount(s2);
                inst2.setCurrency(currency);
                inst2.setDueAt(s2Due);
                inst2.setStatus(InstallmentStatus.Scheduled);
                installmentRepository.save(inst2);

                // Đợt 3: 30% còn lại
                Installment inst3 = new Installment();
                inst3.setBooking(booking);
                inst3.setSequenceNo(3);
                inst3.setInstallmentType(InstallmentType.FinalFare);
                inst3.setRequiredAmount(s3);
                inst3.setCurrency(currency);
                inst3.setDueAt(finalDue);
                inst3.setStatus(InstallmentStatus.Scheduled);
                installmentRepository.save(inst3);
            }
        }
    }

    private static final BigDecimal STAGES_FIRST_RATE = new BigDecimal("0.30");

    static boolean isStagesPolicyCompatible(BigDecimal depositRate) {
        return depositRate != null && depositRate.compareTo(STAGES_FIRST_RATE) == 0;
    }

    void validatePaymentSchedule(
            PaymentPlan plan, Instant createdAt, Instant finalDue, Instant departure) {
        validatePaymentSchedule(plan, createdAt, finalDue, departure, STAGES_FIRST_RATE);
    }

    void validatePaymentSchedule(
            PaymentPlan plan,
            Instant createdAt,
            Instant finalDue,
            Instant departure,
            BigDecimal depositRate) {
        Instant firstDue = resolveInitialPaymentDueAt(createdAt);
        if (!firstDue.isBefore(departure)) {
            throw new BusinessException(
                    "PAYMENT_SCHEDULE_UNAVAILABLE",
                    "The selected payment plan cannot be completed before cruise departure");
        }
        if (plan == PaymentPlan.FULL) {
            return;
        }
        if (firstDue.isAfter(finalDue)) {
            throw new BusinessException(
                    "PAYMENT_SCHEDULE_UNAVAILABLE",
                    "The final installment would be due before the initial installment");
        }
        if (plan == PaymentPlan.STAGES) {
            if (!isStagesPolicyCompatible(depositRate)) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "PAYMENT_SCHEDULE_UNAVAILABLE",
                        "Phương án thanh toán theo đợt (30/40/30) không khả dụng do không tương thích với tỷ lệ đặt cọc của chuyến khởi hành.");
            }
            Instant secondDue = resolveSecondStageDue(createdAt, departure);
            if (secondDue.isAfter(finalDue) || !secondDue.isBefore(departure)) {
                throw new BusinessException(
                        "PAYMENT_SCHEDULE_UNAVAILABLE",
                        "The staged payment deadlines are not in chronological order for this"
                            + " departure date");
            }
        }
    }

    private Instant resolveSecondStageDue(Instant createdAt, Instant departure) {
        Instant secondDue = departure.minus(Duration.ofDays(30));
        if (secondDue.isBefore(createdAt.plus(Duration.ofDays(3)))) {
            secondDue = createdAt.plus(Duration.ofDays(7));
        }
        return secondDue;
    }

    void validateQuotePaymentSchedule(PaymentPlan plan, Instant issuedAt, Instant finalDue,
            Instant departure, int cutoffDays) {
        validateQuotePaymentSchedule(plan, issuedAt, finalDue, departure, cutoffDays, STAGES_FIRST_RATE);
    }

    void validateQuotePaymentSchedule(PaymentPlan plan, Instant issuedAt, Instant finalDue,
            Instant departure, int cutoffDays, BigDecimal depositRate) {
        try {
            validatePaymentSchedule(plan, issuedAt, finalDue, departure, depositRate);
        } catch (BusinessException unavailable) {
            throw new BusinessException(unavailable.getStatus(), unavailable.getCode(),
                    unavailable.getMessage(), Map.of("eligiblePaymentPlans",
                            resolveEligiblePaymentPlans(issuedAt, finalDue, departure, cutoffDays, depositRate)));
        }
    }

    private List<BookingQuoteResponse.QuoteInstallmentPreview> buildQuoteInstallmentPreviews(
            PaymentPlan plan,
            BigDecimal totalAmount,
            BigDecimal depositAmount,
            String currency,
            Instant scheduleCreatedAt,
            Instant finalDue,
            Instant departure) {
        if (plan == null || totalAmount == null || scheduleCreatedAt == null) {
            return List.of();
        }
        Instant firstDue = resolveInitialPaymentDueAt(scheduleCreatedAt);
        return switch (plan) {
            case FULL ->
                    List.of(
                            BookingQuoteResponse.QuoteInstallmentPreview.builder()
                                    .sequenceNo(1)
                                    .installmentType(InstallmentType.FinalFare.name())
                                    .label("Thanh toán toàn bộ")
                                    .percentage(100)
                                    .amount(totalAmount)
                                    .dueAt(firstDue)
                                    .build());
            case DEPOSIT -> {
                BigDecimal dep = depositAmount != null ? depositAmount : totalAmount;
                BigDecimal rem = totalAmount.subtract(dep).max(BigDecimal.ZERO);
                int depPct =
                        totalAmount.signum() > 0
                                ? dep.multiply(BigDecimal.valueOf(100))
                                        .divide(totalAmount, 0, RoundingMode.HALF_UP)
                                        .intValue()
                                : 0;
                yield List.of(
                        BookingQuoteResponse.QuoteInstallmentPreview.builder()
                                .sequenceNo(1)
                                .installmentType(InstallmentType.Deposit.name())
                                .label("Đặt cọc giữ chỗ")
                                .percentage(depPct)
                                .amount(dep)
                                .dueAt(firstDue)
                                .build(),
                        BookingQuoteResponse.QuoteInstallmentPreview.builder()
                                .sequenceNo(2)
                                .installmentType(InstallmentType.FinalFare.name())
                                .label("Thanh toán phần còn lại")
                                .percentage(Math.max(0, 100 - depPct))
                                .amount(rem)
                                .dueAt(finalDue)
                                .build());
            }
            case STAGES -> {
                BigDecimal s1 =
                        totalAmount
                                .multiply(BigDecimal.valueOf(0.30))
                                .setScale(currencyScale(currency, 4), RoundingMode.HALF_UP);
                BigDecimal s2 =
                        totalAmount
                                .multiply(BigDecimal.valueOf(0.40))
                                .setScale(currencyScale(currency, 4), RoundingMode.HALF_UP);
                BigDecimal s3 = totalAmount.subtract(s1).subtract(s2);
                Instant s2Due =
                        departure != null
                                ? resolveSecondStageDue(scheduleCreatedAt, departure)
                                : finalDue;
                yield List.of(
                        BookingQuoteResponse.QuoteInstallmentPreview.builder()
                                .sequenceNo(1)
                                .installmentType(InstallmentType.Deposit.name())
                                .label("Đợt 1 · Đặt cọc giữ chỗ")
                                .percentage(30)
                                .amount(s1)
                                .dueAt(firstDue)
                                .build(),
                        BookingQuoteResponse.QuoteInstallmentPreview.builder()
                                .sequenceNo(2)
                                .installmentType(InstallmentType.Deposit.name())
                                .label("Đợt 2 · Thanh toán giữa kỳ")
                                .percentage(40)
                                .amount(s2)
                                .dueAt(s2Due)
                                .build(),
                        BookingQuoteResponse.QuoteInstallmentPreview.builder()
                                .sequenceNo(3)
                                .installmentType(InstallmentType.FinalFare.name())
                                .label("Đợt 3 · Tất toán phần còn lại")
                                .percentage(30)
                                .amount(s3)
                                .dueAt(finalDue)
                                .build());
            }
        };
    }

    private List<PaymentPlan> resolveEligiblePaymentPlans(
            Instant createdAt, Instant finalDue, Instant departure, int cutoffDays) {
        return resolveEligiblePaymentPlans(createdAt, finalDue, departure, cutoffDays, STAGES_FIRST_RATE);
    }

    private List<PaymentPlan> resolveEligiblePaymentPlans(
            Instant createdAt, Instant finalDue, Instant departure, int cutoffDays, BigDecimal depositRate) {
        if (departure == null || createdAt == null) {
            return List.of(PaymentPlan.FULL);
        }
        List<PaymentPlan> eligible = new ArrayList<>();
        Instant firstDue = resolveInitialPaymentDueAt(createdAt);
        if (!firstDue.isBefore(departure)) {
            return eligible;
        }
        eligible.add(PaymentPlan.FULL);
        boolean withinCutoff = departure.isBefore(createdAt.plus(Duration.ofDays(cutoffDays)));
        if (!withinCutoff && finalDue != null && !firstDue.isAfter(finalDue)) {
            eligible.add(PaymentPlan.DEPOSIT);
            Instant secondDue = resolveSecondStageDue(createdAt, departure);
            if (isStagesPolicyCompatible(depositRate)
                    && !secondDue.isAfter(finalDue)
                    && secondDue.isBefore(departure)) {
                eligible.add(PaymentPlan.STAGES);
            }
        }
        return eligible;
    }

    private boolean paymentHasSettlementEvidence(Payment payment) {
        if (payment.getPaymentMethod() == null) return false;
        return switch (payment.getPaymentMethod()) {
            case Cash ->
                    payment.getInternalReceiptReference() != null
                            && !payment.getInternalReceiptReference().isBlank();
            case GatewaySandbox, Sepay, CreditCard, TokenizedCard ->
                    payment.getProcessorReference() != null
                            && !payment.getProcessorReference().isBlank();
        };
    }

    private boolean paymentBelongsToBooking(Payment payment, UUID bookingId) {
        return (payment.getBooking() != null
                        && bookingId.equals(payment.getBooking().getBookingId()))
                || (payment.getInstallment() != null
                        && payment.getInstallment().getBooking() != null
                        && bookingId.equals(payment.getInstallment().getBooking().getBookingId()));
    }

    private void createContractSigningNotification(
            Booking booking,
            BookingContract contract,
            BookingPassenger representative,
            PaymentPlan plan,
            Cruise cruise) {
        String repName =
                (representative != null && representative.getPassenger() != null)
                        ? representative.getPassenger().getFullName()
                        : "Quý khách";

        String planLabel =
                plan == null
                        ? "Theo thỏa thuận"
                        : switch (plan) {
                            case FULL -> "Thanh toán toàn bộ 1 lần";
                            case DEPOSIT -> "Đặt cọc 2 đợt";
                            case STAGES -> "Thanh toán theo đợt";
                        };
        DecimalFormatSymbols viSymbols =
                new DecimalFormatSymbols(Locale.forLanguageTag("vi-VN"));
        viSymbols.setGroupingSeparator('.');
        DecimalFormat amountFmt = new DecimalFormat("#,##0", viSymbols);
        String agreedStr =
                booking.getAgreedFareAmount() != null
                        ? amountFmt.format(booking.getAgreedFareAmount())
                        : "0";
        String depositStr =
                booking.getRequiredDepositAmount() != null
                        ? amountFmt.format(booking.getRequiredDepositAmount())
                        : "0";
        String currency = booking.getCurrency() != null ? booking.getCurrency() : "VND";

        notificationService.notifyUser(
                booking.getBookedByUser(),
                "CONTRACT_SIGNING_INVITATION",
                "Xác nhận đặt chỗ & hướng dẫn hợp đồng " + booking.getBookingReference(),
                String.format(
                        "Kính gửi %s,\n"
                            + "Đơn đặt chỗ %s cho chuyến %s đã được tạo thành công.\n"
                            + "• Mã hợp đồng đối chiếu: %s\n"
                            + "• Hình thức thanh toán: %s\n"
                            + "• Tổng giá trị: %s %s (Cọc tối thiểu: %s %s)\n"
                            + "Lưu ý bảo mật: Để bảo vệ thông tin định danh cá nhân, hợp đồng pháp"
                            + " lý không lưu văn bản thô trực tuyến. Vui lòng liên hệ OceVie khi"
                            + " cần hỗ trợ ký hợp đồng bản cứng.\n"
                            + "Trân trọng cảm ơn quý khách đã đồng hành cùng OceVie.",
                        repName,
                        booking.getBookingReference(),
                        cruise.getCruiseName(),
                        contract.getContractReference(),
                        planLabel,
                        agreedStr,
                        currency,
                        depositStr,
                        currency),
                representative != null ? representative.getBookingPassengerId() : null);
    }

    private BookingSummaryResponse mapToSummaryResponse(Booking booking) {
        BookingSummaryResponse res = new BookingSummaryResponse();
        res.setBookingId(booking.getBookingId());
        res.setBookingReference(booking.getBookingReference());
        res.setCruiseId(booking.getCruise().getCruiseId());
        res.setCruiseCode(booking.getCruise().getCruiseCode());
        res.setCruiseName(booking.getCruise().getCruiseName());
        res.setBookingStatus(booking.getBookingStatus());
        res.setHoldExpiresAt(booking.getHoldExpiresAt());
        res.setContractStatus(bookingContractRepository.findByBookingBookingId(booking.getBookingId())
                .map(BookingContract::getStatus).orElse(null));
        var financial = BookingPaymentBalanceHelper.summarize(booking,
                paymentRepository.findForBookingReadOnly(booking.getBookingId()),
                refundRepository.findForBooking(booking.getBookingId()), Instant.now());
        res.setOutstandingBalance(financial.outstandingBalance());
        res.setCollectibleOutstanding(financial.collectibleOutstanding());
        res.setFullyPaid(financial.fullyPaid());
        res.setAgreedFareAmount(booking.getAgreedFareAmount());
        res.setCurrency(booking.getCurrency());
        res.setDepartureDatetime(booking.getCruise().getDepartureDatetime());
        res.setCreatedAt(booking.getCreatedAt());

        long count =
                bookingPassengerRepository.findByBookingBookingId(booking.getBookingId()).size();
        res.setPassengerCount((int) count);
        return res;
    }

    public BigDecimal getBaseCabinFare(CabinType cabinType) {
        return null;
    }

    public BigDecimal getBaseCabinFareForCruise(UUID cruiseId, CabinType cabinType) {
        if (cruiseId != null && cabinType != null) {
            if (mainflow.usesUnifiedPackages(cruiseId)) return null;
            Optional<CruisePricingPolicy> policyOpt =
                    cruisePricingPolicyRepository
                            .findByCruise_CruiseId(cruiseId)
                            .filter(p -> p.getStatus() == PricingPolicyStatus.APPROVED);
            if (policyOpt.isPresent()) {
                return policyOpt.get().getBaseFareForCabinType(cabinType);
            }
        }
        return null;
    }

    @Transactional
    public BookingQuoteResponse createQuote(BookingQuoteRequest request, CasmsPrincipal principal) {
        if (request == null) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "REQUEST_REQUIRED",
                    "Yêu cầu báo giá không được để trống");
        }
        requireSupportedSaleCurrency(request.getCurrency());
        if (request.getCruiseId() == null) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST, "CRUISE_ID_REQUIRED", "Cruise ID không được để trống");
        }
        requireAssignedCruise(request.getCruiseId(), principal);
        if (request.getPassengers() == null || request.getPassengers().isEmpty()) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "PASSENGERS_REQUIRED",
                    "Danh sách hành khách không được để trống");
        }
        if (request.getPassengers().stream().anyMatch(Objects::isNull))
            throw new BusinessException(HttpStatus.BAD_REQUEST, "PASSENGER_REQUIRED", "Thiếu thông tin hành khách.");

        boolean unified = mainflow.usesUnifiedPackages(request.getCruiseId());
        boolean cabinOnly = Boolean.TRUE.equals(request.getCabinOnly());
        List<BookingResourceSelection> requested = request.getPassengers().stream()
                .map(BookingResourceSelection::from)
                .map(selection -> cabinOnly ? selection.validateCabinOnly(unified) : selection.validate(unified))
                .toList();

        Cruise cruise = (unified ? cruiseRepository.findByIdForUpdate(request.getCruiseId())
                : cruiseRepository.findById(request.getCruiseId()))
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", request.getCruiseId()));

        if (cabinOnly) mainflow.requireCabinOnlyBookable(cruise.getCruiseId());
        else mainflow.requireBookable(cruise.getCruiseId());
        if (cruise.getOpenedForSaleAt() == null || cruise.getStatus() != CruiseStatus.PUBLISHED) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "INVALID_CRUISE_STATUS",
                    "Chỉ có thể tạo báo giá cho chuyến khởi hành đã phát hành (PUBLISHED). Trạng"
                        + " thái hiện tại: "
                            + cruise.getStatus());
        }
        if (cruise.getStoppedAt() != null) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CRUISE_SALE_STOPPED",
                    "Chuyến khởi hành đã bị dừng mở bán, không thể tạo báo giá.");
        }
        Itinerary itinerary =
                itineraryRepository
                        .findByCruiseCruiseId(cruise.getCruiseId())
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                HttpStatus.UNPROCESSABLE_ENTITY,
                                                "CRUISE_NOT_OPEN_FOR_SALE",
                                                "Chuyến khởi hành chưa có lịch trình mở bán thương"
                                                    + " mại."));
        if (itinerary.getStatus() == ItineraryStatus.SUSPENDED) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "SALE_SUSPENDED",
                    "Chuyến khởi hành đang tạm dừng mở bán, không thể tạo báo giá.");
        }
        if (itinerary.getStatus() != ItineraryStatus.OPEN_FOR_SALE) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CRUISE_NOT_OPEN_FOR_SALE",
                    "Chuyến khởi hành chưa mở bán thương mại (Trạng thái lịch trình: "
                            + itinerary.getStatus()
                            + ").");
        }
        if (cruise.getDepartureDatetime() != null
                && cruise.getDepartureDatetime().isBefore(Instant.now())) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CRUISE_ALREADY_DEPARTED",
                    "Chuyến khởi hành đã khởi hành, không thể tạo báo giá.");
        }
        if (cruise.getShip() == null) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CRUISE_NO_SHIP",
                    "Chuyến khởi hành chưa được gán tàu.");
        }

        var saleTerms = unified ? approvedUnifiedTerms(cruise.getCruiseId()) : null;
        CruisePricingPolicy policy = approvedPricingPolicy(cruise.getCruiseId(), unified);
        var terms = resolveEffectiveTerms(cruise, saleTerms, policy);
        String currency = terms.currency();
        BigDecimal portFeePerPassenger = terms.portFee();
        BigDecimal taxRate = terms.taxRate();

        if (request.getCurrency() != null && !request.getCurrency().isBlank()) {
            if (!request.getCurrency().trim().equalsIgnoreCase(currency)) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "CURRENCY_MISMATCH",
                        "Đơn vị tiền tệ yêu cầu ("
                                + request.getCurrency()
                                + ") không khớp với chính sách chuyến khởi hành ("
                                + currency
                                + ").");
            }
        }
        String saleScope =
                cruise.getSaleScope() != null
                        ? cruise.getSaleScope().toUpperCase()
                        : "WHOLE_CRUISE";
        if ("CABIN_ONLY".equals(saleScope)) {
            boolean hasPkg =
                    request.getPassengers().stream().anyMatch(p -> p.getTourPackageId() != null);
            if (hasPkg) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "PACKAGE_NOT_ALLOWED_IN_CABIN_ONLY_SCOPE",
                        "Chuyến khởi hành đang mở bán theo phạm vi CABIN_ONLY, không chấp nhận đính"
                            + " kèm gói tour/dịch vụ.");
            }
        }

        int totalNewPassengers = request.getPassengers().size();
        long currentBookedPassengers =
                bookingPassengerRepository.countActivePassengersByCruiseId(cruise.getCruiseId());
        if (currentBookedPassengers + totalNewPassengers > cruise.getShip().getTotalCapacity()) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCEEDS_SHIP_CAPACITY",
                    String.format(
                            "Không đủ sức chứa trên tàu (Tổng: %d, Đã giữ/đặt: %d, Yêu cầu: %d)",
                            cruise.getShip().getTotalCapacity(),
                            currentBookedPassengers,
                            totalNewPassengers));
        }

        Map<UUID, List<PassengerQuoteItem>> cabinPassengersMap =
                request.getPassengers().stream()
                        .filter(passenger -> passenger.getCabinId() != null)
                        .collect(Collectors.groupingBy(PassengerQuoteItem::getCabinId));

        Map<UUID, Cabin> validatedCabins = new HashMap<>();
        for (Map.Entry<UUID, List<PassengerQuoteItem>> entry : cabinPassengersMap.entrySet()) {
            UUID cabinId = entry.getKey();
            List<PassengerQuoteItem> passengersInCabin = entry.getValue();

            Cabin cabin =
                    cabinRepository
                            .findById(cabinId)
                            .orElseThrow(() -> new ResourceNotFoundException("Cabin", cabinId));

            if (!cabin.getShip().getShipId().equals(cruise.getShip().getShipId())) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "CABIN_SHIP_MISMATCH",
                        "Phòng "
                                + cabin.getCabinNumber()
                                + " không thuộc về tàu của chuyến khởi hành: "
                                + cruise.getShip().getShipName());
            }

            if (cabin.getStatus() != CabinStatus.AVAILABLE) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "CABIN_NOT_AVAILABLE",
                        "Phòng "
                                + cabin.getCabinNumber()
                                + " hiện không khả dụng (Trạng thái: "
                                + cabin.getStatus()
                                + ")");
            }

            long currentOccupied =
                    cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                            cabinId, cruise.getCruiseId());
            int remaining = cabin.getCapacity() - (int) currentOccupied;

            if (unified && currentOccupied > 0) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "CABIN_OVERCAPACITY",
                        String.format(
                                "Phòng %s đã được giữ/đặt bởi nhóm khác và không thể dùng chung",
                                cabin.getCabinNumber()));
            }
            if (passengersInCabin.size() > remaining || (cabinOnly && passengersInCabin.size()>2)) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "CABIN_OVERCAPACITY",
                        String.format(
                                "Phòng %s chỉ còn %d chỗ khả dụng, nhưng có %d khách được gán vào"
                                    + " phòng này",
                                cabin.getCabinNumber(), remaining, passengersInCabin.size()));
            }

            validatedCabins.put(cabinId, cabin);
        }

        if (!unified) {
            Map<CabinType, Long> requestedPassengersByType =
                    request.getPassengers().stream()
                            .map(p -> validatedCabins.get(p.getCabinId()).getCabinType())
                            .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));

            for (Map.Entry<CabinType, Long> entry : requestedPassengersByType.entrySet()) {
                CabinType type = entry.getKey();
                Long requestedSlots = entry.getValue();
                Long totalSlotsForType =
                        cabinRepository.sumCapacityByShipIdAndCabinType(
                                cruise.getShip().getShipId(), type);
                if (totalSlotsForType == null || totalSlotsForType == 0) {
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "CABIN_TYPE_NOT_CONFIGURED",
                            "Hạng phòng "
                                    + type
                                    + " chưa có chỗ khả dụng trên tàu: "
                                    + cruise.getShip().getShipName());
                }
                long activeAssignmentsForType =
                        cabinAssignmentRepository.countActiveAssignmentsByCabinTypeAndCruise(
                                type, cruise.getCruiseId());
                long remainingSlotsForType = Math.max(0, totalSlotsForType - activeAssignmentsForType);
                if (requestedSlots > remainingSlotsForType) {
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "CABIN_TYPE_EXHAUSTED",
                            String.format(
                                    "Hạng phòng %s không còn đủ chỗ khả dụng (Còn lại: %d, Yêu cầu:"
                                        + " %d). Hệ thống từ chối để chống oversell.",
                                    type, remainingSlotsForType, requestedSlots));
                }
            }
        }

        List<QuoteLineItem> lineItems = cabinOnly
                ? prepareCabinOnlyLines(cruise, requested, validatedCabins, request.getPassengers())
                : unified ? prepareFareLines(cruise, requested, validatedCabins) : new ArrayList<>();
        if (unified) fareHoldInventory.verify(cruise, lineItems);
        BigDecimal subtotalCabin = BigDecimal.ZERO;
        BigDecimal subtotalPackage = BigDecimal.ZERO;
        BigDecimal subtotalPackageGross = BigDecimal.ZERO;
        BigDecimal packageDiscountTotal = BigDecimal.ZERO;
        BigDecimal subtotalInsurance = BigDecimal.ZERO;

        if (unified) {
            if (cabinOnly) {
                subtotalCabin = lineItems.stream()
                        .map(l -> l.getCabinPrice() == null ? BigDecimal.ZERO : l.getCabinPrice())
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                subtotalPackage = lineItems.stream()
                        .map(l -> l.getPackagePrice() == null ? BigDecimal.ZERO : l.getPackagePrice())
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                subtotalPackageGross = lineItems.stream()
                        .map(l -> l.getServicePackageGrossPrice() == null ? BigDecimal.ZERO : l.getServicePackageGrossPrice())
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                packageDiscountTotal = lineItems.stream()
                        .map(l -> l.getServicePackageDiscountAmount() == null ? BigDecimal.ZERO : l.getServicePackageDiscountAmount())
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                subtotalInsurance = lineItems.stream()
                        .map(l -> l.getOptionalInsuranceAmount() == null ? BigDecimal.ZERO : l.getOptionalInsuranceAmount())
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            } else {
                subtotalCabin = lineItems.stream().map(QuoteLineItem::getItemTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            }
        } else {
            for (PassengerQuoteItem pReq : request.getPassengers()) {
                Cabin cabin = validatedCabins.get(pReq.getCabinId());
                BigDecimal baseFare = policy.getBaseFareForCabinType(cabin.getCabinType());
                if (baseFare == null) {
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "CABIN_TYPE_UNPRICED",
                            "Hạng phòng "
                                    + cabin.getCabinType()
                                    + " chưa được định giá trong chính sách hoặc gói của chuyến khởi hành");
                }
                BigDecimal multiplier =
                        (cabin.getDeck() != null && cabin.getDeck().getPriceMultiplier() != null)
                                ? cabin.getDeck().getPriceMultiplier()
                                : BigDecimal.valueOf(1.00);
                BigDecimal cabinPrice = baseFare.multiply(multiplier).setScale(currencyScale(currency, 2), RoundingMode.HALF_UP);
                subtotalCabin = subtotalCabin.add(cabinPrice);

                UUID pkgId = null;
                String pkgName = null;
                BigDecimal pkgPrice = BigDecimal.ZERO;

                if (pReq.getTourPackageId() != null) {
                    TourPackage pkg =
                            tourPackageRepository
                                    .findById(pReq.getTourPackageId())
                                    .orElseThrow(
                                            () ->
                                                    new ResourceNotFoundException(
                                                            "TourPackage", pReq.getTourPackageId()));
                    if (pkg.getStatus() != TourPackageStatus.ACTIVE) {
                        throw new BusinessException(
                                HttpStatus.UNPROCESSABLE_ENTITY,
                                "PACKAGE_INACTIVE",
                                "Gói dịch vụ "
                                        + pkg.getPackageName()
                                        + " không ở trạng thái hoạt động");
                    }
                    boolean assigned =
                            cruiseTourPackageRepository
                                    .existsByCruise_CruiseIdAndTourPackage_TourPackageIdAndActiveTrue(
                                            cruise.getCruiseId(), pkg.getTourPackageId());
                    if (!assigned) {
                        throw new BusinessException(
                                HttpStatus.UNPROCESSABLE_ENTITY,
                                "PACKAGE_NOT_AVAILABLE_FOR_CRUISE",
                                "Gói dịch vụ "
                                        + pkg.getPackageName()
                                        + " chưa được mở bán cho chuyến khởi hành này");
                    }
                    pkgId = pkg.getTourPackageId();
                    requireMatchingCurrency(currency, pkg.getCurrencyCode());
                    pkgName = pkg.getPackageName();
                    pkgPrice = pkg.getPrice() != null ? pkg.getPrice() : BigDecimal.ZERO;
                    subtotalPackage = subtotalPackage.add(pkgPrice);
                }

                BigDecimal itemTotal = cabinPrice.add(pkgPrice);
                lineItems.add(
                        QuoteLineItem.builder()
                                .cabinId(cabin.getCabinId())
                                .cabinNumber(cabin.getCabinNumber())
                                .cabinType(cabin.getCabinType())
                                .deckNumber(
                                        cabin.getDeck() != null
                                                ? cabin.getDeck().getDeckNumber()
                                                : null)
                                .baseFare(baseFare)
                                .priceMultiplier(multiplier)
                                .cabinPrice(cabinPrice)
                                .tourPackageId(pkgId)
                                .packageName(pkgName)
                                .packagePrice(pkgPrice)
                                .itemTotal(itemTotal)
                                .build());
            }
        }

        BigDecimal subtotalAmount = subtotalCabin.add(subtotalPackage);
        BigDecimal portFeesAmount =
                portFeePerPassenger.multiply(BigDecimal.valueOf(request.getPassengers().size()));
        BigDecimal taxesAmount;
        if (cabinOnly) {
            int moneyScale = "VND".equals(currency) ? 0 : currencyScale(currency, 2);
            String cruiseScope = cruise.getPlannedScope() != null ? cruise.getPlannedScope() : "DOMESTIC";
            BigDecimal sumTax = BigDecimal.ZERO;
            Map<UUID, CruiseServiceBundleService.BundleView> bundleCache = new HashMap<>();
            Map<UUID, String> serviceTypeCache = new HashMap<>();
            for (QuoteLineItem line : lineItems) {
                BigDecimal cBase = line.getCabinPrice() == null ? BigDecimal.ZERO : line.getCabinPrice();
                BigDecimal cTax = cBase.signum() > 0
                        ? cBase.multiply(taxRate).setScale(moneyScale, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
                line.setCabinTaxAmount(cTax);
                line.setCabinTaxRate(taxRate);

                BigDecimal pBase = line.getPackagePrice() == null ? BigDecimal.ZERO : line.getPackagePrice();
                BigDecimal pTax = BigDecimal.ZERO;
                String linePkgTaxCode = null;
                BigDecimal linePkgTaxRate = null;
                if (pBase.signum() > 0) {
                    CruiseServiceBundleService.BundleView bundleView = null;
                    if (line.getServicePackageId() != null && serviceBundleService != null && jdbc != null) {
                        bundleView = bundleCache.computeIfAbsent(line.getServicePackageId(),
                                pid -> serviceBundleService.getBundle(cruise.getCruiseId(), pid, true));
                    }
                    if (bundleView != null && bundleView.components() != null && !bundleView.components().isEmpty()) {
                        BigDecimal compGrossSum = bundleView.components().stream()
                                .map(c -> c.lineGrossAmount() == null ? BigDecimal.ZERO : c.lineGrossAmount())
                                .reduce(BigDecimal.ZERO, BigDecimal::add);
                        BigDecimal totalDiscount = compGrossSum.subtract(pBase).max(BigDecimal.ZERO);
                        BigDecimal allocatedDiscount = BigDecimal.ZERO;
                        Set<String> distinctCodes = new LinkedHashSet<>();
                        BigDecimal singleRate = null;
                        for (int ci = 0; ci < bundleView.components().size(); ci++) {
                            var comp = bundleView.components().get(ci);
                            BigDecimal cGross = comp.lineGrossAmount() == null ? BigDecimal.ZERO : comp.lineGrossAmount();
                            BigDecimal cDisc;
                            if (ci == bundleView.components().size() - 1) {
                                cDisc = totalDiscount.subtract(allocatedDiscount).max(BigDecimal.ZERO);
                            } else if (compGrossSum.signum() > 0) {
                                cDisc = totalDiscount.multiply(cGross)
                                        .divide(compGrossSum, moneyScale, RoundingMode.HALF_UP);
                                allocatedDiscount = allocatedDiscount.add(cDisc);
                            } else {
                                cDisc = BigDecimal.ZERO;
                            }
                            BigDecimal cNet = cGross.subtract(cDisc).max(BigDecimal.ZERO);
                            String productType = "ACTIVITY";
                            if (comp.kind() == CruiseServiceBundleService.ComponentKind.SERVICE && comp.resourceId() != null) {
                                productType = serviceTypeCache.computeIfAbsent(comp.resourceId(), sid -> {
                                    var st = jdbc.queryForList("SELECT service_type FROM \"Service\" WHERE service_id=?",
                                            String.class, sid);
                                    return st.isEmpty() || st.getFirst() == null ? "GENERAL" : st.getFirst();
                                });
                            }
                            var compTaxPolicy = resolveComponentTaxRateFromCatalog(cruise, productType, cruiseScope);
                            distinctCodes.add(compTaxPolicy.getKey());
                            singleRate = compTaxPolicy.getValue();
                            pTax = pTax.add(cNet.multiply(compTaxPolicy.getValue()).setScale(moneyScale, RoundingMode.HALF_UP));
                        }
                        linePkgTaxCode = distinctCodes.size() == 1 ? distinctCodes.iterator().next() : "MIXED";
                        linePkgTaxRate = distinctCodes.size() == 1 ? singleRate
                                : pTax.divide(pBase, 6, RoundingMode.HALF_UP);
                    } else {
                        var pkgTax = resolveComponentTaxRateFromCatalog(cruise, "SERVICE_PACKAGE", cruiseScope);
                        linePkgTaxCode = pkgTax.getKey();
                        linePkgTaxRate = pkgTax.getValue();
                        pTax = pBase.multiply(linePkgTaxRate).setScale(moneyScale, RoundingMode.HALF_UP);
                    }
                }
                line.setPackageTaxAmount(pTax);
                line.setPackageTaxCode(linePkgTaxCode);
                line.setPackageTaxRate(linePkgTaxRate);

                sumTax = sumTax.add(cTax).add(pTax);
            }
            taxesAmount = sumTax;
        } else {
            taxesAmount = subtotalAmount.multiply(taxRate).setScale(currencyScale(currency, 4), RoundingMode.HALF_UP);
        }
        BigDecimal taxesAndFeesAmount = portFeesAmount.add(taxesAmount);
        BigDecimal totalAmount = subtotalAmount.add(taxesAndFeesAmount).add(subtotalInsurance);

        // Payment plan and cutoff rules
        PaymentPlan plan =
                request.getPaymentPlan() != null ? request.getPaymentPlan() : PaymentPlan.DEPOSIT;
        Instant now = Instant.now();
        Instant departure = cruise.getDepartureDatetime();
        if (departure != null && departure.isBefore(now.plus(Duration.ofDays(terms.cutoffDays())))) {
            plan = PaymentPlan.FULL; // Within cutoff days, must pay in full
        }

        BigDecimal depositAmount;
        if (plan == PaymentPlan.FULL) {
            depositAmount = totalAmount;
        } else {
            depositAmount = totalAmount.multiply(terms.depositRate())
                    .setScale(currencyScale(currency, 4), RoundingMode.HALF_UP);
        }

        Instant finalPaymentDueAt =
                departure != null ? departure.minus(Duration.ofDays(terms.dueDays())) : now;
        if (finalPaymentDueAt.isBefore(now)) {
            finalPaymentDueAt = now;
        }

        // Never issue a quote with a schedule the booking command already rejects.
        validateQuotePaymentSchedule(plan, now, finalPaymentDueAt, departure, terms.cutoffDays(), terms.depositRate());

        String policyVersion = terms.version();
        String quotePayloadJson = writeQuoteData(lineItems);
        String fingerprint = unified
                ? unifiedQuoteFingerprint(cruise, saleTerms, totalAmount, quotePayloadJson)
                : generateQuoteFingerprint(cruise, policy, totalAmount);
        String quoteCode;
        try {
            quoteCode = businessCodeGenerator.next("QT");
        } catch (Exception ex) {
            quoteCode = "QT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        }
        Instant expiresAt = now.plus(Duration.ofMinutes(30));

        User bookedUser = null;
        String guestToken = null;
        if (principal != null && principal.getUserId() != null) {
            bookedUser = userRepository.findById(principal.getUserId()).orElse(null);
        } else {
            guestToken = UUID.randomUUID().toString();
        }

        BookingQuote quote =
                BookingQuote.builder()
                        .quoteCode(quoteCode)
                        .cruise(cruise)
                        .user(bookedUser)
                        .policyVersion(policyVersion)
                        .currency(currency)
                        .subtotalAmount(subtotalAmount)
                        .taxesAndFeesAmount(taxesAndFeesAmount)
                        .totalAmount(totalAmount)
                        .depositAmount(depositAmount)
                        .paymentPlan(plan)
                        .finalPaymentDueAt(finalPaymentDueAt)
                        .fingerprint(fingerprint)
                        .commercialTermsFingerprint(terms.fingerprint())
                        .quotePayloadJson(quotePayloadJson)
                        .guestToken(guestToken)
                        .status("ACTIVE")
                        .issuedAt(now)
                        .expiresAt(expiresAt)
                        .build();

        quote = bookingQuoteRepository.save(quote);

        List<BookingQuoteResponse.QuoteInstallmentPreview> installmentPreviews =
                buildQuoteInstallmentPreviews(
                        plan,
                        totalAmount,
                        depositAmount,
                        currency,
                        now,
                        finalPaymentDueAt,
                        departure);
        List<PaymentPlan> eligiblePlans =
                resolveEligiblePaymentPlans(now, finalPaymentDueAt, departure, terms.cutoffDays(), terms.depositRate());

        return BookingQuoteResponse.builder()
                .quoteId(quote.getQuoteId())
                .quoteCode(quote.getQuoteCode())
                .cruiseId(cruise.getCruiseId())
                .cruiseCode(cruise.getCruiseCode())
                .departureDatetime(cruise.getDepartureDatetime())
                .policyVersion(quote.getPolicyVersion())
                .currency(currency)
                .lineItems(lineItems)
                .subtotalCabinAmount(subtotalCabin)
                .subtotalPackageGrossAmount(subtotalPackageGross)
                .packageDiscountAmount(packageDiscountTotal)
                .subtotalPackageAmount(subtotalPackage)
                .subtotalInsuranceAmount(subtotalInsurance)
                .subtotalAmount(subtotalAmount)
                .portFeesAmount(portFeesAmount)
                .taxesAmount(taxesAmount)
                .taxesAndFeesAmount(taxesAndFeesAmount)
                .totalAmount(totalAmount)
                .paymentPlan(plan)
                .depositAmount(depositAmount)
                .remainingAmount(totalAmount.subtract(depositAmount))
                .finalPaymentDueAt(finalPaymentDueAt)
                .installments(installmentPreviews)
                .eligiblePaymentPlans(eligiblePlans)
                .fingerprint(fingerprint)
                .issuedAt(now)
                .expiresAt(expiresAt)
                .status("ACTIVE")
                .guestToken(guestToken)
                .build();
    }

    @Transactional(readOnly = true)
    public BookingQuoteResponse getQuote(UUID quoteId) {
        return getQuote(quoteId, null, null);
    }

    @Transactional(readOnly = true)
    public BookingQuoteResponse getQuote(
            UUID quoteId, CasmsPrincipal principal, String guestToken) {
        BookingQuote quote =
                bookingQuoteRepository
                        .findById(quoteId)
                        .orElseThrow(() -> new ResourceNotFoundException("BookingQuote", quoteId));
        if (BookingAgentCruiseScope.assignee(principal) != null) {
            requireAssignedCruise(quote.getCruise().getCruiseId(), principal);
        }

        boolean isStaff =
                principal != null
                        && principal.isStaff()
                        && (principal.hasAuthority("BOOKING_READ")
                                || principal.hasAuthority("ROLE_ADMIN"));

        if (quote.getUser() != null) {
            boolean isOwner =
                    principal != null && quote.getUser().getUserId().equals(principal.getUserId());
            if (!isOwner && !isStaff) {
                throw new BusinessException(
                        HttpStatus.FORBIDDEN,
                        "FORBIDDEN_QUOTE_ACCESS",
                        "Bạn không có quyền truy cập vào báo giá của người dùng khác.");
            }
        } else {
            boolean tokenMatch =
                    guestToken != null
                            && !guestToken.isBlank()
                            && guestToken.trim().equals(quote.getGuestToken());
            if (!tokenMatch && !isStaff) {
                throw new BusinessException(
                        HttpStatus.FORBIDDEN,
                        "FORBIDDEN_QUOTE_ACCESS",
                        "Khách vãng lai cần cung cấp X-Guest-Token hợp lệ để tra cứu chi tiết báo"
                            + " giá.");
            }
        }

        List<QuoteLineItem> lineItems = null;
        if (quote.getQuotePayloadJson() != null && !quote.getQuotePayloadJson().isBlank()) {
            try {
                lineItems =
                        objectMapper.readValue(
                                quote.getQuotePayloadJson(),
                                new TypeReference<List<QuoteLineItem>>() {});
            } catch (Exception e) {
                log.warn("Failed to deserialize quote line items: {}", e.getMessage());
            }
        }

        String responseStatus = quote.getStatus();
        if ("ACTIVE".equals(responseStatus) && quote.getExpiresAt() != null && quote.isExpired()) {
            responseStatus = "EXPIRED";
        } else if ("ACTIVE".equals(responseStatus)) {
            boolean unifiedQuote = quote.getPolicyVersion() != null && quote.getPolicyVersion().startsWith("TERMS-");
            try {
                var cruise = quote.getCruise();
                EffectiveCommercialTermsService.SaleTerms saleTerms = null;
                if (unifiedQuote) {
                    var lines = readQuoteLines(quote);
                    if (isCabinOnlyQuote(lines)) mainflow.requireCabinOnlyBookable(cruise.getCruiseId());
                    else mainflow.requireBookable(cruise.getCruiseId());
                    saleTerms = verifyUnifiedQuote(cruise, quote, lines);
                }
                if (quote.getCommercialTermsFingerprint() != null) {
                    if (unifiedQuote != mainflow.usesUnifiedPackages(cruise.getCruiseId())) {
                        throw staleCommercialTerms();
                    }
                    var policy = approvedPricingPolicy(cruise.getCruiseId(), unifiedQuote);
                    verifyEffectiveTerms(quote, resolveEffectiveTerms(cruise, saleTerms, policy));
                }
            } catch (BusinessException stale) {
                responseStatus = "INVALIDATED";
            }
        }
        return BookingQuoteResponse.builder()
                .quoteId(quote.getQuoteId())
                .quoteCode(quote.getQuoteCode())
                .cruiseId(quote.getCruise().getCruiseId())
                .cruiseCode(quote.getCruise().getCruiseCode())
                .departureDatetime(quote.getCruise().getDepartureDatetime())
                .policyVersion(quote.getPolicyVersion())
                .currency(quote.getCurrency())
                .lineItems(lineItems)
                .subtotalAmount(quote.getSubtotalAmount())
                .taxesAndFeesAmount(quote.getTaxesAndFeesAmount())
                .totalAmount(quote.getTotalAmount())
                .paymentPlan(quote.getPaymentPlan())
                .depositAmount(quote.getDepositAmount())
                .remainingAmount(quote.getTotalAmount().subtract(quote.getDepositAmount()))
                .finalPaymentDueAt(quote.getFinalPaymentDueAt())
                .installments(
                        buildQuoteInstallmentPreviews(
                                quote.getPaymentPlan(),
                                quote.getTotalAmount(),
                                quote.getDepositAmount(),
                                quote.getCurrency(),
                                quote.getIssuedAt(),
                                quote.getFinalPaymentDueAt(),
                                quote.getCruise().getDepartureDatetime()))
                .eligiblePaymentPlans(
                        resolveEligiblePaymentPlans(
                                quote.getIssuedAt(),
                                quote.getFinalPaymentDueAt(),
                                quote.getCruise().getDepartureDatetime(),
                                0))
                .fingerprint(quote.getFingerprint())
                .issuedAt(quote.getIssuedAt())
                .expiresAt(quote.getExpiresAt())
                .status(responseStatus)
                .guestToken(quote.getGuestToken())
                .build();
    }

    @Transactional(readOnly = true)
    public BookingDetailResponse recoverBookingByIdempotencyKey(
            String idempotencyKey, CasmsPrincipal principal) {
        return recoverBookingByIdempotencyKey(idempotencyKey, principal, null);
    }

    @Transactional(readOnly = true)
    public BookingDetailResponse recoverBookingByIdempotencyKey(
            String idempotencyKey, CasmsPrincipal principal, String guestToken) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key is required");
        }
        UUID actorId = principal != null ? principal.getUserId() : null;
        if (actorId == null && (guestToken == null || guestToken.isBlank())) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "RECOVERY_OWNERSHIP_REQUIRED",
                    "Sign in or provide the original quote X-Guest-Token");
        }
        Optional<IdempotencyRecord> scopedRecord = idempotencyRecordRepository
                .findByActorIdAndOperationAndIdempotencyKey(actorId, "CREATE_BOOKING", idempotencyKey.trim());
        if (scopedRecord.isEmpty() && actorId != null && guestToken != null && !guestToken.isBlank()) {
            scopedRecord = idempotencyRecordRepository.findByActorIdAndOperationAndIdempotencyKey(
                    null, "CREATE_BOOKING", idempotencyKey.trim());
        }
        IdempotencyRecord record = scopedRecord
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND,
                        "RECOVERY_NOT_FOUND", "Booking recovery not found"));
        UUID bookingId = record.getResultingId();
        if (bookingId == null && record.getResponsePayload() != null) {
            try {
                bookingId = objectMapper.readValue(record.getResponsePayload(), BookingDetailResponse.class)
                        .getBookingId();
            } catch (JsonProcessingException ex) {
                throw new BusinessException(HttpStatus.CONFLICT, "RECOVERY_UNAVAILABLE",
                        "Stored booking recovery result is invalid");
            }
        }
        if (bookingId == null) {
            throw new BusinessException(HttpStatus.CONFLICT, "RECOVERY_IN_PROGRESS",
                    "Booking outcome is not yet available; do not create another booking");
        }
        Booking booking = getBooking(bookingId);
        if (record.getActorId() != null) {
            validateAccess(booking, principal);
        } else {
            BookingQuote quote = booking.getQuote();
            if (quote == null || quote.getUser() != null || quote.getGuestToken() == null
                    || !MessageDigest.isEqual(quote.getGuestToken().getBytes(StandardCharsets.UTF_8),
                            guestToken.getBytes(StandardCharsets.UTF_8))) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN_RECOVERY",
                        "Guest ownership proof does not match");
            }
        }
        return mapToDetailResponse(booking);
    }

    private CruisePricingPolicy approvedPricingPolicy(UUID cruiseId, boolean unified) {
        if (unified && !approvedPackagePaymentTerms) return null;
        return cruisePricingPolicyRepository.findByCruise_CruiseId(cruiseId)
                .filter(policy -> policy.getStatus() == PricingPolicyStatus.APPROVED)
                .orElse(null);
    }

    private EffectiveCommercialTermsService.Terms resolveEffectiveTerms(Cruise cruise,
            EffectiveCommercialTermsService.SaleTerms saleTerms, CruisePricingPolicy policy) {
        return EffectiveCommercialTermsService.resolve(cruise, saleTerms, policy, approvedPackagePaymentTerms);
    }

    private static void verifyEffectiveTerms(BookingQuote quote, EffectiveCommercialTermsService.Terms terms) {
        if (quote.getCommercialTermsFingerprint() != null
                && !quote.getCommercialTermsFingerprint().equals(terms.fingerprint())) {
            throw staleCommercialTerms();
        }
    }

    private static BusinessException staleCommercialTerms() {
        return new BusinessException(HttpStatus.CONFLICT, "QUOTE_POLICY_MISMATCH",
                "Cấu hình thương mại đã thay đổi. Vui lòng lấy báo giá mới.");
    }

    private EffectiveCommercialTermsService.SaleTerms approvedUnifiedTerms(UUID cruiseId) {
        var approved = departureSaleTermsService.approvedForBooking(cruiseId);
        return new EffectiveCommercialTermsService.SaleTerms("TERMS-" + approved.revision(), approved.submittedHash(),
                Objects.requireNonNullElse(approved.terms().portFee().value(), BigDecimal.ZERO),
                Objects.requireNonNullElse(approved.terms().tax().value(), BigDecimal.ZERO));
    }

    private String unifiedQuoteFingerprint(Cruise cruise, EffectiveCommercialTermsService.SaleTerms terms, BigDecimal total, String payload) {
        return CruiseMainflowService.hash(cruise.getCruiseId() + ":" + cruise.getRevision() + ":"
                + cruise.getOpenedForSaleAt() + ":" + terms.version() + ":" + terms.hash() + ":"
                + total.stripTrailingZeros().toPlainString() + ":" + payload);
    }

    private String writeQuoteData(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot persist booking commercial evidence", e);
        }
    }

    private List<QuoteLineItem> readQuoteLines(BookingQuote quote) {
        try {
            List<QuoteLineItem> lines = objectMapper.readValue(quote.getQuotePayloadJson(), new TypeReference<>() {});
            if (lines != null && !lines.isEmpty() && lines.stream().noneMatch(Objects::isNull)) return lines;
        } catch (JsonProcessingException | IllegalArgumentException e) {
            log.warn("Cannot read quote commercial evidence for quote {}", quote.getQuoteId());
        }
        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "QUOTE_PAYLOAD_MISSING",
                "Dữ liệu chi tiết báo giá không tồn tại hoặc bị lỗi.");
    }

    static List<QuoteLineItem> matchQuoteLines(List<BookingResourceSelection> requested, List<QuoteLineItem> lines) {
        if (requested.size() != lines.size()) throw quoteSelectionMismatch();
        Map<BookingResourceSelection, ArrayDeque<QuoteLineItem>> bySelection = new HashMap<>();
        for (QuoteLineItem line : lines) {
            bySelection.computeIfAbsent(BookingResourceSelection.from(line).matchKey(), ignored -> new ArrayDeque<>()).add(line);
        }
        List<QuoteLineItem> matched = new ArrayList<>();
        for (var selection : requested) {
            var candidates = bySelection.get(selection.matchKey());
            if (candidates == null || candidates.isEmpty()) throw quoteSelectionMismatch();
            QuoteLineItem chosen = null;
            if (selection.servicePackageRevision() != null) {
                var it = candidates.iterator();
                while (it.hasNext()) {
                    QuoteLineItem cand = it.next();
                    if (selection.servicePackageRevision().equals(cand.getServicePackageRevision())) {
                        chosen = cand;
                        it.remove();
                        break;
                    }
                }
                if (chosen == null) throw quoteSelectionMismatch();
            } else {
                chosen = candidates.removeFirst();
            }
            matched.add(chosen);
        }
        return matched;
    }

    private static BusinessException quoteSelectionMismatch() {
        return new BusinessException(HttpStatus.BAD_REQUEST, "QUOTE_SELECTION_MISMATCH",
                "Lựa chọn cabin, nhóm hoặc phiên bản giá không khớp báo giá.");
    }

    private record OfferPrice(UUID offerId, UUID priceId) {}

    private boolean isCommittedCabinOnly(Booking booking) {
        var quote = booking.getQuote();
        return quote != null && quote.getPolicyVersion() != null && quote.getPolicyVersion().startsWith("TERMS-")
                && isCabinOnlyQuote(readQuoteLines(quote));
    }

    private static boolean isCabinOnlyQuote(List<QuoteLineItem> lines) {
        return lines.stream().anyMatch(line -> line.getRoomRateApprovalRevision()!=null);
    }

    private List<QuoteLineItem> prepareCabinOnlyLines(Cruise cruise, List<BookingResourceSelection> requested,
            Map<UUID, Cabin> cabins, List<PassengerQuoteItem> passengerInputs) {
        var rates = mainflow.approvedRoomRates(cruise.getCruiseId());
        Set<UUID> chargedCabins = new HashSet<>();
        List<QuoteLineItem> lines = new ArrayList<>();
        Map<UUID, Integer> requestedBundleCounts = new LinkedHashMap<>();
        for (int i = 0; i < requested.size(); i++) {
            var choice = requested.get(i);
            var paxInput = passengerInputs != null && i < passengerInputs.size() ? passengerInputs.get(i) : null;
            var cabin = cabins.get(choice.cabinId());
            var rate = rates.get(cabin.getCabinType());
            if (rate == null) throw new BusinessException(HttpStatus.CONFLICT, "CABIN_ROOM_RATE_NOT_APPROVED",
                    "Loại phòng đã chọn chưa có giá VND V3 được phê duyệt.");
            BigDecimal cabinCharge = chargedCabins.add(choice.cabinId()) ? rate.roomAmountVnd() : BigDecimal.ZERO;
            var builder = QuoteLineItem.builder()
                    .cabinId(choice.cabinId())
                    .cabinType(cabin.getCabinType())
                    .cabinNumber(cabin.getCabinNumber())
                    .cabinSelectionMode(choice.mode())
                    .cabinGroupKey(choice.groupKey())
                    .roomRateApprovalRevision(rate.approvedRevision())
                    .cabinPrice(cabinCharge);
            BigDecimal pkgNet = BigDecimal.ZERO;
            if (paxInput != null && paxInput.getServicePackageId() != null) {
                if (serviceBundleService == null) {
                    throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_PACKAGE_UNAVAILABLE",
                            "Dịch vụ gói không khả dụng.");
                }
                var quoted = serviceBundleService.quoteBundle(
                        cruise.getCruiseId(),
                        paxInput.getServicePackageId(),
                        paxInput.getServicePackageRevision(),
                        paxInput.getPackageVoucherCode());
                requestedBundleCounts.merge(quoted.packageId(), 1, Integer::sum);
                pkgNet = quoted.netAmount();
                builder.servicePackageId(quoted.packageId())
                        .servicePackageRevision(quoted.commercialRevision())
                        .packageName(quoted.packageName())
                        .servicePackageGrossPrice(quoted.grossAmount())
                        .servicePackageDiscountAmount(quoted.discountAmount())
                        .servicePackageVoucherCode(quoted.appliedVoucherCode())
                        .packagePrice(pkgNet);
            }
            if (paxInput != null && paxInput.getOptionalInsuranceSelectionId() != null && jdbc != null) {
                BigDecimal optIns = resolveOptionalInsurancePremium(cruise.getCruiseId(), paxInput.getOptionalInsuranceSelectionId());
                builder.optionalInsuranceSelectionId(paxInput.getOptionalInsuranceSelectionId())
                        .optionalInsuranceAmount(optIns);
            }
            builder.itemTotal(cabinCharge.add(pkgNet));
            lines.add(builder.build());
        }
        // Check aggregate requested count against remaining quota on quote preview
        if (serviceBundleService != null) {
            for (var entry : requestedBundleCounts.entrySet()) {
                var view = serviceBundleService.getBundle(cruise.getCruiseId(), entry.getKey(), true);
                if (entry.getValue() > view.quotaRemaining()) {
                    throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_QUOTA_EXHAUSTED",
                            "Số lượng gói dịch vụ chọn vượt quá hạn mức còn lại.");
                }
            }
        }
        return lines;
    }

    private BigDecimal resolveOptionalInsurancePremium(UUID cruiseId, UUID selectionId) {
        var rows = jdbc.queryForList("""
                SELECT s.premium_per_person_day_vnd, c.departure_datetime, c.return_datetime
                FROM "CruiseInsuranceSelection" s
                JOIN "Cruise" c ON c.cruise_id=s.cruise_id
                WHERE s.selection_id=? AND s.cruise_id=? AND s.coverage_kind='OPTIONAL_ADDON'
                  AND s.status='CONFIRMED'
                  AND c.opened_for_sale_at IS NOT NULL
                  AND c.status::text NOT IN ('DRAFT','CANCELLED','COMPLETED')
                  AND s.valid_from <= c.departure_datetime
                  AND s.valid_to >= c.return_datetime
                """, selectionId, cruiseId);
        if (rows.isEmpty()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "OPTIONAL_INSURANCE_INVALID",
                    "Gói bảo hiểm bổ sung không hợp lệ, đã ngừng bán hoặc ngoài hiệu lực cho chuyến này.");
        }
        var row = rows.getFirst();
        BigDecimal perDay = (BigDecimal) row.get("premium_per_person_day_vnd");
        java.time.OffsetDateTime dep = toOffsetDateTime(row.get("departure_datetime"));
        java.time.OffsetDateTime ret = toOffsetDateTime(row.get("return_datetime"));
        int days = com.casms.ship.service.CruiseSupplierWorkforceService.computeChargeableDays(dep, ret);
        return perDay.multiply(BigDecimal.valueOf(days)).setScale(0, RoundingMode.HALF_UP);
    }

    private static java.time.OffsetDateTime toOffsetDateTime(Object value) {
        if (value == null) return null;
        if (value instanceof java.time.OffsetDateTime odt) return odt;
        if (value instanceof java.sql.Timestamp ts) return ts.toInstant().atOffset(java.time.ZoneOffset.UTC);
        if (value instanceof java.time.Instant inst) return inst.atOffset(java.time.ZoneOffset.UTC);
        return java.time.OffsetDateTime.parse(value.toString());
    }

    private static final Set<String> VAT_REDUCTION_EXCLUDED_TYPES = Set.of(
            "TELECOM", "WIFI", "INTERNET", "FINANCE", "BANKING", "INSURANCE",
            "REAL_ESTATE", "CASINO", "ALCOHOL", "TOBACCO", "EXCISE", "RETAIL_LUXURY");

    private Map.Entry<String, BigDecimal> resolveComponentTaxRateFromCatalog(
            Cruise cruise, String productType, String cruiseScope) {
        if (jdbc == null) {
            return Map.entry("VAT_STANDARD", new BigDecimal("0.10"));
        }
        java.time.LocalDate effectiveDate = cruise.getDepartureDatetime() != null
                ? cruise.getDepartureDatetime().atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate()
                : java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        String normType = productType == null ? "GENERAL" : productType.trim().toUpperCase(Locale.ROOT);
        String normScope = cruiseScope == null ? "DOMESTIC" : cruiseScope.trim().toUpperCase(Locale.ROOT);
        List<String> preferredCodes;
        if ("INTERNATIONAL_TRANSPORT".equals(normType) && "INTERNATIONAL".equals(normScope)) {
            preferredCodes = List.of("VAT_INTL_TRANSPORT_ELIGIBLE");
        } else if ("CABIN".equals(normType)) {
            preferredCodes = "INTERNATIONAL".equals(normScope)
                    ? List.of("VAT_INTL_TRANSPORT_ELIGIBLE", "VAT_CRUISE_FARE_EXCLUSIVE", "VAT_STANDARD")
                    : List.of("VAT_CRUISE_FARE_EXCLUSIVE", "VAT_STANDARD");
        } else if (VAT_REDUCTION_EXCLUDED_TYPES.contains(normType)) {
            preferredCodes = List.of("VAT_STANDARD");
        } else {
            preferredCodes = List.of("VAT_REDUCED_ELIGIBLE", "VAT_STANDARD");
        }
        for (String code : preferredCodes) {
            var rows = jdbc.queryForList("""
                    SELECT tax_code, rate
                    FROM "TaxRateCatalog"
                    WHERE active AND country_code='VN'
                      AND tax_code=?
                      AND effective_from <= ?
                      AND (effective_to IS NULL OR ? < effective_to)
                    ORDER BY effective_from DESC
                    LIMIT 1
                    """, code, java.sql.Date.valueOf(effectiveDate), java.sql.Date.valueOf(effectiveDate));
            if (!rows.isEmpty()) {
                return Map.entry(String.valueOf(rows.getFirst().get("tax_code")), (BigDecimal) rows.getFirst().get("rate"));
            }
        }
        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "TAX_CATALOG_POLICY_MISSING",
                "Thiếu chính sách thuế trong TaxRateCatalog cho loại " + normType + " (" + normScope + ") ngày " + effectiveDate + ".");
    }

    private void verifyCabinOnlyRates(Cruise cruise, List<QuoteLineItem> lines) {
        var rates = mainflow.approvedRoomRates(cruise.getCruiseId());
        Map<UUID, List<QuoteLineItem>> grouped = lines.stream().collect(Collectors.groupingBy(QuoteLineItem::getCabinId));
        for (var room : grouped.values()) {
            var rate = rates.get(room.getFirst().getCabinType());
            if (rate == null || room.size()>2 || room.stream().anyMatch(line -> line.getFareSelection()!=null
                    || !Objects.equals(line.getRoomRateApprovalRevision(),rate.approvedRevision())
                    || line.getCabinType()!=room.getFirst().getCabinType())
                    || room.stream().map(l -> l.getCabinPrice() == null ? BigDecimal.ZERO : l.getCabinPrice())
                            .reduce(BigDecimal.ZERO, BigDecimal::add)
                            .compareTo(rate.roomAmountVnd())!=0) {
                throw new BusinessException(HttpStatus.CONFLICT, "CABIN_ROOM_RATE_STALE",
                        "Giá phòng trong báo giá đã thay đổi. Vui lòng lấy báo giá mới.");
            }
        }
        if (serviceBundleService != null) {
            Map<UUID, Integer> bundleCounts = new LinkedHashMap<>();
            for (var line : lines) {
                if (line.getServicePackageId() != null) {
                    var quoted = serviceBundleService.quoteBundle(
                            cruise.getCruiseId(),
                            line.getServicePackageId(),
                            line.getServicePackageRevision(),
                            BookingResourceSelection.normalizeVoucher(line.getServicePackageVoucherCode()));
                    if (line.getPackagePrice() == null || quoted.netAmount().compareTo(line.getPackagePrice()) != 0) {
                        throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_PACKAGE_PRICE_STALE",
                                "Giá gói dịch vụ trong báo giá đã thay đổi. Vui lòng lấy báo giá mới.");
                    }
                    bundleCounts.merge(line.getServicePackageId(), 1, Integer::sum);
                }
            }
            if (!bundleCounts.isEmpty()) {
                serviceBundleService.verifyAndLockBundleQuota(cruise.getCruiseId(), bundleCounts);
            }
        }
    }

    private List<QuoteLineItem> prepareFareLines(Cruise cruise, List<BookingResourceSelection> requested,
            Map<UUID, Cabin> cabins) {
        Map<OfferPrice, CruisePackagePurchaseSelection> selections = new HashMap<>();
        List<QuoteLineItem> lines = new ArrayList<>();
        for (var choice : requested) {
            var fare = selections.computeIfAbsent(new OfferPrice(choice.offerId(), choice.priceRevisionId()),
                    key -> cruisePackageService.preparePurchase(cruise.getCruiseId(), key.offerId(), key.priceId()));
            requireMatchingCurrency(cruise.getSaleCurrency(), fare.currencyCode());
            Cabin cabin = cabins.get(choice.cabinId());
            verifyFareCabin(cruise, cabin, fare);
            lines.add(QuoteLineItem.builder()
                    .cabinId(choice.cabinId())
                    .cabinNumber(cabin == null ? null : cabin.getCabinNumber())
                    .deckNumber(cabin == null || cabin.getDeck() == null ? null : cabin.getDeck().getDeckNumber())
                    .cabinType(fare.cabinType())
                    .cabinSelectionMode(choice.mode())
                    .cabinGroupKey(choice.groupKey())
                    .fareSelection(fare)
                    .itemTotal(fare.amount())
                    .build());
        }
        verifyFareGroupIntegrity(lines);
        return lines;
    }

    static void verifyFareGroupIntegrity(List<QuoteLineItem> lines) {
        Map<String, String> groupResources = new HashMap<>();
        Map<UUID, String> physicalCabinOwners = new HashMap<>();
        for (QuoteLineItem line : lines) {
            BookingResourceSelection selection = BookingResourceSelection.from(line);
            String resource = selection.mode() + ":" + (line.getCabinId() != null
                    ? line.getCabinId()
                    : line.getCabinType());
            String previousResource = groupResources.putIfAbsent(selection.groupKey(), resource);
            if (previousResource != null && !previousResource.equals(resource)) {
                throw quoteSelectionMismatch();
            }
            if (selection.mode() == CabinSelectionMode.PHYSICAL_CABIN && line.getCabinId() != null) {
                String previousGroup = physicalCabinOwners.putIfAbsent(line.getCabinId(), selection.groupKey());
                if (previousGroup != null && !previousGroup.equals(selection.groupKey())) {
                    throw quoteSelectionMismatch();
                }
            }
        }
    }

    private void verifyFareCabin(Cruise cruise, Cabin cabin, CruisePackagePurchaseSelection selection) {
        if (selection == null || !selection.shipId().equals(cruise.getShip().getShipId())
                || selection.logicalCategoryId() == null
                || selection.physicalCabinIds().isEmpty()
                || (cabin != null && (cabin.getCabinType() != selection.cabinType()
                        || !selection.physicalCabinIds().contains(cabin.getCabinId())))) {
            throw new BusinessException(HttpStatus.CONFLICT, "FARE_CABIN_MAPPING_MISMATCH",
                    "Cabin hoặc hạng giữ chỗ không thuộc gói du thuyền đã chọn.");
        }
    }

    private EffectiveCommercialTermsService.SaleTerms verifyUnifiedQuote(
            Cruise cruise, BookingQuote quote, List<QuoteLineItem> lines) {
        var terms = approvedUnifiedTerms(cruise.getCruiseId());
        if (!terms.version().equals(quote.getPolicyVersion())
                || !unifiedQuoteFingerprint(cruise, terms, quote.getTotalAmount(), quote.getQuotePayloadJson())
                        .equals(quote.getFingerprint())) {
            throw new BusinessException(HttpStatus.CONFLICT, "QUOTE_POLICY_MISMATCH",
                    "Cấu hình thương mại đã thay đổi. Vui lòng lấy báo giá mới.");
        }
        if (isCabinOnlyQuote(lines)) {
            verifyCabinOnlyRates(cruise, lines);
            return terms;
        }
        Map<OfferPrice, CruisePackagePurchaseSelection> current = new HashMap<>();
        for (var line : lines) {
            var captured = line.getFareSelection();
            if (captured == null) throw quoteSelectionMismatch();
            var live = current.computeIfAbsent(new OfferPrice(captured.offerId(), captured.priceRevisionId()),
                    key -> cruisePackageService.preparePurchase(cruise.getCruiseId(), key.offerId(), key.priceId()));
            if (!captured.equals(live))
                throw new BusinessException(HttpStatus.CONFLICT, "FARE_QUOTED_PRICE_STALE",
                        "Gói hoặc quyền lợi trong báo giá đã thay đổi. Vui lòng lấy báo giá mới.");
        }
        return terms;
    }

    private String generateQuoteFingerprint(
            Cruise cruise, CruisePricingPolicy policy, BigDecimal total) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String raw =
                    cruise.getCruiseId()
                            + ":"
                            + cruise.getRevision()
                            + ":"
                            + (policy != null ? policy.getPolicyVersion() : "PKG")
                            + ":"
                            + total;
            byte[] hash = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            return UUID.randomUUID().toString().replace("-", "");
        }
    }

    private Cruise getCruise(UUID cruiseId) {
        return cruiseRepository
                .findById(cruiseId)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));
    }

    private static int currencyScale(String currency, int legacyScale) {
        return "VND".equals(currency) ? 0 : legacyScale;
    }

    private static void requireSupportedSaleCurrency(String currency) {
        if (currency != null && !currency.isBlank()
                && !Set.of("USD", "VND").contains(currency.strip().toUpperCase(Locale.ROOT))) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "BOOKING_CURRENCY_UNSUPPORTED",
                    "Đơn đặt chỗ sử dụng VND hoặc USD theo cấu hình của tour.");
        }
    }

    private static void requireMatchingCurrency(String expected, String actual) {
        if (actual == null || !expected.equalsIgnoreCase(actual.strip()))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CURRENCY_MISMATCH",
                    "Giá và thanh toán phải cùng đơn vị tiền tệ của tour (" + expected + ").");
    }

    private Booking getBooking(UUID bookingId) {
        return bookingRepository
                .findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
    }

    private User getUser(UUID userId) {
        return userRepository
                .findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User", userId));
    }

    /**
     * Tra cứu đơn đặt chỗ dành cho khách vãng lai (không cần đăng nhập, dùng bookingReference +
     * email/số điện thoại).
     */
    @Transactional(readOnly = true)
    public BookingDetailResponse lookupBooking(String reference, String email, String phoneNumber) {
        if (reference == null || reference.isBlank()) {
            throw new BusinessException(
                    "REFERENCE_REQUIRED", "Booking reference is required for lookup");
        }
        if ((email == null || email.isBlank()) && (phoneNumber == null || phoneNumber.isBlank())) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "LOOKUP_CREDENTIAL_REQUIRED",
                    "Email or phone number is required for booking lookup");
        }
        Booking booking =
                bookingRepository
                        .findByBookingReference(reference.trim())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Booking reference not found: " + reference));

        boolean matched = false;
        if (email != null && !email.isBlank()) {
            String normEmail = email.trim().toLowerCase();
            if (booking.getBookedByUser() != null
                    && normEmail.equalsIgnoreCase(booking.getBookedByUser().getEmail())) {
                matched = true;
            }
        }
        if (!matched && (email != null || phoneNumber != null)) {
            List<BookingPassenger> passengers =
                    bookingPassengerRepository.findByBookingBookingId(booking.getBookingId());
            for (BookingPassenger bp : passengers) {
                if (bp.getPassenger() != null) {
                    if (email != null
                            && !email.isBlank()
                            && email.trim().equalsIgnoreCase(bp.getPassenger().getEmail())) {
                        matched = true;
                        break;
                    }
                    if (phoneNumber != null
                            && !phoneNumber.isBlank()
                            && phoneNumber
                                    .trim()
                                    .equalsIgnoreCase(bp.getPassenger().getPhoneNumber())) {
                        matched = true;
                        break;
                    }
                }
            }
        }

        if (!matched) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "LOOKUP_MISMATCH",
                    "Email or phone number does not match this booking reference");
        }

        return mapToDetailResponse(booking);
    }

    private User resolveOrCreateGuestUser(PassengerBookingItemRequest primaryPassenger) {
        String email = primaryPassenger.getEmail();
        if (email != null && !email.isBlank()) {
            String normEmail = email.trim().toLowerCase(Locale.ROOT);
            bookingEmailService.lockContact(normEmail);
            Optional<User> existingUser = userRepository.findByNormalizedEmail(normEmail);
            if (existingUser.isPresent()) {
                if (!existingUser.get().hasRole(Role.PASSENGER) || existingUser.get().isStaff()
                        || existingUser.get().isAdmin() || existingUser.get().getStatus() != UserStatus.ACTIVE) {
                    throw new BusinessException(HttpStatus.CONFLICT, "PASSENGER_ACCOUNT_REQUIRED",
                            "Contact email belongs to a non-passenger account");
                }
                return existingUser.get();
            }

            // Tạo tài khoản mới gắn với email này
            User guestUser = new User();
            String baseUsername = normEmail.split("@")[0].replaceAll("[^a-zA-Z0-9_]", "_");
            String username = baseUsername;
            if (userRepository.existsByUsername(username)) {
                username = baseUsername + "_" + UUID.randomUUID().toString().substring(0, 4);
            }
            guestUser.setUsername(username);
            guestUser.setEmail(normEmail);
            guestUser.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
            guestUser.setStatus(UserStatus.ACTIVE);
            guestUser.setRoles(EnumSet.of(Role.PASSENGER));
            User saved = userRepository.save(guestUser);
            userRepository.flush();
            bookingEmailService.markProvisioned(saved);
            return saved;
        }

        // Trường hợp không có email: tạo tài khoản khách vãng lai
        User anonymousGuest = new User();
        String anonUsername =
                "guest_"
                        + System.currentTimeMillis()
                        + "_"
                        + UUID.randomUUID().toString().substring(0, 4);
        anonymousGuest.setUsername(anonUsername);
        anonymousGuest.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
        anonymousGuest.setStatus(UserStatus.ACTIVE);
        anonymousGuest.setRoles(EnumSet.of(Role.PASSENGER));
        return userRepository.save(anonymousGuest);
    }

    private BigDecimal verifiedNetPaid(Booking booking) {
        return BookingPaymentBalanceHelper.verifiedNetPaid(booking,
                paymentRepository.findForBookingReadOnly(booking.getBookingId()),
                refundRepository.findForBooking(booking.getBookingId()));
    }

    public void requireAssignedCruise(UUID cruiseId, CasmsPrincipal principal) {
        BookingAgentCruiseScope.requireAssigned(cruiseRepository, cruiseId, BookingAgentCruiseScope.assignee(principal));
    }

    private void validateAccess(Booking booking, CasmsPrincipal principal) {
        if (principal == null || principal.getUserId() == null) {
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication required");
        }
        if (BookingAgentCruiseScope.assignee(principal) != null) {
            requireAssignedCruise(booking.getCruise().getCruiseId(), principal);
        }
        boolean isStaff =
                principal.isAdmin()
                        || principal.getAuthorities().stream()
                                .anyMatch(
                                        a ->
                                                a.getAuthority().equals("ROLE_ADMIN")
                                                        || a.getAuthority()
                                                                .equals("ROLE_BOOKING_AGENT")
                                                        || a.getAuthority()
                                                                .equals("ROLE_FINANCE_OFFICER")
                                                        || a.getAuthority()
                                                                .equals("ROLE_OPERATIONS_MANAGER")
                                                        || (principal.isStaff()
                                                                && a.getAuthority()
                                                                        .equals("BOOKING_READ")));

        if (!isStaff && !booking.getBookedByUser().getUserId().equals(principal.getUserId())) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "ACCESS_DENIED",
                    "You can only view or manage your own bookings");
        }
    }

    /**
     * Xuất bảng hợp đồng chuyến đi định dạng HTML in A4 cho nhân viên hoặc hành khách đã đăng nhập.
     * Hợp đồng không lưu file/blob trên database mà trích xuất động từ thông tin hành khách đã đăng ký.
     */
    @Transactional(readOnly = true)
    public String generateContractHtml(UUID bookingId, CasmsPrincipal principal) {
        Booking booking = getBooking(bookingId);
        validateAccess(booking, principal);
        BookingDetailResponse detail = mapToDetailResponse(booking);
        return buildContractHtml(detail);
    }

    /**
     * Xuất bảng hợp đồng chuyến đi định dạng HTML in A4 cho khách vãng lai (không cần đăng nhập).
     * Xác thực bằng mã đặt chỗ + email hoặc số điện thoại người đặt.
     */
    @Transactional(readOnly = true)
    public String generateContractHtmlByLookup(String reference, String email, String phoneNumber) {
        BookingDetailResponse detail = lookupBooking(reference, email, phoneNumber);
        return buildContractHtml(detail);
    }

    private String buildContractHtml(BookingDetailResponse detail) {
        String bookingRef = escapeHtml(detail.getBookingReference());
        String contractRef =
                escapeHtml(
                        detail.getContractReference() != null
                                ? detail.getContractReference()
                                : "CTR-" + bookingRef);

        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html>\n");
        html.append("<html lang=\"vi\">\n");
        html.append("<head>\n");
        html.append("<meta charset=\"UTF-8\">\n");
        html.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n");
        html.append("<title>Hợp Đồng Vận Chuyển Hải Trình - ").append(bookingRef).append("</title>\n");
        html.append("<style>\n").append(buildContractStyles()).append("</style>\n");
        html.append("</head>\n");
        html.append("<body>\n");

        html.append("<div class=\"no-print\">\n")
                .append("  <div class=\"toolbar-info\">\n")
                .append("    <strong>HỆ THỐNG ĐẶT VÉ HẢI TRÌNH CASMS CRUISE</strong>\n")
                .append("    <span style=\"opacity: 0.85; margin-left: 12px;\">Bản hợp đồng được tổng hợp tự động từ hồ sơ hành khách đã đăng ký (Không lưu trữ file dư thừa trên CSDL).</span>\n")
                .append("  </div>\n")
                .append("  <div class=\"toolbar-actions\">\n")
                .append("    <button class=\"btn-print\" onclick=\"window.print()\">🖨️ In Hợp Đồng / Xuất PDF</button>\n")
                .append("  </div>\n")
                .append("</div>\n");

        boolean isInternational = Boolean.TRUE.equals(detail.getIsInternational())
                || "INTERNATIONAL".equalsIgnoreCase(detail.getPlannedScope());

        html.append("<div class=\"contract-paper\">\n");
        html.append(buildContractHeader(detail, contractRef, bookingRef, isInternational));
        html.append(buildPartiesSection(detail));
        html.append(buildCruiseSection(detail));
        html.append(buildPassengerTable(detail.getPassengers()));
        html.append(buildFinancialAndInstallmentSection(detail));
        html.append(buildCommitmentsSection(isInternational));
        html.append(buildNotesAndAdvisoriesSection(isInternational));
        html.append(buildTermsAndSignatures(detail, contractRef));
        html.append("</div>\n");

        html.append("</body>\n</html>");
        return html.toString();
    }

    private String buildContractHeader(
            BookingDetailResponse detail, String contractRef, String bookingRef, boolean isInternational) {
        boolean isAccepted = detail.getContractStatus() == BookingContractStatus.Accepted;
        String statusLabel = isAccepted ? "ĐÃ KÝ KẾT &amp; XÁC NHẬN" : "BẢN THẢO CHỜ XÁC NHẬN";
        String statusClass = isAccepted ? "badge-success" : "badge-warning";

        String contractTitle = isInternational
                ? "HỢP ĐỒNG DỊCH VỤ VẬN CHUYỂN HẢI TRÌNH DU THUYỀN QUỐC TẾ"
                : "HỢP ĐỒNG DỊCH VỤ VẬN CHUYỂN HÀNH KHÁCH ĐƯỜNG BIỂN NỘI ĐỊA";
        String contractSubTitle = isInternational
                ? "(V/v Cung cấp dịch vụ vận chuyển hành khách &amp; lưu trú hải trình quốc tế rời lãnh hải Việt Nam)"
                : "(V/v Cung cấp dịch vụ vận chuyển hành khách &amp; lưu trú hải trình du thuyền trong lãnh hải Việt Nam)";
        String scopeBadge = isInternational
                ? "<span class=\"badge badge-scope-international\">🌐 HẢI TRÌNH QUỐC TẾ (INTERNATIONAL)</span>\n"
                : "<span class=\"badge badge-scope-domestic\">🇻🇳 HẢI TRÌNH NỘI ĐỊA (DOMESTIC)</span>\n";

        return "<div class=\"contract-header\">\n"
                + "  <div class=\"header-left\">\n"
                + "    <strong>HÃNG TÀU DU LỊCH CAO CẤP CASMS</strong><br>\n"
                + "    <span>Hệ thống Quản lý Hải trình &amp; Lưu trú Du thuyền</span><br>\n"
                + "    <span>Hotline: 1900-CASMS (22767) | Email: support@casms.vn</span><br>\n"
                + "    <span>Địa chỉ: Cảng Khách Quốc Tế Tuần Châu, TP. Hạ Long</span>\n"
                + "  </div>\n"
                + "  <div class=\"header-right\">\n"
                + "    <strong>CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM</strong><br>\n"
                + "    <span style=\"font-weight: 600;\">Độc lập - Tự do - Hạnh phúc</span><br>\n"
                + "    <span>-------o0o-------</span>\n"
                + "  </div>\n"
                + "</div>\n"
                + "<div class=\"contract-title\">\n"
                + "  <h1>" + contractTitle + "</h1>\n"
                + "  <p>" + contractSubTitle + "</p>\n"
                + "  <div class=\"meta-badges\">\n"
                + "    <span class=\"badge\">Mã Hợp Đồng: <strong>"
                + contractRef
                + "</strong></span>\n"
                + "    <span class=\"badge\">Mã Đặt Chỗ: <strong>"
                + bookingRef
                + "</strong></span>\n"
                + scopeBadge
                + "    <span class=\"badge "
                + statusClass
                + "\">"
                + statusLabel
                + "</span>\n"
                + "  </div>\n"
                + "</div>\n";
    }

    private String buildPartiesSection(BookingDetailResponse detail) {
        List<BookingPassengerResponse> passengers = detail.getPassengers();
        BookingPassengerResponse primary =
                (passengers != null && !passengers.isEmpty()) ? passengers.get(0) : null;

        String repName =
                primary != null && primary.getFullName() != null && !primary.getFullName().isBlank()
                        ? escapeHtml(primary.getFullName())
                        : (detail.getBookedByUsername() != null && !detail.getBookedByUsername().isBlank()
                                ? escapeHtml(detail.getBookedByUsername())
                                : "Đại diện hành khách");
        String repDoc =
                (primary != null && primary.getDocumentNumber() != null)
                        ? escapeHtml(primary.getDocumentNumber())
                        : "Theo hồ sơ lưu";
        String repDob =
                (primary != null && primary.getDateOfBirth() != null)
                        ? formatDate(primary.getDateOfBirth())
                        : "Chưa cập nhật";
        String repNationality =
                (primary != null && primary.getNationality() != null)
                        ? escapeHtml(primary.getNationality())
                        : "Việt Nam";
        String repPhone =
                (primary != null && primary.getPhoneNumber() != null)
                        ? escapeHtml(primary.getPhoneNumber())
                        : "Chưa cập nhật";
        String repEmail =
                (primary != null && primary.getEmail() != null)
                        ? escapeHtml(primary.getEmail())
                        : "Chưa cập nhật";

        return "<div class=\"section\">\n"
                + "  <div class=\"section-title\">THÔNG TIN CÁC BÊN THAM GIA KÝ KẾT</div>\n"
                + "  <div class=\"two-col\">\n"
                + "    <div class=\"party-box\">\n"
                + "      <h4>BÊN A: ĐƠN VỊ VẬN CHUYỂN (CASMS CRUISE)</h4>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Doanh nghiệp:</span>"
                + " CÔNG TY CỔ PHẦN HẢI TRÌNH DU THUYỀN CASMS</div>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Đại diện bởi:</span>"
                + " Ban Quản lý Hoạt động Hải trình CASMS</div>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Du thuyền:</span> "
                + escapeHtml(
                        detail.getShipName() != null ? detail.getShipName() : "Đội tàu CASMS")
                + "</div>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Tổng đài"
                + " CSKH:</span> 1900-CASMS / booking@casms.vn</div>\n"
                + "    </div>\n"
                + "    <div class=\"party-box\">\n"
                + "      <h4>BÊN B: ĐẠI DIỆN HÀNH KHÁCH / BÊN ĐẶT CHỖ</h4>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Người đại diện:</span>"
                + " <strong>"
                + repName
                + "</strong></div>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Số CCCD/Hộ"
                + " chiếu:</span> "
                + repDoc
                + "</div>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Ngày sinh / QT:</span>"
                + " "
                + repDob
                + " | "
                + repNationality
                + "</div>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Số điện thoại:</span> "
                + repPhone
                + "</div>\n"
                + "      <div class=\"info-row\"><span class=\"info-label\">Email liên hệ:</span> "
                + repEmail
                + "</div>\n"
                + "    </div>\n"
                + "  </div>\n"
                + "</div>\n";
    }

    private String buildCruiseSection(BookingDetailResponse detail) {
        String cruiseName =
                escapeHtml(
                        detail.getCruiseName() != null
                                ? detail.getCruiseName()
                                : "Hải trình Du thuyền CASMS");
        String cruiseCode = escapeHtml(detail.getCruiseCode() != null ? detail.getCruiseCode() : "-");
        String shipName = escapeHtml(detail.getShipName() != null ? detail.getShipName() : "-");
        String departure = formatInstant(detail.getDepartureDatetime());
        String returnTime = formatInstant(detail.getReturnDatetime());

        return "<div class=\"section\">\n"
                + "  <div class=\"section-title\">ĐIỀU 1: THÔNG TIN HẢI TRÌNH &amp; DU THUYỀN VẬN"
                + " HÀNH</div>\n"
                + "  <table class=\"data-table\">\n"
                + "    <tr>\n"
                + "      <th style=\"width: 25%;\">Tên Chuyến Hải Trình</th>\n"
                + "      <td><strong>"
                + cruiseName
                + "</strong> (Mã chuyến: "
                + cruiseCode
                + ")</td>\n"
                + "      <th style=\"width: 20%;\">Du Thuyền Vận Hành</th>\n"
                + "      <td><strong>"
                + shipName
                + "</strong></td>\n"
                + "    </tr>\n"
                + "    <tr>\n"
                + "      <th>Thời Gian Khởi Hành</th>\n"
                + "      <td>"
                + departure
                + "</td>\n"
                + "      <th>Thời Gian Kết Thúc</th>\n"
                + "      <td>"
                + returnTime
                + "</td>\n"
                + "    </tr>\n"
                + "  </table>\n"
                + "</div>\n";
    }

    private String buildPassengerTable(List<BookingPassengerResponse> passengers) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"section\">\n");
        sb.append(
                "  <div class=\"section-title\">ĐIỀU 2: DANH SÁCH HÀNH KHÁCH &amp; PHÂN BỔ BUỒNG"
                    + " PHÒNG (CABIN)</div>\n");
        sb.append(
                        "  <p style=\"font-size: 12px; color: #475569; margin: 4px 0 8px 0;"
                            + " font-style: italic;\">")
                .append(
                        "* Bảng thông tin được kết xuất trực tiếp từ dữ liệu hành khách đã đăng ký"
                            + " trước đó của đơn đặt chỗ:")
                .append("</p>\n");
        sb.append("  <table class=\"data-table\">\n");
        sb.append("    <thead>\n");
        sb.append("      <tr>\n");
        sb.append("        <th style=\"width: 35px;\">STT</th>\n");
        sb.append("        <th>Họ và Tên Hành Khách</th>\n");
        sb.append("        <th style=\"width: 90px;\">Ngày Sinh</th>\n");
        sb.append("        <th style=\"width: 70px;\">Quốc Tịch</th>\n");
        sb.append("        <th>CCCD / Hộ Chiếu</th>\n");
        sb.append("        <th>Số Phòng (Cabin)</th>\n");
        sb.append("        <th>Hạng Phòng</th>\n");
        sb.append("        <th>Gói Dịch Vụ</th>\n");
        sb.append("      </tr>\n");
        sb.append("    </thead>\n");
        sb.append("    <tbody>\n");

        if (passengers == null || passengers.isEmpty()) {
            sb.append(
                    "      <tr><td colspan=\"8\" class=\"center\">Chưa có thông tin hành"
                        + " khách</td></tr>\n");
        } else {
            int stt = 1;
            for (BookingPassengerResponse p : passengers) {
                String cabinStr =
                        p.getCabinNumber() != null
                                ? ("Phòng "
                                        + escapeHtml(p.getCabinNumber())
                                        + (p.getDeckNumber() != null
                                                ? " (Tầng " + p.getDeckNumber() + ")"
                                                : ""))
                                : "Chờ gán phòng";
                String cabinTypeStr =
                        p.getCabinType() != null
                                ? formatCabinType(p.getCabinType())
                                : (p.getRequestedCabinCategory() != null
                                        ? escapeHtml(p.getRequestedCabinCategory())
                                        : "Tiêu chuẩn");
                String pkgStr =
                        p.getTourPackageName() != null
                                ? escapeHtml(p.getTourPackageName())
                                : "Cơ bản";

                String passName =
                        p.getFullName() != null && !p.getFullName().isBlank()
                                ? escapeHtml(p.getFullName())
                                : ("Hành khách " + stt);
                sb.append("      <tr>\n");
                sb.append("        <td class=\"center\">").append(stt++).append("</td>\n");
                sb.append("        <td><strong>")
                        .append(passName)
                        .append("</strong></td>\n");
                sb.append("        <td class=\"center\">")
                        .append(formatDate(p.getDateOfBirth()))
                        .append("</td>\n");
                sb.append("        <td class=\"center\">")
                        .append(escapeHtml(p.getNationality() != null ? p.getNationality() : "VNM"))
                        .append("</td>\n");
                sb.append("        <td>")
                        .append(
                                escapeHtml(
                                        p.getDocumentNumber() != null
                                                ? p.getDocumentNumber()
                                                : "-"))
                        .append("</td>\n");
                sb.append("        <td>").append(cabinStr).append("</td>\n");
                sb.append("        <td>").append(cabinTypeStr).append("</td>\n");
                sb.append("        <td>").append(pkgStr).append("</td>\n");
                sb.append("      </tr>\n");
            }
        }

        sb.append("    </tbody>\n");
        sb.append("  </table>\n");
        sb.append("</div>\n");
        return sb.toString();
    }

    private String buildFinancialAndInstallmentSection(BookingDetailResponse detail) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"section\">\n");
        sb.append(
                "  <div class=\"section-title\">ĐIỀU 3: GIÁ TRỊ HỢP ĐỒNG &amp; LỊCH TRÌNH THANH"
                    + " TOÁN</div>\n");
        sb.append("  <table class=\"data-table\">\n");
        sb.append("    <tr>\n");
        sb.append("      <th style=\"width: 25%;\">Tổng Giá Trị Hợp Đồng</th>\n");
        sb.append("      <td><strong style=\"color: #1e3a8a; font-size: 14px;\">")
                .append(formatMoney(detail.getAgreedFareAmount(), detail.getCurrency()))
                .append("</strong></td>\n");
        sb.append("      <th style=\"width: 20%;\">Tiền Cọc Yêu Cầu</th>\n");
        sb.append("      <td>")
                .append(formatMoney(detail.getRequiredDepositAmount(), detail.getCurrency()))
                .append("</td>\n");
        sb.append("    </tr>\n");
        sb.append("    <tr>\n");
        sb.append("      <th>Hạn Chót Thanh Toán</th>\n");
        sb.append("      <td colspan=\"3\">")
                .append(formatInstant(detail.getFinalPaymentDueAt()))
                .append("</td>\n");
        sb.append("    </tr>\n");
        sb.append("  </table>\n");

        List<InstallmentResponse> installments = detail.getInstallments();
        if (installments != null && !installments.isEmpty()) {
            sb.append("  <table class=\"data-table\" style=\"margin-top: 8px;\">\n");
            sb.append("    <thead>\n");
            sb.append("      <tr>\n");
            sb.append("        <th style=\"width: 45px;\">Đợt</th>\n");
            sb.append("        <th>Nội Dung Thanh Toán</th>\n");
            sb.append("        <th style=\"width: 140px;\">Số Tiền</th>\n");
            sb.append("        <th style=\"width: 130px;\">Hạn Thanh Toán</th>\n");
            sb.append("        <th style=\"width: 110px;\">Trạng Thái</th>\n");
            sb.append("      </tr>\n");
            sb.append("    </thead>\n");
            sb.append("    <tbody>\n");
            for (InstallmentResponse inst : installments) {
                String statusStr;
                if (inst.getStatus() == InstallmentStatus.Cancelled) {
                    statusStr = "<span style=\"color:#dc2626;\">Đã hủy</span>";
                } else if (detail.getBookingStatus() == BookingStatus.Confirmed
                        && (inst.getSequenceNo() != null && inst.getSequenceNo() == 1)) {
                    statusStr =
                            "<span style=\"color:#166534; font-weight:bold;\">✓ Đã thanh toán"
                                    + " (Cọc)</span>";
                } else {
                    statusStr = "<span style=\"color:#854d0e;\">Đã lên lịch</span>";
                }
                sb.append("      <tr>\n");
                sb.append("        <td class=\"center\">")
                        .append(inst.getSequenceNo())
                        .append("</td>\n");
                sb.append("        <td>").append(escapeHtml(inst.getDescription())).append("</td>\n");
                sb.append("        <td class=\"right\"><strong>")
                        .append(formatMoney(inst.getRequiredAmount(), inst.getCurrency()))
                        .append("</strong></td>\n");
                sb.append("        <td class=\"center\">")
                        .append(formatInstant(inst.getDueAt()))
                        .append("</td>\n");
                sb.append("        <td class=\"center\">").append(statusStr).append("</td>\n");
                sb.append("      </tr>\n");
            }
            sb.append("    </tbody>\n");
            sb.append("  </table>\n");
        }

        sb.append("</div>\n");
        return sb.toString();
    }

    private String buildCommitmentsSection(boolean isInternational) {
        if (isInternational) {
            return "<div class=\"section\">\n"
                    + "  <div class=\"section-title\">ĐIỀU 4: CAM KẾT CHUNG GIỮA HAI BÊN (HẢI TRÌNH QUỐC TẾ)</div>\n"
                    + "  <div class=\"commit-grid\">\n"
                    + "    <div class=\"commit-box\">\n"
                    + "      <h5>1. CAM KẾT CỦA BÊN A (HÃNG TÀU CASMS CRUISE)</h5>\n"
                    + "      <ul class=\"commit-list\">\n"
                    + "        <li><strong>Chuẩn mực hàng hải quốc tế:</strong> Du thuyền vận hành đạt quy chuẩn đăng kiểm quốc tế, tuân thủ tuyệt đối các Công ước SOLAS (An toàn sinh mạng), MARPOL (Bảo vệ môi trường biển), MLC 2006 và luật hàng hải của các quốc gia sở tại ghé cảng.</li>\n"
                    + "        <li><strong>Đúng tiện nghi &amp; hải trình:</strong> Bố trí đúng buồng phòng (cabin) đã ký kết, thực hiện hải trình quốc tế theo đúng lịch trình đã được phê duyệt.</li>\n"
                    + "        <li><strong>Bảo hiểm du lịch quốc tế:</strong> Cung cấp bảo hiểm du lịch quốc tế toàn diện cho hành khách (bao gồm bảo hiểm tai nạn, ốm đau ở nước ngoài và cứu trợ y tế khẩn cấp/hồi hương).</li>\n"
                    + "        <li><strong>Hỗ trợ thủ tục xuất nhập cảnh:</strong> Phối hợp với đại lý cảng và cơ quan biên phòng hỗ trợ hành khách làm thủ tục xuất nhập cảnh nhanh chóng, an toàn.</li>\n"
                    + "        <li><strong>Bảo mật &amp; Bất khả kháng:</strong> Bảo mật thông tin cá nhân; trong trường hợp thời tiết giông bão, dịch bệnh hoặc lệnh cấm cảng quốc tế vì an toàn, Bên A cam kết hỗ trợ đổi cảng dự phòng, bảo lưu hoặc hoàn trả chi phí thỏa đáng.</li>\n"
                    + "      </ul>\n"
                    + "    </div>\n"
                    + "    <div class=\"commit-box\">\n"
                    + "      <h5>2. CAM KẾT CỦA BÊN B (ĐẠI DIỆN HÀNH KHÁCH / ĐOÀN)</h5>\n"
                    + "      <ul class=\"commit-list\">\n"
                    + "        <li><strong>Hồ sơ xuất nhập cảnh hợp lệ:</strong> Chịu trách nhiệm hoàn toàn về tính hợp pháp của Hộ chiếu (còn hạn trên 6 tháng) và Thị thực (Visa) hợp lệ vào các quốc gia trong hải trình.</li>\n"
                    + "        <li><strong>Nghĩa vụ tài chính:</strong> Thanh toán đầy đủ cước phí và các phụ phí hải trình quốc tế (thuế cảng nước ngoài, phụ phí nhiên liệu nếu có) đúng thời hạn.</li>\n"
                    + "        <li><strong>Tuân thủ luật pháp quốc tế:</strong> Chấp hành nghiêm túc pháp luật của các quốc gia du thuyền cập cảng, nội quy du thuyền và mệnh lệnh an toàn của Thuyền trưởng.</li>\n"
                    + "        <li><strong>Tinh thần hợp tác:</strong> Cam kết hợp tác thiện chí, tôn trọng văn hóa nước sở tại và giải quyết mọi tranh chấp qua thương lượng văn minh.</li>\n"
                    + "      </ul>\n"
                    + "    </div>\n"
                    + "  </div>\n"
                    + "</div>\n";
        } else {
            return "<div class=\"section\">\n"
                    + "  <div class=\"section-title\">ĐIỀU 4: CAM KẾT CHUNG GIỮA HAI BÊN (HẢI TRÌNH NỘI ĐỊA)</div>\n"
                    + "  <div class=\"commit-grid\">\n"
                    + "    <div class=\"commit-box\">\n"
                    + "      <h5>1. CAM KẾT CỦA BÊN A (HÃNG TÀU CASMS CRUISE)</h5>\n"
                    + "      <ul class=\"commit-list\">\n"
                    + "        <li><strong>An toàn đăng kiểm quốc gia:</strong> Du thuyền vận hành đạt chuẩn kỹ thuật đăng kiểm thủy nội địa và hàng hải Việt Nam, tuân thủ quy định PCCC và SOLAS.</li>\n"
                    + "        <li><strong>Đúng chất lượng dịch vụ:</strong> Bố trí đúng buồng phòng (cabin), thực đơn và các tiện ích trên du thuyền theo thỏa thuận tại Điều 1 và Điều 2.</li>\n"
                    + "        <li><strong>Bảo hiểm hành khách nội địa:</strong> 100% hành khách được thụ hưởng quyền lợi bảo hiểm du lịch đường biển theo quy định của pháp luật Việt Nam.</li>\n"
                    + "        <li><strong>Bảo mật thông tin:</strong> Cam kết bảo mật dữ liệu hành khách, chỉ cung cấp cho Cảng vụ Hàng hải và Bộ đội Biên phòng theo danh sách khai báo rời bến.</li>\n"
                    + "        <li><strong>Hỗ trợ thiên tai, bão gió:</strong> Khi Cảng vụ cấm biển vì thời tiết xấu, cam kết thông báo ngay và hỗ trợ bảo lưu lịch trình hoặc hoàn tiền thỏa đáng.</li>\n"
                    + "      </ul>\n"
                    + "    </div>\n"
                    + "    <div class=\"commit-box\">\n"
                    + "      <h5>2. CAM KẾT CỦA BÊN B (ĐẠI DIỆN HÀNH KHÁCH / ĐOÀN)</h5>\n"
                    + "      <ul class=\"commit-list\">\n"
                    + "        <li><strong>Thông tin nhân thân chuẩn xác:</strong> Cung cấp danh sách hành khách chính xác (Họ tên, ngày sinh, số CCCD/Hộ chiếu) để khai báo xuất bến theo quy định an ninh cảng.</li>\n"
                    + "        <li><strong>Nghĩa vụ thanh toán:</strong> Thực hiện thanh toán đúng hạn và đủ số tiền theo tiến độ thỏa thuận tại Điều 3.</li>\n"
                    + "        <li><strong>Tuân thủ quy chế du thuyền:</strong> Chấp hành nội quy trên tàu, hướng dẫn của thủy thủ đoàn, giữ gìn vệ sinh và bảo vệ môi trường biển Việt Nam.</li>\n"
                    + "        <li><strong>Hợp tác hòa nhã:</strong> Giải quyết các phát sinh trên tinh thần tôn trọng, không để tranh chấp làm ảnh hưởng tới không khí nghỉ dưỡng của chuyến đi.</li>\n"
                    + "      </ul>\n"
                    + "    </div>\n"
                    + "  </div>\n"
                    + "</div>\n";
        }
    }

    private String buildNotesAndAdvisoriesSection(boolean isInternational) {
        if (isInternational) {
            return "<div class=\"section\">\n"
                    + "  <div class=\"section-title\">ĐIỀU 5: CÁC LƯU Ý QUAN TRỌNG KHI THAM GIA HẢI TRÌNH QUỐC TẾ</div>\n"
                    + "  <div class=\"advisory-card international\">\n"
                    + "    <div class=\"advisory-item\">🛂 <strong>1. Hộ chiếu &amp; Thị thực (Visa) bắt buộc:</strong> Bắt buộc mang theo bản gốc <strong>Hộ chiếu (Passport) còn hạn trên 06 tháng</strong> tính từ ngày kết thúc chuyến đi và còn tối thiểu 2-4 trang trống. <em>Hành khách không được dùng CCCD để xuất cảnh</em>. Quý khách tự chịu trách nhiệm về Visa nhập cảnh các nước trong hải trình và Visa tái nhập cảnh Việt Nam (đối với khách mang hộ chiếu nước ngoài).</div>\n"
                    + "    <div class=\"advisory-item\">⏰ <strong>2. Thời gian làm thủ tục xuất cảnh:</strong> Quý khách phải có mặt tại Nhà ga Cảng biển Quốc tế trước giờ khởi hành tối thiểu <strong>180 phút (03 tiếng)</strong> để hoàn tất thủ tục xuất cảnh và kiểm tra an ninh quốc tế (ISPS Code). Cổng soát vé và thủ tục xuất cảnh sẽ đóng trước giờ khởi hành <strong>60 phút</strong>.</div>\n"
                    + "    <div class=\"advisory-item\">💵 <strong>3. Ngoại tệ &amp; Khai báo Hải quan:</strong> Trường hợp mang theo tiền mặt trên <strong>5.000 USD</strong> (hoặc ngoại tệ tương đương trên 15.000.000 VNĐ), quý khách bắt buộc phải khai báo hải quan cửa khẩu cảng theo quy định của Ngân hàng Nhà nước. Khuyến khích sử dụng thẻ tín dụng quốc tế (Visa/Mastercard) để chi tiêu trên tàu.</div>\n"
                    + "    <div class=\"advisory-item\">🚫 <strong>4. Kiểm dịch nông sản &amp; Hành lý cấm:</strong> Nghiêm cấm mang theo nông sản tươi sống, hạt giống, hoa quả tươi, thịt/thực phẩm chưa qua chế biến vào các quốc gia sở tại theo luật kiểm dịch sinh học quốc tế. Cấm vũ khí, chất cháy nổ, ma túy, flycam chưa được cấp phép.</div>\n"
                    + "    <div class=\"advisory-item\">🏥 <strong>5. Bảo hiểm y tế quốc tế &amp; SOLAS:</strong> Quý khách được cấp chứng thư bảo hiểm du lịch quốc tế hỗ trợ y tế nước ngoài. Tất cả hành khách bắt buộc tham gia buổi diễn tập an toàn cứu sinh (Muster Drill) trên tàu trước giờ rời cảng.</div>\n"
                    + "  </div>\n"
                    + "</div>\n";
        } else {
            return "<div class=\"section\">\n"
                    + "  <div class=\"section-title\">ĐIỀU 5: CÁC LƯU Ý QUAN TRỌNG KHI THAM GIA HẢI TRÌNH NỘI ĐỊA</div>\n"
                    + "  <div class=\"advisory-card domestic\">\n"
                    + "    <div class=\"advisory-item\">🪪 <strong>1. Giấy tờ tùy thân hợp lệ:</strong> Hành khách người lớn phải mang theo bản gốc <strong>CCCD / Căn cước</strong> hoặc Hộ chiếu còn hạn. Trẻ em dưới 14 tuổi bắt buộc mang theo bản gốc <strong>Giấy khai sinh</strong> (hoặc bản sao trích lục/công chứng hợp lệ) và phải có người giám hộ đi kèm.</div>\n"
                    + "    <div class=\"advisory-item\">⏰ <strong>2. Thời gian tập trung &amp; Check-in:</strong> Quý khách có mặt tại Nhà ga đón khách trước giờ tàu khởi hành tối thiểu <strong>90 phút</strong> để làm thủ tục nhận phòng và kiểm tra an ninh cảng. Quầy làm thủ tục sẽ đóng trước giờ tàu chạy <strong>30 phút</strong>.</div>\n"
                    + "    <div class=\"advisory-item\">🇻🇳 <strong>3. Tiền tệ &amp; Thanh toán:</strong> Giao dịch trên du thuyền và tại các điểm dừng chân trong nước sử dụng tiền Đồng Việt Nam (VND), chấp nhận chuyển khoản, quét mã VietQR và thẻ thanh toán nội địa.</div>\n"
                    + "    <div class=\"advisory-item\">🚫 <strong>4. Quy định hành lý cấm:</strong> Nghiêm cấm mang theo vũ khí, chất nổ, pháo sáng, chất dễ cháy, ma túy, hóa chất độc hại, flycam/drone chưa có giấy phép hoặc vật nuôi/thú cưng lên tàu.</div>\n"
                    + "    <div class=\"advisory-item\">🦺 <strong>5. Diễn tập an toàn cứu sinh (SOLAS):</strong> 100% hành khách trên tàu bắt buộc phải lắng nghe hướng dẫn an toàn và tham gia buổi diễn tập an toàn cứu hộ trên biển trước khi du thuyền rời bến.</div>\n"
                    + "  </div>\n"
                    + "</div>\n";
        }
    }

    private String buildTermsAndSignatures(BookingDetailResponse detail, String contractRef) {
        boolean isAccepted = detail.getContractStatus() == BookingContractStatus.Accepted;
        String acceptedTime = formatInstant(detail.getContractAcceptedAt());
        String docRef =
                detail.getContractDocumentReference() != null
                        ? escapeHtml(detail.getContractDocumentReference())
                        : "Lưu trữ số điện tử CASMS";

        return "<div class=\"section\" style=\"page-break-inside: avoid;\">\n"
                + "  <div class=\"section-title\">ĐIỀU 6: HIỆU LỰC HỢP ĐỒNG &amp; KÝ KẾT XÁC"
                + " NHẬN</div>\n"
                + "  <div style=\"font-size: 12px; margin-bottom: 12px;\">\n"
                + "    Hợp đồng này được xác lập có hiệu lực kể từ ngày phát hành/ký kết. Hai bên"
                + " cam kết thực hiện đúng các điều khoản đã thỏa thuận trong hợp đồng.<br>\n"
                + "    <em>* Mã hồ sơ lưu trữ: <strong>"
                + docRef
                + "</strong> | Thời điểm xác nhận: <strong>"
                + acceptedTime
                + "</strong></em>\n"
                + "  </div>\n"
                + "  <div class=\"signature-grid\">\n"
                + "    <div class=\"signature-box\">\n"
                + "      <strong>ĐẠI DIỆN BÊN A</strong><br>\n"
                + "      <span>(CÔNG TY CỔ PHẦN HẢI TRÌNH DU THUYỀN CASMS)</span>\n"
                + "      <div class=\"signature-space\">\n"
                + (isAccepted
                        ? "        <div class=\"seal-mark accepted\">✓ ĐÃ KÝ SỐ &amp; ĐÓNG DẤU ĐIỆN"
                                + " TỬ<br><small>CASMS CRUISE MARITIME</small></div>\n"
                        : "        <div class=\"seal-mark\">[Ký và đóng dấu]</div>\n")
                + "      </div>\n"
                + "      <strong>BAN ĐIỀU HÀNH HẢI TRÌNH</strong>\n"
                + "    </div>\n"
                + "    <div class=\"signature-box\">\n"
                + "      <strong>ĐẠI DIỆN BÊN B</strong><br>\n"
                + "      <span>(HÀNH KHÁCH / ĐẠI DIỆN ĐOÀN)</span>\n"
                + "      <div class=\"signature-space\">\n"
                + (isAccepted
                        ? "        <div class=\"seal-mark accepted\">✓ ĐÃ XÁC NHẬN CHẤP THUẬN HỢP"
                                + " ĐỒNG<br><small>"
                                + acceptedTime
                                + "</small></div>\n"
                        : "        <div class=\"seal-mark\">[Ký và ghi rõ họ tên]</div>\n")
                + "      </div>\n"
                + "      <strong>"
                + (detail.getPassengers() != null && !detail.getPassengers().isEmpty()
                        && detail.getPassengers().get(0).getFullName() != null
                        && !detail.getPassengers().get(0).getFullName().isBlank()
                        ? escapeHtml(detail.getPassengers().get(0).getFullName())
                        : "ĐẠI DIỆN HÀNH KHÁCH")
                + "</strong>\n"
                + "    </div>\n"
                + "  </div>\n"
                + "</div>\n"
                + "<div class=\"footer-note\">\n"
                + "  Bản hợp đồng được trích xuất động từ Cơ sở dữ liệu Hành khách của Hệ thống Quản"
                + " lý Hải trình CASMS. Mọi sao chép trái phép không qua xác thực của hệ thống đều"
                + " không có giá trị pháp lý.\n"
                + "</div>\n";
    }

    private String formatCabinType(CabinType type) {
        if (type == null) {
            return "Tiêu chuẩn";
        }
        return switch (type) {
            case BALCONY -> "Ban công (Balcony)";
            case SUITE -> "Hạng sang (Suite)";
            case OCEAN_VIEW -> "Hướng biển (Ocean View)";
            case INTERIOR -> "Nội thất (Interior)";
        };
    }

    private String escapeHtml(String input) {
        if (input == null) {
            return "";
        }
        return input.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private String formatInstant(Instant instant) {
        if (instant == null) {
            return "Chưa cập nhật";
        }
        return DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
                .withZone(ZoneId.of("Asia/Ho_Chi_Minh"))
                .format(instant);
    }

    private String formatDate(LocalDate date) {
        if (date == null) {
            return "Chưa cập nhật";
        }
        return DateTimeFormatter.ofPattern("dd/MM/yyyy").format(date);
    }

    private String formatMoney(BigDecimal amount, String currency) {
        if (amount == null) {
            return "0 " + (currency != null ? currency : "VND");
        }
        NumberFormat nf = NumberFormat.getNumberInstance(Locale.GERMANY);
        return nf.format(amount) + " " + (currency != null ? currency : "VND");
    }

    private String buildContractStyles() {
        return "body { font-family: 'Times New Roman', Times, serif, 'Segoe UI', Arial;"
                + " color: #222; background-color: #f1f5f9; margin: 0; padding: 24px; line-height:"
                + " 1.5; }\n"
                + ".no-print { max-width: 860px; margin: 0 auto 20px auto; display: flex;"
                + " justify-content: space-between; align-items: center; background: #0f172a;"
                + " color: #fff; padding: 12px 20px; border-radius: 8px; box-shadow: 0 4px 12px"
                + " rgba(0,0,0,0.15); font-family: 'Segoe UI', sans-serif; font-size: 13px; }\n"
                + ".btn-print { background: #2563eb; color: #fff; border: none; padding: 8px 18px;"
                + " font-size: 14px; font-weight: 600; border-radius: 6px; cursor: pointer;"
                + " transition: background 0.2s; }\n"
                + ".btn-print:hover { background: #1d4ed8; }\n"
                + ".contract-paper { background: #fff; max-width: 860px; margin: 0 auto; padding:"
                + " 45px 55px; box-shadow: 0 0 20px rgba(0,0,0,0.08); border-radius: 4px;"
                + " box-sizing: border-box; }\n"
                + "@media print {\n"
                + "  body { background: #fff !important; padding: 0 !important; font-size: 12.5px;"
                + " }\n"
                + "  .no-print { display: none !important; }\n"
                + "  .contract-paper { box-shadow: none !important; border: none !important;"
                + " padding: 0 !important; max-width: 100% !important; width: 100% !important; }\n"
                + "  @page { size: A4 portrait; margin: 15mm; }\n"
                + "}\n"
                + ".contract-header { display: flex; justify-content: space-between; margin-bottom:"
                + " 22px; border-bottom: 2px solid #0f172a; padding-bottom: 12px; }\n"
                + ".header-left { width: 48%; font-size: 12.5px; }\n"
                + ".header-left strong { font-size: 14px; color: #1e3a8a; text-transform:"
                + " uppercase; }\n"
                + ".header-right { width: 48%; text-align: center; font-size: 12.5px; }\n"
                + ".header-right strong { font-size: 13.5px; text-transform: uppercase; }\n"
                + ".contract-title { text-align: center; margin: 20px 0 22px 0; }\n"
                + ".contract-title h1 { font-size: 19px; margin: 0 0 6px 0; text-transform:"
                + " uppercase; color: #0f172a; letter-spacing: 0.5px; }\n"
                + ".contract-title p { margin: 0; font-style: italic; font-size: 12.5px; color:"
                + " #475569; }\n"
                + ".meta-badges { display: flex; justify-content: center; gap: 12px; margin-top:"
                + " 10px; font-size: 12px; font-family: 'Segoe UI', sans-serif; }\n"
                + ".badge { padding: 4px 10px; border-radius: 4px; background: #e2e8f0;"
                + " font-weight: 600; }\n"
                + ".badge-success { background: #dcfce7; color: #166534; border: 1px solid #86efac;"
                + " }\n"
                + ".badge-warning { background: #fef9c3; color: #854d0e; border: 1px solid #fde047;"
                + " }\n"
                + ".badge-scope-domestic { background: #e0f2fe; color: #0369a1; border: 1px solid #7dd3fc; font-weight: bold; }\n"
                + ".badge-scope-international { background: #ede9fe; color: #6d28d9; border: 1px solid #c4b5fd; font-weight: bold; }\n"
                + ".section { margin-bottom: 20px; }\n"
                + ".section-title { font-size: 13.5px; font-weight: bold; text-transform:"
                + " uppercase; color: #1e293b; margin-bottom: 8px; border-left: 4px solid #2563eb;"
                + " padding-left: 8px; }\n"
                + ".two-col { display: flex; gap: 16px; font-size: 12.5px; }\n"
                + ".party-box { flex: 1; background: #f8fafc; border: 1px solid #e2e8f0;"
                + " border-radius: 6px; padding: 12px 14px; }\n"
                + ".party-box h4 { margin: 0 0 8px 0; font-size: 12.5px; color: #1e3a8a;"
                + " border-bottom: 1px solid #cbd5e1; padding-bottom: 4px; text-transform:"
                + " uppercase; }\n"
                + ".info-row { margin-bottom: 4px; }\n"
                + ".info-label { font-weight: 600; color: #475569; display: inline-block;"
                + " min-width: 110px; }\n"
                + "table.data-table { width: 100%; border-collapse: collapse; margin-top: 8px;"
                + " font-size: 12px; }\n"
                + "table.data-table th, table.data-table td { border: 1px solid #cbd5e1; padding:"
                + " 7px 9px; text-align: left; }\n"
                + "table.data-table th { background-color: #f1f5f9; color: #0f172a; font-weight:"
                + " 600; text-align: center; }\n"
                + "table.data-table td.center { text-align: center; }\n"
                + "table.data-table td.right { text-align: right; }\n"
                + ".commit-grid { display: flex; gap: 14px; font-size: 11.5px; margin-top: 6px; }\n"
                + ".commit-box { flex: 1; background: #f8fafc; border: 1px solid #e2e8f0; border-radius: 6px; padding: 9px 12px; }\n"
                + ".commit-box h5 { margin: 0 0 6px 0; font-size: 11.5px; color: #1e3a8a; text-transform: uppercase; border-bottom: 1px solid #cbd5e1; padding-bottom: 3px; }\n"
                + ".commit-list { margin: 0; padding-left: 15px; line-height: 1.55; color: #334155; }\n"
                + ".commit-list li { margin-bottom: 4px; }\n"
                + ".advisory-card { background: #fffbeb; border: 1px solid #fde68a; border-radius: 6px; padding: 10px 14px; font-size: 11.5px; line-height: 1.6; color: #78350f; }\n"
                + ".advisory-item { margin-bottom: 5px; }\n"
                + ".advisory-item:last-child { margin-bottom: 0; }\n"
                + ".advisory-item strong { color: #92400e; }\n"
                + ".signature-grid { display: flex; justify-content: space-between; margin-top:"
                + " 30px; page-break-inside: avoid; }\n"
                + ".signature-box { width: 46%; text-align: center; font-size: 12.5px; }\n"
                + ".signature-space { height: 75px; display: flex; align-items: center;"
                + " justify-content: center; }\n"
                + ".seal-mark { display: inline-block; border: 2px dashed #94a3b8; color: #64748b;"
                + " padding: 5px 12px; border-radius: 4px; font-size: 11px; font-family: 'Segoe"
                + " UI', sans-serif; }\n"
                + ".seal-mark.accepted { border: 2px solid #16a34a; color: #15803d; font-weight:"
                + " bold; }\n"
                + ".footer-note { margin-top: 25px; font-size: 11px; color: #64748b; text-align:"
                + " center; border-top: 1px solid #e2e8f0; padding-top: 10px; font-style: italic;"
                + " }\n";
    }
}
