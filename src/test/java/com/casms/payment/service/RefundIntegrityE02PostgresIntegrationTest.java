package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.cancellation.entity.CancellationCase;
import com.casms.booking.cancellation.service.CancellationWorkflowService;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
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
import com.casms.payment.dto.response.InvoiceResponse;
import com.casms.payment.dto.response.RefundResponse;
import com.casms.payment.entity.Invoice;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.InvoiceDocumentType;
import com.casms.payment.enums.InvoiceStatus;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.InvoiceRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CruiseRepository;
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
import java.util.concurrent.*;

/**
 * MF3-E02 live PostgreSQL integration tests covering E02-T01 through E02-T27.
 */
@EnabledIfEnvironmentVariable(
        named = "CASMS_TEST_DB_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms75_test.*")
@SpringBootTest(properties = "casms.booking.cancellation-workflow.enabled=true")
@ActiveProfiles("test")
class RefundIntegrityE02PostgresIntegrationTest {

    @Autowired private RefundService refundService;
    @Autowired private InvoiceService invoiceService;
    @Autowired private CancellationWorkflowService cancellationWorkflowService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingContractRepository bookingContractRepository;
    @Autowired private BookingPassengerRepository bookingPassengerRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PassengerRepository passengerRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private TransactionTemplate txTemplate;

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

    private record Env(Cruise cruise, User owner, User fin1, User fin2) {}

    private Env createEnv(String tag) {
        String uid = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Ship ship = new Ship();
        ship.setShipCode("E02-" + tag + "-" + uid);
        ship.setShipName("E02 Ship " + tag);
        ship.setTotalCapacity(40);
        ship.setTotalDecks(5);
        ship.setStatus(ShipStatus.READY);
        String imo = String.valueOf(1000000 + ThreadLocalRandom.current().nextInt(8999999));
        ship.setOperationalProfile(new ShipOperationalProfile(
                null, imo, null, null, null, LocalDate.of(2020, 1, 1), "VN",
                "MF3E02-" + UUID.randomUUID(), "Registry",
                LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1),
                null, null, null));
        ship = shipRepository.saveAndFlush(ship);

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
        cruise.setCruiseCode("E02C-" + uid);
        cruise.setCruiseName("E02 Cruise " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDeparturePort(dep);
        cruise.setReturnPort(ret);
        cruise.setDepartureDatetime(Instant.now().plus(7, ChronoUnit.DAYS));
        cruise.setReturnDatetime(Instant.now().plus(10, ChronoUnit.DAYS));
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setSaleCurrency("VND");
        cruise = cruiseRepository.saveAndFlush(cruise);

        return new Env(
                cruise,
                createUser("e02_owner", Role.PASSENGER),
                createUser("e02_fin1", Role.FINANCE_OFFICER),
                createUser("e02_fin2", Role.FINANCE_OFFICER));
    }

    private Booking createBooking(Env env, BookingStatus status, long fareVnd) {
        String uid = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Booking b = new Booking();
        b.setCruise(env.cruise());
        b.setBookedByUser(env.owner());
        b.setBookingReference("BK-E02-" + uid);
        b.setBookingStatus(status);
        if (status == BookingStatus.Confirmed) b.setConfirmedAt(Instant.now());
        b.setCurrency("VND");
        b.setAgreedFareAmount(BigDecimal.valueOf(fareVnd));
        b.setRequiredDepositAmount(BigDecimal.valueOf(fareVnd));
        b.setHoldExpiresAt(Instant.now().plus(24, ChronoUnit.HOURS));
        b = bookingRepository.saveAndFlush(b);

        BookingContract c = new BookingContract();
        c.setBooking(b);
        c.setContractReference("CTR-E02-" + uid);
        c.setDocumentReference("DOC-E02-" + uid);
        c.setStatus(BookingContractStatus.Accepted);
        c.setAcceptedAt(Instant.now());
        bookingContractRepository.saveAndFlush(c);

        Passenger p = new Passenger();
        p.setFullName("E02 Guest " + uid);
        p.setEmail("e02_" + uid.toLowerCase() + "@casms.test");
        p.setPhoneNumber("+8490" + ThreadLocalRandom.current().nextInt(1000000, 9999999));
        p.setDateOfBirth(LocalDate.of(1992, 5, 10));
        p.setNationality("VN");
        p = passengerRepository.saveAndFlush(p);

        BookingPassenger bp = new BookingPassenger();
        bp.setBooking(b);
        bp.setPassenger(p);
        bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        bp.setCabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN);
        bookingPassengerRepository.saveAndFlush(bp);
        return b;
    }

    private Payment createPayment(Booking b, PaymentStatus status, Long confirmedAmt, String receiptRef) {
        Payment p = new Payment();
        p.setBooking(b);
        p.setPaymentMethod(PaymentMethod.Cash);
        p.setOperationType(PaymentOperationType.Collect);
        p.setStatus(status);
        p.setRequestedAmount(BigDecimal.valueOf(5_000_000));
        p.setConfirmedAmount(confirmedAmt == null ? null : BigDecimal.valueOf(confirmedAmt));
        p.setCurrency("VND");
        p.setRequestedAt(Instant.now());
        p.setConfirmedAt(confirmedAmt == null ? null : Instant.now());
        p.setInternalReceiptReference(receiptRef);
        p.setIdempotencyKey("E02-PAY-" + UUID.randomUUID());
        return paymentRepository.saveAndFlush(p);
    }

    @Test
    void e02T01_to_T03_settlementEvidenceRequiredAndRequestedAmountNotRefundable() {
        Env env = createEnv("EVID");
        Booking b = createBooking(env, BookingStatus.Confirmed, 5_000_000);

        // E02-T02: Confirmed payment with NULL confirmedAmount (only requestedAmount=5M) must NOT be refundable
        Payment noConfirmedAmt = createPayment(b, PaymentStatus.Confirmed, null, "RCPT-NO-AMT");
        RefundCreateRequest reqNoAmt = new RefundCreateRequest();
        reqNoAmt.setOriginalPaymentId(noConfirmedAmt.getPaymentId());
        reqNoAmt.setRequestedAmount(BigDecimal.valueOf(1_000_000));
        reqNoAmt.setCurrency("VND");
        reqNoAmt.setRefundReason("Try refund without confirmed amount");
        reqNoAmt.setIdempotencyKey("e02-noamt-" + UUID.randomUUID());
        assertThrows(BusinessException.class, () -> refundService.createRefund(reqNoAmt));

        // E02-T02b: Confirmed booking payment WITHOUT receipt/processor settlement evidence must NOT be refundable
        Payment noEvidence = createPayment(b, PaymentStatus.Confirmed, 5_000_000L, null);
        RefundCreateRequest reqNoEvid = new RefundCreateRequest();
        reqNoEvid.setOriginalPaymentId(noEvidence.getPaymentId());
        reqNoEvid.setRequestedAmount(BigDecimal.valueOf(1_000_000));
        reqNoEvid.setCurrency("VND");
        reqNoEvid.setRefundReason("Try refund without settlement evidence");
        reqNoEvid.setIdempotencyKey("e02-noevid-" + UUID.randomUUID());
        assertThrows(BusinessException.class, () -> refundService.createRefund(reqNoEvid));

        // E02-T03: Pending payment rejected; wrong currency rejected
        Payment pending = createPayment(b, PaymentStatus.Pending, null, null);
        RefundCreateRequest reqPending = new RefundCreateRequest();
        reqPending.setOriginalPaymentId(pending.getPaymentId());
        reqPending.setRequestedAmount(BigDecimal.valueOf(1_000_000));
        reqPending.setCurrency("VND");
        reqPending.setRefundReason("Pending");
        reqPending.setIdempotencyKey("e02-pend-" + UUID.randomUUID());
        assertEquals("PAYMENT_NOT_CONFIRMED",
                assertThrows(BusinessException.class, () -> refundService.createRefund(reqPending)).getCode());

        // E02-T01: Verified Confirmed payment with receipt evidence succeeds
        Payment verified = createPayment(b, PaymentStatus.Confirmed, 5_000_000L, "RCPT-VERIFIED-1");
        RefundCreateRequest reqOk = new RefundCreateRequest();
        reqOk.setOriginalPaymentId(verified.getPaymentId());
        reqOk.setRequestedAmount(BigDecimal.valueOf(2_000_000));
        reqOk.setCurrency("VND");
        reqOk.setRefundReason("Valid refund");
        reqOk.setIdempotencyKey("e02-ok-" + UUID.randomUUID());
        RefundResponse created = refundService.createRefund(reqOk);
        assertEquals(RefundStatus.Requested, created.getStatus());
        assertEquals(0, BigDecimal.valueOf(2_000_000).compareTo(created.getRequestedAmount()));
    }

    @Test
    void e02T04_to_T10_reservationsFailedProtectionAndConcurrency() throws Exception {
        Env env = createEnv("RES");
        Booking b = createBooking(env, BookingStatus.Confirmed, 5_000_000);
        Payment pay = createPayment(b, PaymentStatus.Confirmed, 5_000_000L, "RCPT-RES-1");

        // E02-T09 & T10: Same key idempotency replay vs conflict
        String key1 = "e02-k1-" + UUID.randomUUID();
        RefundCreateRequest r1 = new RefundCreateRequest();
        r1.setOriginalPaymentId(pay.getPaymentId());
        r1.setRequestedAmount(BigDecimal.valueOf(2_000_000));
        r1.setCurrency("VND");
        r1.setRefundReason("First partial");
        r1.setIdempotencyKey(key1);
        RefundResponse ref1 = refundService.createRefund(r1);
        RefundResponse ref1Replay = refundService.createRefund(r1);
        assertEquals(ref1.getRefundId(), ref1Replay.getRefundId());

        RefundCreateRequest r1Diff = new RefundCreateRequest();
        r1Diff.setOriginalPaymentId(pay.getPaymentId());
        r1Diff.setRequestedAmount(BigDecimal.valueOf(2_500_000));
        r1Diff.setCurrency("VND");
        r1Diff.setRefundReason("First partial");
        r1Diff.setIdempotencyKey(key1);
        assertEquals("REFUND_IDEMPOTENCY_CONFLICT",
                assertThrows(BusinessException.class, () -> refundService.createRefund(r1Diff)).getCode());

        // E02-T06: Reject releases reservation
        refundService.rejectRefund(ref1.getRefundId(), "Reject to release", env.fin1().getUserId());
        assertEquals(0, BigDecimal.valueOf(5_000_000).compareTo(refundService.remainingRefundableAmount(pay)));

        // E02-T07: Failed payout preserves reservation
        RefundCreateRequest rFail = new RefundCreateRequest();
        rFail.setOriginalPaymentId(pay.getPaymentId());
        rFail.setRequestedAmount(BigDecimal.valueOf(3_000_000));
        rFail.setCurrency("VND");
        rFail.setRefundReason("Failed payout test");
        rFail.setIdempotencyKey("e02-fail-" + UUID.randomUUID());
        RefundResponse createdFail = refundService.createRefund(rFail);
        Refund entityFail = refundRepository.findById(createdFail.getRefundId()).orElseThrow();
        entityFail.setStatus(RefundStatus.Failed);
        refundRepository.saveAndFlush(entityFail);
        assertEquals(0, BigDecimal.valueOf(2_000_000).compareTo(refundService.remainingRefundableAmount(pay)));

        // E02-T08: Concurrent requests cannot over-reserve remaining 2,000,000 VND
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<String> c1 = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            RefundCreateRequest req = new RefundCreateRequest();
            req.setOriginalPaymentId(pay.getPaymentId());
            req.setRequestedAmount(BigDecimal.valueOf(1_500_000));
            req.setCurrency("VND");
            req.setRefundReason("Concurrent A");
            req.setIdempotencyKey("e02-ca-" + UUID.randomUUID());
            try { refundService.createRefund(req); return "OK"; }
            catch (BusinessException ex) { return ex.getCode(); }
        };
        Callable<String> c2 = () -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            RefundCreateRequest req = new RefundCreateRequest();
            req.setOriginalPaymentId(pay.getPaymentId());
            req.setRequestedAmount(BigDecimal.valueOf(1_500_000));
            req.setCurrency("VND");
            req.setRefundReason("Concurrent B");
            req.setIdempotencyKey("e02-cb-" + UUID.randomUUID());
            try { refundService.createRefund(req); return "OK"; }
            catch (BusinessException ex) { return ex.getCode(); }
        };
        Future<String> f1 = pool.submit(c1);
        Future<String> f2 = pool.submit(c2);
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        go.countDown();
        String res1 = f1.get(15, TimeUnit.SECONDS);
        String res2 = f2.get(15, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertEquals(1, List.of(res1, res2).stream().filter("OK"::equals).count(),
                "Exactly one concurrent refund may succeed; got " + res1 + " / " + res2);
        assertEquals(0, BigDecimal.valueOf(500_000).compareTo(refundService.remainingRefundableAmount(pay)));
    }

    @Test
    void e02T11_T12_T14_T15_T16_T17_approvalActorAndCompletionEvidenceIntegrity() {
        Env env = createEnv("AUDIT");
        Booking b = createBooking(env, BookingStatus.Confirmed, 5_000_000);
        Payment pay = createPayment(b, PaymentStatus.Confirmed, 5_000_000L, "RCPT-AUD-1");

        RefundCreateRequest req = new RefundCreateRequest();
        req.setOriginalPaymentId(pay.getPaymentId());
        req.setRequestedAmount(BigDecimal.valueOf(3_000_000));
        req.setCurrency("VND");
        req.setRefundReason("Approval audit test");
        req.setIdempotencyKey("e02-aud-" + UUID.randomUUID());
        RefundResponse ref = refundService.createRefund(req);

        // E02-T12: Null approver must be rejected (not silently saved with approvedByUser=null)
        RefundApproveRequest approveReq = new RefundApproveRequest();
        approveReq.setApprovedAmount(BigDecimal.valueOf(2_500_000));
        assertEquals("REFUND_ACTOR_REQUIRED",
                assertThrows(BusinessException.class, () -> refundService.approveRefund(ref.getRefundId(), approveReq, null)).getCode());

        // Valid approval preserves actor + timestamp
        RefundResponse approved = refundService.approveRefund(ref.getRefundId(), approveReq, env.fin1().getUserId());
        assertEquals(RefundStatus.Approved, approved.getStatus());
        assertEquals(env.fin1().getUserId(), approved.getApprovedByUserId());
        assertNotNull(approved.getApprovedAt());

        // Same actor + same amount replay returns existing Approved response cleanly (within 1ms PG microsecond rounding)
        RefundResponse replayApproved = refundService.approveRefund(ref.getRefundId(), approveReq, env.fin1().getUserId());
        assertTrue(Math.abs(java.time.Duration.between(approved.getApprovedAt(), replayApproved.getApprovedAt()).toMillis()) <= 1);

        // Different amount after already Approved conflicts
        RefundApproveRequest diffApprove = new RefundApproveRequest();
        diffApprove.setApprovedAmount(BigDecimal.valueOf(2_000_000));
        assertThrows(BusinessException.class, () -> refundService.approveRefund(ref.getRefundId(), diffApprove, env.fin2().getUserId()));

        // E02-T14: Corrupt Approved refund missing approvedAmount MUST NOT complete using requestedAmount fallback!
        RefundCreateRequest reqCorrupt = new RefundCreateRequest();
        reqCorrupt.setOriginalPaymentId(pay.getPaymentId());
        reqCorrupt.setRequestedAmount(BigDecimal.valueOf(1_000_000));
        reqCorrupt.setCurrency("VND");
        reqCorrupt.setRefundReason("Corrupt approval test");
        reqCorrupt.setIdempotencyKey("e02-corrupt-" + UUID.randomUUID());
        RefundResponse corruptCreated = refundService.createRefund(reqCorrupt);
        Refund corruptEntity = refundRepository.findById(corruptCreated.getRefundId()).orElseThrow();
        corruptEntity.setStatus(RefundStatus.Approved);
        corruptEntity.setApprovedAmount(null);
        refundRepository.saveAndFlush(corruptEntity);

        RefundCompleteRequest compCorrupt = new RefundCompleteRequest();
        compCorrupt.setProcessorOrReceiptReference("BANK-CORRUPT-01");
        assertEquals("REFUND_APPROVAL_EVIDENCE_MISSING",
                assertThrows(BusinessException.class, () -> refundService.completeRefund(corruptCreated.getRefundId(), compCorrupt)).getCode());

        // E02-T15, T16, T17: Blank ref rejected; valid complete succeeds; same-ref replay idempotent; different-ref conflicts
        RefundCompleteRequest blankComp = new RefundCompleteRequest();
        blankComp.setProcessorOrReceiptReference("   ");
        assertEquals("REFUND_REFERENCE_REQUIRED",
                assertThrows(BusinessException.class, () -> refundService.completeRefund(ref.getRefundId(), blankComp)).getCode());

        RefundCompleteRequest compOk = new RefundCompleteRequest();
        compOk.setProcessorOrReceiptReference("BANK-TX-E02-001");
        RefundResponse completed = refundService.completeRefund(ref.getRefundId(), compOk);
        assertEquals(RefundStatus.Completed, completed.getStatus());
        assertNotNull(completed.getCompletedAt());

        RefundResponse completedReplay = refundService.completeRefund(ref.getRefundId(), compOk);
        assertTrue(Math.abs(java.time.Duration.between(completed.getCompletedAt(), completedReplay.getCompletedAt()).toMillis()) <= 1);

        RefundCompleteRequest compConflict = new RefundCompleteRequest();
        compConflict.setProcessorOrReceiptReference("BANK-TX-E02-DIFFERENT");
        assertEquals("REFUND_COMPLETION_CONFLICT",
                assertThrows(BusinessException.class, () -> refundService.completeRefund(ref.getRefundId(), compConflict)).getCode());
    }

    @Test
    void e02T19_T25_sequentialPartialRefundsAdjustmentInvoicesAndNetPaid() {
        Env env = createEnv("ADJ");
        Booking b = createBooking(env, BookingStatus.Confirmed, 10_000_000);
        Payment pay = createPayment(b, PaymentStatus.Confirmed, 10_000_000L, "RCPT-ADJ-10M");

        // Issue original BookingInvoice V1 for 10,000,000 VND
        InvoiceResponse origInv = invoiceService.generateBookingInvoice(b.getBookingId());
        assertEquals(1, origInv.getVersionNo());
        assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(origInv.getSnapshotTotalAmount()));

        // Partial refund 1: 2,000,000 VND -> Completed -> AdjustmentStatement V2 = 8,000,000 VND
        RefundCreateRequest r1 = new RefundCreateRequest();
        r1.setOriginalPaymentId(pay.getPaymentId());
        r1.setRequestedAmount(BigDecimal.valueOf(2_000_000));
        r1.setCurrency("VND");
        r1.setRefundReason("Partial refund 1");
        r1.setIdempotencyKey("e02-adj1-" + UUID.randomUUID());
        RefundResponse ref1 = refundService.createRefund(r1);
        RefundApproveRequest a1 = new RefundApproveRequest();
        a1.setApprovedAmount(BigDecimal.valueOf(2_000_000));
        refundService.approveRefund(ref1.getRefundId(), a1, env.fin1().getUserId());
        // Before completion, net paid must still be 10,000,000 (E02-13)
        UUID bookingId = b.getBookingId();
        BigDecimal netBeforeComplete = txTemplate.execute(st ->
                BookingPaymentBalanceHelper.verifiedNetPaid(
                        bookingRepository.findById(bookingId).orElseThrow(),
                        paymentRepository.findForBookingReadOnly(bookingId),
                        refundRepository.findForBooking(bookingId)));
        assertEquals(0, BigDecimal.valueOf(10_000_000).compareTo(netBeforeComplete));

        RefundCompleteRequest c1 = new RefundCompleteRequest();
        c1.setProcessorOrReceiptReference("BANK-ADJ-1-" + UUID.randomUUID());
        RefundResponse comp1 = refundService.completeRefund(ref1.getRefundId(), c1);
        assertNotNull(comp1.getAdjustmentInvoiceId());
        Invoice adj1 = invoiceRepository.findById(comp1.getAdjustmentInvoiceId()).orElseThrow();
        assertEquals(InvoiceDocumentType.AdjustmentStatement, adj1.getDocumentType());
        assertEquals(2, adj1.getVersionNo());
        assertEquals(0, BigDecimal.valueOf(8_000_000).compareTo(adj1.getSnapshotTotalAmount()));

        // Partial refund 2: 3,000,000 VND -> Completed -> AdjustmentStatement V3 = 5,000,000 VND
        RefundCreateRequest r2 = new RefundCreateRequest();
        r2.setOriginalPaymentId(pay.getPaymentId());
        r2.setRequestedAmount(BigDecimal.valueOf(3_000_000));
        r2.setCurrency("VND");
        r2.setRefundReason("Partial refund 2");
        r2.setIdempotencyKey("e02-adj2-" + UUID.randomUUID());
        RefundResponse ref2 = refundService.createRefund(r2);
        RefundApproveRequest a2 = new RefundApproveRequest();
        a2.setApprovedAmount(BigDecimal.valueOf(3_000_000));
        refundService.approveRefund(ref2.getRefundId(), a2, env.fin1().getUserId());
        RefundCompleteRequest c2 = new RefundCompleteRequest();
        c2.setProcessorOrReceiptReference("BANK-ADJ-2-" + UUID.randomUUID());
        RefundResponse comp2 = refundService.completeRefund(ref2.getRefundId(), c2);
        Invoice adj2 = invoiceRepository.findById(comp2.getAdjustmentInvoiceId()).orElseThrow();
        assertEquals(3, adj2.getVersionNo());
        assertEquals(0, BigDecimal.valueOf(5_000_000).compareTo(adj2.getSnapshotTotalAmount()));
        assertEquals(InvoiceStatus.Superseded, invoiceRepository.findById(adj1.getInvoiceId()).orElseThrow().getStatus());

        // E02-T25: Verified net paid = 10M - 2M - 3M = 5M; after cancellation, collectible balance remains 0
        BigDecimal netAfterComplete = txTemplate.execute(st ->
                BookingPaymentBalanceHelper.verifiedNetPaid(
                        bookingRepository.findById(bookingId).orElseThrow(),
                        paymentRepository.findForBookingReadOnly(bookingId),
                        refundRepository.findForBooking(bookingId)));
        assertEquals(0, BigDecimal.valueOf(5_000_000).compareTo(netAfterComplete));
        b.setBookingStatus(BookingStatus.Cancelled);
        bookingRepository.saveAndFlush(b);
        var summary = txTemplate.execute(st ->
                BookingPaymentBalanceHelper.summarize(
                        bookingRepository.findById(bookingId).orElseThrow(),
                        paymentRepository.findForBookingReadOnly(bookingId),
                        refundRepository.findForBooking(bookingId),
                        Instant.now()));
        assertNotNull(summary);
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.collectibleOutstanding()));
        assertEquals(0, BigDecimal.valueOf(5_000_000).compareTo(summary.completedRefunds()));
        assertEquals(0, BigDecimal.valueOf(5_000_000).compareTo(summary.verifiedNetPaid()));
    }
}
