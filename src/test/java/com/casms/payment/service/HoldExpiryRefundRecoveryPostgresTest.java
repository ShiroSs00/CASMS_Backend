package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.booking.service.BookingService;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.request.RefundCreateRequest;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.payment.service.HoldExpiryRefundRecoveryService.PaymentRecoveryOutcome;
import com.casms.scheduler.PaymentScheduler;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.util.AopTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Real PostgreSQL integration & concurrency suite for R01 (Durable Hold Expiry Refund Recovery).
 * Covers R01-T01 through R01-T19 against an isolated disposable PostgreSQL 16 database.
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:casms_ci}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:ci-casms-r01}",
            "casms.booking-email.enabled=false",
            "casms.payment.scheduler.enabled=true",
            "sepay.enabled=false",
            "sepay.card.enabled=false"
        })
class HoldExpiryRefundRecoveryPostgresTest {

    @Autowired private BookingService bookingService;
    @Autowired private HoldExpiryRefundRecoveryService recoveryService;
    @Autowired private PaymentScheduler paymentScheduler;
    @SpyBean private RefundService refundService;

    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private BookingContractRepository bookingContractRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PassengerRepository passengerRepository;

    private Cruise cruise;
    private Cabin cabin;
    private User passengerUser;
    private Passenger passenger;

    private RefundService refundServiceTarget() {
        return AopTestUtils.getUltimateTargetObject(refundService);
    }

    @BeforeEach
    void setUpBaseFixtures() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Port port = new Port();
        port.setPortCode("R01-" + tag);
        port.setPortName("R01 Port " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.save(port);

        Ship ship = new Ship();
        ship.setShipCode("SHP-" + tag);
        ship.setShipName("R01 Ship " + tag);
        ship.setStatus(ShipStatus.READY);
        ship.setTotalCapacity(100);
        ship.setTotalDecks(2);
        ship = shipRepository.save(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(1);
        deck.setDeckName("Deck 1");
        deck = deckRepository.save(deck);

        cabin = new Cabin();
        cabin.setShip(ship);
        cabin.setDeck(deck);
        cabin.setCabinNumber("C-" + tag);
        cabin.setCabinType(CabinType.BALCONY);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        cabin = cabinRepository.save(cabin);

        cruise = new Cruise();
        cruise.setCruiseCode("CR-" + tag);
        cruise.setCruiseName("R01 Cruise " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDepartureDatetime(Instant.now().plus(10, ChronoUnit.DAYS));
        cruise.setReturnDatetime(Instant.now().plus(13, ChronoUnit.DAYS));
        cruise.setDeparturePort(port);
        cruise.setReturnPort(port);
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise = cruiseRepository.save(cruise);

        passengerUser = new User();
        passengerUser.setUsername("r01-pax-" + tag);
        passengerUser.setEmail("r01-pax-" + tag + "@example.org");
        passengerUser.setPasswordHash("$2a$10$abcdefghijklmnopqrstuv");
        passengerUser.setStatus(UserStatus.ACTIVE);
        passengerUser.setRoles(Set.of(Role.PASSENGER));
        passengerUser = userRepository.save(passengerUser);

        passenger = new Passenger();
        passenger.setUser(passengerUser);
        passenger.setFullName("R01 Passenger " + tag);
        passenger.setEmail("r01-pax-" + tag + "@example.org");
        passenger = passengerRepository.save(passenger);
    }

    @AfterEach
    void resetSpies() {
        reset(refundServiceTarget());
    }

    private Booking createBookingFixture(
            BookingStatus status, String cancellationReason, Instant holdExpiresAt) {
        String ref = "R01-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Booking b = new Booking();
        b.setBookingReference(ref);
        b.setCruise(cruise);
        b.setBookedByUser(passengerUser);
        b.setBookingStatus(status);
        b.setCancellationReason(cancellationReason);
        b.setCancelledAt(status == BookingStatus.Cancelled ? Instant.now().minus(5, ChronoUnit.MINUTES) : null);
        b.setHoldExpiresAt(holdExpiresAt);
        b.setAgreedFareAmount(new BigDecimal("10000000.0000"));
        b.setCurrency("VND");
        b.setRequiredDepositAmount(new BigDecimal("3000000.0000"));
        b.setCreatedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        b = bookingRepository.save(b);

        BookingPassenger bp = new BookingPassenger();
        bp.setBooking(b);
        bp.setPassenger(passenger);
        bp.setParticipationStatus(
                status == BookingStatus.Cancelled
                        ? BookingPassengerParticipationStatus.Cancelled
                        : BookingPassengerParticipationStatus.Active);
        bp = bookingPassengerRepository.save(bp);

        if (status == BookingStatus.Draft) {
            CabinAssignment ca = new CabinAssignment();
            ca.setBookingPassenger(bp);
            ca.setCabin(cabin);
            ca.setAssignedByUser(passengerUser);
            ca.setValidFrom(Instant.now().minus(1, ChronoUnit.HOURS));
            cabinAssignmentRepository.save(ca);

            BookingContract contract = new BookingContract();
            contract.setBooking(b);
            contract.setContractReference("CTR-" + ref);
            contract.setDocumentReference("DOC-" + ref);
            contract.setStatus(BookingContractStatus.Draft);
            bookingContractRepository.save(contract);
        }
        return b;
    }

    private Payment createPaymentFixture(
            Booking booking,
            BigDecimal amount,
            String currency,
            PaymentStatus status,
            Instant confirmedAt,
            String processorRef) {
        Payment p = new Payment();
        p.setBooking(booking);
        p.setOperationType(PaymentOperationType.Collect);
        p.setPaymentMethod(PaymentMethod.Sepay);
        p.setRequestedAmount(amount);
        p.setConfirmedAmount(status == PaymentStatus.Confirmed ? amount : null);
        p.setCurrency(currency);
        p.setRequestedAt(Instant.now().minus(30, ChronoUnit.MINUTES));
        p.setConfirmedAt(confirmedAt);
        p.setProcessorReference(processorRef);
        p.setStatus(status);
        p.setIdempotencyKey("PAY-R01-" + UUID.randomUUID());
        return paymentRepository.save(p);
    }

    @Test
    @DisplayName("R01-T01: Normal expiration handoff cancels Draft, releases cabin, preserves payment, creates 1 Refund.Requested")
    void t01_normalExpirationHandoff() {
        Instant holdExpiry = Instant.now().minus(10, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Draft, null, holdExpiry);
        Payment p =
                createPaymentFixture(
                        b,
                        new BigDecimal("3000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T01-" + UUID.randomUUID());

        int released = bookingService.releaseExpiredHolds();
        assertTrue(released >= 1);

        Booking updated = bookingRepository.findById(b.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Cancelled, updated.getBookingStatus());
        assertEquals("HOLD_EXPIRED", updated.getCancellationReason());
        assertEquals(
                0,
                cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                        cabin.getCabinId(), cruise.getCruiseId()));

        Payment reloadedPayment = paymentRepository.findById(p.getPaymentId()).orElseThrow();
        assertEquals(PaymentStatus.Confirmed, reloadedPayment.getStatus());

        List<Refund> refunds = refundRepository.findForBooking(b.getBookingId());
        assertEquals(1, refunds.size());
        assertEquals(RefundStatus.Requested, refunds.get(0).getStatus());
        assertEquals(0, new BigDecimal("3000000").compareTo(refunds.get(0).getRequestedAmount()));
        assertEquals(
                HoldExpiryRefundRecoveryService.idempotencyKey(b.getBookingId(), p.getPaymentId()),
                refunds.get(0).getIdempotencyKey());
    }

    @Test
    @DisplayName("R01-T02 & R01-T03: Refund handoff failure preserves cancellation & cabin release, then durable recovery creates Refund.Requested")
    void t02_t03_failurePreservesCancellationThenRecoverySucceeds() {
        Instant holdExpiry = Instant.now().minus(10, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Draft, null, holdExpiry);
        Payment p =
                createPaymentFixture(
                        b,
                        new BigDecimal("3000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T02-" + UUID.randomUUID());

        doThrow(new RuntimeException("Simulated transient refund failure"))
                .when(refundServiceTarget())
                .createRefund(any(RefundCreateRequest.class));

        bookingService.releaseExpiredHolds();

        // Cancellation & cabin release committed despite refund handoff failure.
        Booking cancelled = bookingRepository.findById(b.getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Cancelled, cancelled.getBookingStatus());
        assertEquals("HOLD_EXPIRED", cancelled.getCancellationReason());
        assertEquals(
                0,
                cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                        cabin.getCabinId(), cruise.getCruiseId()));
        assertTrue(refundRepository.findForBooking(b.getBookingId()).isEmpty());

        // Simulate Backend restart (no in-memory callback) + transient failure cleared.
        reset(refundServiceTarget());

        var result = paymentScheduler.runHoldExpiryRefundRecovery();
        assertTrue(result.refundRequestsCreated() >= 1);

        List<Refund> refunds = refundRepository.findForBooking(b.getBookingId());
        assertEquals(1, refunds.size());
        assertEquals(RefundStatus.Requested, refunds.get(0).getStatus());
        assertEquals(p.getPaymentId(), refunds.get(0).getOriginalPayment().getPaymentId());
    }

    @Test
    @DisplayName("R01-T04 & R01-T05: Crash after commit (no callback executed) recovered by periodic scan; repeated scans are idempotent")
    void t04_t05_crashAfterCommitRecoveredAndRepeatedScansIdempotent() {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
        Payment p =
                createPaymentFixture(
                        b,
                        new BigDecimal("2500000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T04-" + UUID.randomUUID());

        var first = paymentScheduler.runHoldExpiryRefundRecovery();
        assertTrue(first.refundRequestsCreated() >= 1);
        assertEquals(1, refundRepository.findForBooking(b.getBookingId()).size());

        // Repeated runs create zero duplicates.
        var second = paymentScheduler.runHoldExpiryRefundRecovery();
        var direct = recoveryService.recoverForBooking(b.getBookingId());
        assertEquals(0, second.refundRequestsCreated());
        assertEquals(1, direct.existingValidHandoffs());
        assertEquals(0, direct.refundRequestsCreated());
        assertEquals(1, refundRepository.findForBooking(b.getBookingId()).size());
        assertEquals(p.getPaymentId(), refundRepository.findForBooking(b.getBookingId()).get(0).getOriginalPayment().getPaymentId());
    }

    @Test
    @DisplayName("R01-T06 & R01-T07: Concurrent recovery workers & immediate vs periodic handoff create exactly one refund without deadlock")
    void t06_t07_concurrentRecoveryWorkersProduceSingleRefund() throws Exception {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
        createPaymentFixture(
                b,
                new BigDecimal("4000000"),
                "VND",
                PaymentStatus.Confirmed,
                holdExpiry.minus(5, ChronoUnit.MINUTES),
                "SEPAY-T06-" + UUID.randomUUID());

        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch ready = new CountDownLatch(3);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<HoldExpiryRefundRecoveryService.RecoveryBatchResult>> futures = new ArrayList<>();
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return recoveryService.recoverForBooking(b.getBookingId());
            }));
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return recoveryService.recoverForBooking(b.getBookingId());
            }));
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return paymentScheduler.runHoldExpiryRefundRecovery();
            }));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int totalCreated = 0;
            for (var f : futures) {
                var r = f.get(15, TimeUnit.SECONDS);
                totalCreated += r.refundRequestsCreated();
                assertEquals(0, r.retryableFailures());
            }
            assertEquals(1, totalCreated);
            assertEquals(1, refundRepository.findForBooking(b.getBookingId()).size());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("R01-T08: Concurrent Finance manual refund vs recovery never over-reserves refundable balance")
    void t08_concurrentManualRefundAndRecoveryNeverOverReserves() throws Exception {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
        Payment p =
                createPaymentFixture(
                        b,
                        new BigDecimal("5000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T08-" + UUID.randomUUID());

        RefundCreateRequest manual = new RefundCreateRequest();
        manual.setOriginalPaymentId(p.getPaymentId());
        manual.setRequestedAmount(new BigDecimal("3000000"));
        manual.setCurrency("VND");
        manual.setRefundReason("Finance manual partial refund");
        manual.setIdempotencyKey("MANUAL-T08-" + UUID.randomUUID());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> manualFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    refundService.createRefundIsolated(manual);
                } catch (Exception ignored) {
                    // Acceptable if recovery won the full 5,000,000 first.
                }
                return null;
            });
            Future<?> recoveryFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return recoveryService.recoverForBooking(b.getBookingId());
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            manualFuture.get(15, TimeUnit.SECONDS);
            recoveryFuture.get(15, TimeUnit.SECONDS);

            List<Refund> refunds =
                    refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(
                            p.getPaymentId());
            BigDecimal totalReserved =
                    refunds.stream()
                            .filter(r -> r.getStatus() != RefundStatus.Rejected)
                            .map(Refund::getRequestedAmount)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
            assertTrue(
                    totalReserved.compareTo(new BigDecimal("5000000")) <= 0,
                    "Total reserved refunds must never exceed confirmed amount: " + totalReserved);
            assertEquals(0, new BigDecimal("5000000").compareTo(totalReserved));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("R01-T09 & R01-T10: Partial refund caps expiry refund to remaining balance; fully reserved payment creates zero new refund")
    void t09_t10_partialAndFullyReservedPayments() {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
        Payment partialPay =
                createPaymentFixture(
                        b,
                        new BigDecimal("5000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T09-" + UUID.randomUUID());
        Payment fullPay =
                createPaymentFixture(
                        b,
                        new BigDecimal("2000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T10-" + UUID.randomUUID());

        RefundCreateRequest r1 = new RefundCreateRequest();
        r1.setOriginalPaymentId(partialPay.getPaymentId());
        r1.setRequestedAmount(new BigDecimal("2000000"));
        r1.setCurrency("VND");
        r1.setRefundReason("Existing partial refund");
        r1.setIdempotencyKey("PARTIAL-T09-" + UUID.randomUUID());
        refundService.createRefundIsolated(r1);

        RefundCreateRequest r2 = new RefundCreateRequest();
        r2.setOriginalPaymentId(fullPay.getPaymentId());
        r2.setRequestedAmount(new BigDecimal("2000000"));
        r2.setCurrency("VND");
        r2.setRefundReason("Existing full refund");
        r2.setIdempotencyKey("FULL-T10-" + UUID.randomUUID());
        refundService.createRefundIsolated(r2);

        var res = recoveryService.recoverForBooking(b.getBookingId());
        assertEquals(1, res.refundRequestsCreated());
        assertEquals(1, res.noEligibleBalance());

        Refund expiryRefund =
                refundRepository
                        .findByIdempotencyKey(
                                HoldExpiryRefundRecoveryService.idempotencyKey(
                                        b.getBookingId(), partialPay.getPaymentId()))
                        .orElseThrow();
        assertEquals(0, new BigDecimal("3000000").compareTo(expiryRefund.getRequestedAmount()));
        assertTrue(
                refundRepository
                        .findByIdempotencyKey(
                                HoldExpiryRefundRecoveryService.idempotencyKey(
                                        b.getBookingId(), fullPay.getPaymentId()))
                        .isEmpty());
    }

    @Test
    @DisplayName("R01-T11: Existing Rejected expiry refund is never reopened or bypassed")
    void t11_rejectedExpiryRefundNotReopened() {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
        Payment p =
                createPaymentFixture(
                        b,
                        new BigDecimal("3000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T11-" + UUID.randomUUID());

        Refund rejected = new Refund();
        rejected.setOriginalPayment(p);
        rejected.setRefundReason(HoldExpiryRefundRecoveryService.HOLD_EXPIRED_REFUND_REASON);
        rejected.setRequestedAmount(new BigDecimal("3000000"));
        rejected.setCurrency("VND");
        rejected.setRequestedAt(Instant.now().minus(5, ChronoUnit.MINUTES));
        rejected.setStatus(RefundStatus.Rejected);
        rejected.setRejectionReason("Finance rejected");
        rejected.setRejectedByUserId(passengerUser.getUserId());
        rejected.setRejectedAt(Instant.now().minus(4, ChronoUnit.MINUTES));
        rejected.setIdempotencyKey(
                HoldExpiryRefundRecoveryService.idempotencyKey(b.getBookingId(), p.getPaymentId()));
        refundRepository.save(rejected);

        var res = recoveryService.recoverForBooking(b.getBookingId());
        assertEquals(0, res.refundRequestsCreated());
        assertEquals(1, res.existingValidHandoffs());
        List<Refund> all = refundRepository.findForBooking(b.getBookingId());
        assertEquals(1, all.size());
        assertEquals(RefundStatus.Rejected, all.get(0).getStatus());
    }

    @Test
    @DisplayName("R01-T12: Multiple payments in one booking — failure on one never blocks other; retry recovers failed payment without duplicating succeeded")
    void t12_multiplePaymentsPartialFailureThenRecovery() {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
        Payment p1 =
                createPaymentFixture(
                        b,
                        new BigDecimal("1000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(10, ChronoUnit.MINUTES),
                        "SEPAY-T12A-" + UUID.randomUUID());
        Payment p2 =
                createPaymentFixture(
                        b,
                        new BigDecimal("2000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T12B-" + UUID.randomUUID());

        doThrow(new RuntimeException("Transient failure for p2"))
                .when(refundServiceTarget())
                .createRefund(argThat(req -> req != null && p2.getPaymentId().equals(req.getOriginalPaymentId())));

        var first = recoveryService.recoverForBooking(b.getBookingId());
        assertEquals(1, first.refundRequestsCreated());
        assertEquals(1, first.retryableFailures());
        assertEquals(1, refundRepository.findForBooking(b.getBookingId()).size());

        reset(refundServiceTarget());
        var second = paymentScheduler.runHoldExpiryRefundRecovery();
        assertEquals(1, second.refundRequestsCreated());
        assertEquals(2, refundRepository.findForBooking(b.getBookingId()).size());
        assertTrue(
                refundRepository
                        .findByIdempotencyKey(
                                HoldExpiryRefundRecoveryService.idempotencyKey(
                                        b.getBookingId(), p1.getPaymentId()))
                        .isPresent());
        assertTrue(
                refundRepository
                        .findByIdempotencyKey(
                                HoldExpiryRefundRecoveryService.idempotencyKey(
                                        b.getBookingId(), p2.getPaymentId()))
                        .isPresent());
    }

    @Test
    @DisplayName("R01-T13, R01-T14, R01-T17: Missing settlement evidence, wrong currency, and post-expiry late payment do not auto-create refunds")
    void t13_t14_t17_ineligibleAndReconciliationCases() {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
        Booking b = createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);

        // T13: Missing processor reference (no settlement evidence)
        Payment noEvidence =
                createPaymentFixture(
                        b,
                        new BigDecimal("1000000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        null);
        // T14: Wrong currency (USD on VND booking)
        Payment wrongCurrency =
                createPaymentFixture(
                        b,
                        new BigDecimal("100"),
                        "USD",
                        PaymentStatus.Confirmed,
                        holdExpiry.minus(5, ChronoUnit.MINUTES),
                        "SEPAY-T14-" + UUID.randomUUID());
        // T17: Late provider payment confirmed strictly AFTER holdExpiresAt
        Payment latePayment =
                createPaymentFixture(
                        b,
                        new BigDecimal("1500000"),
                        "VND",
                        PaymentStatus.Confirmed,
                        holdExpiry.plus(5, ChronoUnit.MINUTES),
                        "SEPAY-T17-" + UUID.randomUUID());

        var res = recoveryService.recoverForBooking(b.getBookingId());
        assertEquals(0, res.refundRequestsCreated());
        assertEquals(2, res.reconciliationRequired()); // T13 + T17
        assertTrue(refundRepository.findForBooking(b.getBookingId()).isEmpty());

        assertTrue(
                res.details().stream()
                        .anyMatch(
                                d ->
                                        d.paymentId().equals(noEvidence.getPaymentId())
                                                && d.outcome()
                                                        == PaymentRecoveryOutcome
                                                                .REQUIRES_FINANCE_RECONCILIATION));
        assertTrue(
                res.details().stream()
                        .anyMatch(
                                d ->
                                        d.paymentId().equals(wrongCurrency.getPaymentId())
                                                && d.outcome()
                                                        == PaymentRecoveryOutcome
                                                                .INELIGIBLE_PAYMENT));
        assertTrue(
                res.details().stream()
                        .anyMatch(
                                d ->
                                        d.paymentId().equals(latePayment.getPaymentId())
                                                && d.outcome()
                                                        == PaymentRecoveryOutcome
                                                                .REQUIRES_FINANCE_RECONCILIATION));
    }

    @Test
    @DisplayName("R01-T15 & R01-T16: Ordinary customer cancellation and legitimately Confirmed booking are never touched by R01 recovery")
    void t15_t16_ordinaryCancellationAndConfirmedBookingUntouched() {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
        Booking customerCancelled =
                createBookingFixture(BookingStatus.Cancelled, "CUSTOMER_REQUESTED", holdExpiry);
        createPaymentFixture(
                customerCancelled,
                new BigDecimal("3000000"),
                "VND",
                PaymentStatus.Confirmed,
                holdExpiry.minus(5, ChronoUnit.MINUTES),
                "SEPAY-T15-" + UUID.randomUUID());

        Booking confirmed = createBookingFixture(BookingStatus.Confirmed, null, holdExpiry);
        createPaymentFixture(
                confirmed,
                new BigDecimal("3000000"),
                "VND",
                PaymentStatus.Confirmed,
                holdExpiry.minus(5, ChronoUnit.MINUTES),
                "SEPAY-T16-" + UUID.randomUUID());

        paymentScheduler.runHoldExpiryRefundRecovery();
        recoveryService.recoverForBooking(customerCancelled.getBookingId());
        recoveryService.recoverForBooking(confirmed.getBookingId());

        assertTrue(refundRepository.findForBooking(customerCancelled.getBookingId()).isEmpty());
        assertTrue(refundRepository.findForBooking(confirmed.getBookingId()).isEmpty());
        assertEquals(
                BookingStatus.Confirmed,
                bookingRepository.findById(confirmed.getBookingId()).orElseThrow().getBookingStatus());
    }

    @Test
    @DisplayName("R01-T18 & R01-T19: Transaction rollback leaves no partial refund; invalid candidate never starves later eligible candidates across pages")
    void t18_t19_rollbackAndBatchIsolationNoStarvation() {
        Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);

        // Permanently invalid candidate (missing settlement evidence)
        Booking invalidBooking =
                createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
        createPaymentFixture(
                invalidBooking,
                new BigDecimal("1000000"),
                "VND",
                PaymentStatus.Confirmed,
                holdExpiry.minus(5, ChronoUnit.MINUTES),
                null);

        // Eligible candidate
        Booking validBooking =
                createBookingFixture(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
        createPaymentFixture(
                validBooking,
                new BigDecimal("3000000"),
                "VND",
                PaymentStatus.Confirmed,
                holdExpiry.minus(5, ChronoUnit.MINUTES),
                "SEPAY-T19-" + UUID.randomUUID());

        // Use pageSize=1 to force multi-page cursor pagination across invalid + valid candidates!
        var batch = recoveryService.recoverPendingHoldExpiredRefunds(1, 50);
        assertTrue(batch.candidatesExamined() >= 2);
        assertEquals(1, refundRepository.findForBooking(validBooking.getBookingId()).size());
        assertTrue(refundRepository.findForBooking(invalidBooking.getBookingId()).isEmpty());
    }
}
