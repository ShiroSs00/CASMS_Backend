package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.request.BookingContractAcceptRequest;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.request.RefundApproveRequest;
import com.casms.payment.dto.request.RefundCompleteRequest;
import com.casms.payment.dto.request.RefundCreateRequest;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.InstallmentStatus;
import com.casms.payment.enums.InstallmentType;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.payment.service.BookingPaymentBalanceHelper;
import com.casms.payment.service.RefundService;
import com.casms.scheduler.PaymentScheduler;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.ShipOperationalProfile;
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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * MF3-B01-R01 live PostgreSQL integration tests for PO decision B01-DEC-EXPIRED-PAID (Option A):
 * B01-R01-T01 through B01-R01-T10.
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest(properties = "casms.booking.cancellation-workflow.enabled=true")
@ActiveProfiles("test")
class HoldExpiryPaidRefundB01R01PostgresIntegrationTest {

    @Autowired private BookingService bookingService;
    @Autowired private PaymentScheduler paymentScheduler;
    @Autowired private RefundService refundService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingContractRepository bookingContractRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private CabinAssignmentRepository cabinAssignmentRepository;
    @Autowired private InstallmentRepository installmentRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PassengerRepository passengerRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CabinRepository cabinRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private TransactionTemplate txTemplate;

    private record Env(Cruise cruise, Cabin cabin1, User owner, User fin1) {}

    private User createUser(String prefix, Role role) {
        String uid = UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(prefix + "_" + uid);
        u.setEmail(prefix + "_" + uid + "@casms.test");
        u.setPasswordHash("x");
        u.setRoles(EnumSet.of(role));
        u.setStatus(UserStatus.ACTIVE);
        return userRepository.saveAndFlush(u);
    }

    private Env createEnv(String tag) {
        String uid = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Ship ship = new Ship();
        ship.setShipCode("R01-" + tag + "-" + uid);
        ship.setShipName("R01 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new ShipOperationalProfile(
                null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                "MF3R01-" + UUID.randomUUID(), "Registry",
                LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                null, null, null));
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(4);
        deck.setDeckName("Deck 4");
        deck.setServiceLevel(false);
        deck = deckRepository.saveAndFlush(deck);

        Cabin c1 = new Cabin();
        c1.setShip(ship);
        c1.setDeck(deck);
        c1.setCabinNumber("R401");
        c1.setCabinType(CabinType.BALCONY);
        c1.setCapacity(2);
        c1.setStatus(CabinStatus.AVAILABLE);
        c1 = cabinRepository.saveAndFlush(c1);

        var ports = portRepository.findAll().stream()
                .filter(p -> "VN".equalsIgnoreCase(p.getCountryCode()) && p.getTimeZoneId() != null)
                .toList();
        Port dep = ports.getFirst();
        if (dep.getStatus() != PortStatus.ACTIVE) {
            dep.setStatus(PortStatus.ACTIVE);
            dep = portRepository.saveAndFlush(dep);
        }
        Port ret = ports.size() > 1 ? ports.get(1) : dep;

        Cruise cruise = new Cruise();
        cruise.setShip(ship);
        cruise.setCruiseCode("R01C-" + uid);
        cruise.setCruiseName("R01 Cruise " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(dep);
        cruise.setReturnPort(ret);
        cruise.setDepartureDatetime(Instant.now().plus(7, ChronoUnit.DAYS));
        cruise.setReturnDatetime(Instant.now().plus(10, ChronoUnit.DAYS));
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setSaleCurrency("VND");
        cruise = cruiseRepository.saveAndFlush(cruise);

        return new Env(cruise, c1, createUser("r01_owner", Role.PASSENGER), createUser("r01_fin", Role.FINANCE_OFFICER));
    }

    private record Fixture(Booking booking, BookingPassenger bp, CabinAssignment ca, Installment inst) {}

    private Fixture createDraftBooking(Env env, BookingStatus status, BookingContractStatus contractStatus, Instant holdExpiresAt, long fareVnd) {
        String uid = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Booking b = new Booking();
        b.setCruise(env.cruise());
        b.setBookedByUser(env.owner());
        b.setBookingReference("BK-R01-" + uid);
        b.setBookingStatus(status);
        if (status == BookingStatus.Confirmed) b.setConfirmedAt(Instant.now());
        b.setCurrency("VND");
        b.setAgreedFareAmount(BigDecimal.valueOf(fareVnd));
        b.setRequiredDepositAmount(BigDecimal.valueOf(fareVnd));
        b.setHoldExpiresAt(holdExpiresAt);
        b = bookingRepository.saveAndFlush(b);

        BookingContract c = new BookingContract();
        c.setBooking(b);
        c.setContractReference("CTR-R01-" + uid);
        c.setDocumentReference("DOC-R01-" + uid);
        c.setStatus(contractStatus);
        if (contractStatus == BookingContractStatus.Accepted) c.setAcceptedAt(Instant.now());
        bookingContractRepository.saveAndFlush(c);

        Passenger p = new Passenger();
        p.setFullName("R01 Guest " + uid);
        p.setEmail("r01_" + uid.toLowerCase() + "@casms.test");
        p.setPhoneNumber("+8490" + java.util.concurrent.ThreadLocalRandom.current().nextInt(1000000, 9999999));
        p.setDateOfBirth(LocalDate.of(1992, 5, 10));
        p.setNationality("VN");
        p = passengerRepository.saveAndFlush(p);

        BookingPassenger bp = new BookingPassenger();
        bp.setBooking(b);
        bp.setPassenger(p);
        bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        bp.setCabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN);
        bp = bookingPassengerRepository.saveAndFlush(bp);

        CabinAssignment ca = new CabinAssignment();
        ca.setBookingPassenger(bp);
        ca.setCabin(env.cabin1());
        ca.setValidFrom(Instant.now());
        ca.setAssignedByUser(env.owner());
        ca.setChangeReason("R01 hold");
        ca = cabinAssignmentRepository.saveAndFlush(ca);

        Installment inst = new Installment();
        inst.setBooking(b);
        inst.setSequenceNo(1);
        inst.setInstallmentType(InstallmentType.Deposit);
        inst.setRequiredAmount(BigDecimal.valueOf(fareVnd));
        inst.setCurrency("VND");
        inst.setDueAt(holdExpiresAt);
        inst.setStatus(InstallmentStatus.Scheduled);
        inst = installmentRepository.saveAndFlush(inst);

        return new Fixture(b, bp, ca, inst);
    }

    private Payment createVerifiedPayment(Booking b, long amountVnd, String receiptRef) {
        Payment p = new Payment();
        p.setBooking(b);
        p.setPaymentMethod(PaymentMethod.Cash);
        p.setOperationType(PaymentOperationType.Collect);
        p.setStatus(PaymentStatus.Confirmed);
        p.setRequestedAmount(BigDecimal.valueOf(amountVnd));
        p.setConfirmedAmount(BigDecimal.valueOf(amountVnd));
        p.setCurrency("VND");
        p.setRequestedAt(Instant.now().minus(2, ChronoUnit.HOURS));
        p.setConfirmedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        p.setInternalReceiptReference(receiptRef);
        p.setIdempotencyKey("R01-PAY-" + UUID.randomUUID());
        return paymentRepository.saveAndFlush(p);
    }

    @Test
    void b01R01_T01_T05_T10_paidExpiredDraftCancelsReleasesCabinCreatesRefundAndFinanceCompletes() {
        Env env = createEnv("T01");
        Fixture fx = createDraftBooking(
                env, BookingStatus.Draft, BookingContractStatus.Draft,
                Instant.now().minus(5, ChronoUnit.MINUTES), 5_000_000);
        Payment pay = createVerifiedPayment(fx.booking(), 5_000_000, "RCPT-R01-T01");

        // Run actual PaymentScheduler.runScan()
        paymentScheduler.runScan();

        // B01-R01-T01: Booking Cancelled, payment preserved, cabin released, contract & installment cancelled, Refund.Requested created
        Booking reloaded = bookingRepository.findById(fx.booking().getBookingId()).orElseThrow();
        assertEquals(BookingStatus.Cancelled, reloaded.getBookingStatus());
        assertEquals("HOLD_EXPIRED", reloaded.getCancellationReason());
        assertEquals(BookingPassengerParticipationStatus.Cancelled,
                bookingPassengerRepository.findById(fx.bp().getBookingPassengerId()).orElseThrow().getParticipationStatus());
        assertTrue(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(fx.bp().getBookingPassengerId()).isEmpty());
        assertEquals(BookingContractStatus.Cancelled,
                bookingContractRepository.findByBookingBookingId(fx.booking().getBookingId()).orElseThrow().getStatus());
        assertEquals(InstallmentStatus.Cancelled,
                installmentRepository.findById(fx.inst().getInstallmentId()).orElseThrow().getStatus());

        List<Refund> refunds = refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(pay.getPaymentId());
        assertEquals(1, refunds.size(), "Expected exactly 1 HOLD_EXPIRED refund request");
        Refund r = refunds.getFirst();
        assertEquals(RefundStatus.Requested, r.getStatus());
        assertEquals(0, BigDecimal.valueOf(5_000_000).compareTo(r.getRequestedAmount()));
        assertEquals("HOLD_EXPIRED:" + fx.booking().getBookingId() + ":" + pay.getPaymentId(), r.getIdempotencyKey());

        // B01-R01-T05: Repeated scheduler execution must NOT duplicate refund
        paymentScheduler.runScan();
        assertEquals(1, refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(pay.getPaymentId()).size());

        // Expired cancelled booking cannot be resurrected via acceptContract
        BookingContractAcceptRequest acceptReq = new BookingContractAcceptRequest();
        acceptReq.setDocumentReference("DOC-LATE");
        assertThrows(BusinessException.class, () ->
                bookingService.acceptContract(fx.booking().getBookingId(), acceptReq, new CasmsPrincipal(env.owner(), rolePermissionRepository)));

        // B01-R01-T10: Finance approves & completes refund -> net paid becomes 0, booking remains Cancelled & non-payable
        RefundApproveRequest approveReq = new RefundApproveRequest();
        approveReq.setApprovedAmount(BigDecimal.valueOf(5_000_000));
        refundService.approveRefund(r.getRefundId(), approveReq, env.fin1().getUserId());
        RefundCompleteRequest compReq = new RefundCompleteRequest();
        compReq.setProcessorOrReceiptReference("BANK-R01-T10");
        refundService.completeRefund(r.getRefundId(), compReq);

        UUID bid = fx.booking().getBookingId();
        var summary = txTemplate.execute(st -> BookingPaymentBalanceHelper.summarize(
                bookingRepository.findById(bid).orElseThrow(),
                paymentRepository.findForBookingReadOnly(bid),
                refundRepository.findForBooking(bid),
                Instant.now()));
        assertNotNull(summary);
        assertEquals(0, BigDecimal.valueOf(5_000_000).compareTo(summary.completedRefunds()));
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.verifiedNetPaid()));
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.collectibleOutstanding()));
    }

    @Test
    void b01R01_T02_T03_T04_confirmedPreservedPartialPaymentAndPriorReservationsRespected() {
        Env env = createEnv("T02");

        // B01-R01-T02: Confirmed booking with past holdExpiresAt is NOT cancelled
        Fixture confirmedFx = createDraftBooking(
                env, BookingStatus.Confirmed, BookingContractStatus.Accepted,
                Instant.now().minus(10, ChronoUnit.MINUTES), 5_000_000);
        createVerifiedPayment(confirmedFx.booking(), 5_000_000, "RCPT-R01-CONF");

        // B01-R01-T03 + T04: Draft expired with partial payment 3,000,000 AND prior 1,000,000 refund reservation -> only 2,000,000 requested!
        Fixture partialFx = createDraftBooking(
                env, BookingStatus.Draft, BookingContractStatus.Draft,
                Instant.now().minus(10, ChronoUnit.MINUTES), 5_000_000);
        Payment partialPay = createVerifiedPayment(partialFx.booking(), 3_000_000, "RCPT-R01-PART");
        RefundCreateRequest priorRef = new RefundCreateRequest();
        priorRef.setOriginalPaymentId(partialPay.getPaymentId());
        priorRef.setRequestedAmount(BigDecimal.valueOf(1_000_000));
        priorRef.setCurrency("VND");
        priorRef.setRefundReason("Prior partial refund");
        priorRef.setIdempotencyKey("PRIOR-R01-" + UUID.randomUUID());
        refundService.createRefund(priorRef);

        bookingService.releaseExpiredHolds();

        // Confirmed booking untouched
        assertEquals(BookingStatus.Confirmed, bookingRepository.findById(confirmedFx.booking().getBookingId()).orElseThrow().getBookingStatus());
        assertTrue(refundRepository.findForBooking(confirmedFx.booking().getBookingId()).isEmpty());

        // Partial expired Draft cancelled & refund created ONLY for remaining 2,000,000 VND
        assertEquals(BookingStatus.Cancelled, bookingRepository.findById(partialFx.booking().getBookingId()).orElseThrow().getBookingStatus());
        Refund holdRefund = refundRepository.findByIdempotencyKey("HOLD_EXPIRED:" + partialFx.booking().getBookingId() + ":" + partialPay.getPaymentId())
                .orElseThrow();
        assertEquals(RefundStatus.Requested, holdRefund.getStatus());
        assertEquals(0, BigDecimal.valueOf(2_000_000).compareTo(holdRefund.getRequestedAmount()));
    }
}
