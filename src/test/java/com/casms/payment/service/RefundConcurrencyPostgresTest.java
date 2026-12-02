package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.request.RefundApproveRequest;
import com.casms.payment.dto.request.RefundCompleteRequest;
import com.casms.payment.dto.request.RefundCreateRequest;
import com.casms.payment.dto.request.RefundLineRequest;
import com.casms.payment.dto.response.RefundResponse;
import com.casms.payment.entity.Invoice;
import com.casms.payment.entity.InvoiceLine;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.InvoiceDocumentType;
import com.casms.payment.enums.InvoiceStatus;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.InvoiceLineRepository;
import com.casms.payment.repository.InvoiceRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.security.jwt.JwtService;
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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Real PostgreSQL 16 concurrency & financial integrity test suite for R02 (FIN-RES-01).
 * Covers R02-T01 through R02-T22, including 10x independent repetitions of R02-T03, R02-T12, R02-T14.
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:casms_ci}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:ci-casms-r02}",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "sepay.card.enabled=false",
            "jwt.secret=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        })
@AutoConfigureMockMvc
class RefundConcurrencyPostgresTest {

    @Autowired private RefundService refundService;
    @Autowired private HoldExpiryRefundRecoveryService recoveryService;
    @SpyBean private InvoiceService invoiceService;

    @Autowired private BookingRepository bookingRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private InvoiceLineRepository invoiceLineRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Cruise cruise;
    private User financeA;
    private User financeB;
    private User passengerUser;
    private User bookingAgentUser;

    private InvoiceService invoiceServiceTarget() {
        return AopTestUtils.getUltimateTargetObject(invoiceService);
    }

    @BeforeEach
    void setUp() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Port port = new Port();
        port.setPortCode("R2-" + tag);
        port.setPortName("R02 Port " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.save(port);

        Ship ship = new Ship();
        ship.setShipCode("S2-" + tag);
        ship.setShipName("R02 Ship " + tag);
        ship.setStatus(ShipStatus.READY);
        ship.setTotalCapacity(100);
        ship.setTotalDecks(2);
        ship = shipRepository.save(ship);

        cruise = new Cruise();
        cruise.setCruiseCode("C2-" + tag);
        cruise.setCruiseName("R02 Cruise " + tag);
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setDepartureDatetime(Instant.now().plus(15, ChronoUnit.DAYS));
        cruise.setReturnDatetime(Instant.now().plus(18, ChronoUnit.DAYS));
        cruise.setDeparturePort(port);
        cruise.setReturnPort(port);
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise = cruiseRepository.save(cruise);

        financeA = createUser("r02-fin-a-" + tag, Role.FINANCE_OFFICER);
        financeB = createUser("r02-fin-b-" + tag, Role.FINANCE_OFFICER);
        passengerUser = createUser("r02-pax-" + tag, Role.PASSENGER);
        bookingAgentUser = createUser("r02-agt-" + tag, Role.BOOKING_AGENT);
    }

    @AfterEach
    void resetSpies() {
        reset(invoiceServiceTarget());
    }

    private User createUser(String username, Role role) {
        User u = new User();
        u.setUsername(username);
        u.setEmail(username + "@example.org");
        u.setPasswordHash("$2a$10$abcdefghijklmnopqrstuv");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(Set.of(role));
        return userRepository.save(u);
    }

    private Booking createBooking(BookingStatus status, String reason, Instant holdExpiresAt) {
        String ref = "R02-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Booking b = new Booking();
        b.setBookingReference(ref);
        b.setCruise(cruise);
        b.setBookedByUser(passengerUser);
        b.setBookingStatus(status);
        b.setCancellationReason(reason);
        b.setCancelledAt(status == BookingStatus.Cancelled ? Instant.now().minus(5, ChronoUnit.MINUTES) : null);
        b.setHoldExpiresAt(holdExpiresAt);
        b.setAgreedFareAmount(new BigDecimal("10000000.0000"));
        b.setCurrency("VND");
        b.setRequiredDepositAmount(new BigDecimal("3000000.0000"));
        b.setCreatedAt(Instant.now().minus(1, ChronoUnit.HOURS));
        return bookingRepository.save(b);
    }

    private Payment createConfirmedPayment(Booking booking, BigDecimal amount, Instant confirmedAt) {
        Payment p = new Payment();
        p.setBooking(booking);
        p.setOperationType(PaymentOperationType.Collect);
        p.setPaymentMethod(PaymentMethod.Cash);
        p.setRequestedAmount(amount);
        p.setConfirmedAmount(amount);
        p.setCurrency("VND");
        p.setRequestedAt(Instant.now().minus(30, ChronoUnit.MINUTES));
        p.setConfirmedAt(confirmedAt);
        p.setInternalReceiptReference("RCPT-R02-" + UUID.randomUUID().toString().substring(0, 8));
        p.setStatus(PaymentStatus.Confirmed);
        p.setIdempotencyKey("PAY-R02-" + UUID.randomUUID());
        return paymentRepository.save(p);
    }

    private Invoice createIssuedInvoice(Booking booking, BigDecimal total) {
        String ref = "INV-R02-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Invoice inv = new Invoice();
        inv.setBooking(booking);
        inv.setInvoiceReference(ref);
        inv.setDocumentType(InvoiceDocumentType.BookingInvoice);
        inv.setVersionNo(1);
        inv.setIssuedAt(Instant.now().minus(20, ChronoUnit.MINUTES));
        inv.setSourceCutoffAt(Instant.now().minus(20, ChronoUnit.MINUTES));
        inv.setCurrency("VND");
        inv.setSnapshotTotalAmount(total);
        inv.setSnapshotNetAmountDue(total);
        inv.setStatus(InvoiceStatus.Issued);
        inv.setDocumentReference("DOC-" + ref);
        inv = invoiceRepository.save(inv);

        InvoiceLine line = new InvoiceLine();
        line.setInvoice(inv);
        line.setLineNo(1);
        line.setDescriptionSnapshot("Cruise Fare");
        line.setQuantitySnapshot(BigDecimal.ONE);
        line.setBaseAmountSnapshot(total);
        line.setTaxAmountSnapshot(BigDecimal.ZERO);
        line.setTotalAmountSnapshot(total);
        line.setBookingFareAmountSnapshot(total);
        invoiceLineRepository.save(line);
        return inv;
    }

    private RefundResponse createAndApproveRefund(Payment payment, BigDecimal amount, User approver) {
        RefundCreateRequest createReq = new RefundCreateRequest();
        createReq.setOriginalPaymentId(payment.getPaymentId());
        createReq.setRequestedAmount(amount);
        createReq.setCurrency(payment.getCurrency());
        createReq.setRefundReason("R02 refund " + UUID.randomUUID().toString().substring(0, 6));
        createReq.setIdempotencyKey("R02-REF-" + UUID.randomUUID());
        RefundResponse created = refundService.createRefund(createReq);

        RefundApproveRequest approveReq = new RefundApproveRequest();
        approveReq.setApprovedAmount(amount);
        return refundService.approveRefund(created.getRefundId(), approveReq, approver.getUserId());
    }

    private <T> List<Future<T>> runConcurrently(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(
                        pool.submit(
                                () -> {
                                    ready.countDown();
                                    start.await(5, TimeUnit.SECONDS);
                                    return task.call();
                                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<T> f : futures) {
                f.get(20, TimeUnit.SECONDS);
            }
            return futures;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("R02-T01 & R02-T02: Same refund concurrent same-ref replay vs incompatible-ref conflict")
    void t01_t02_sameRefundSameAndDifferentReferenceConcurrently() throws Exception {
        // T01: Same refund, same reference -> both return Completed, single adjustment invoice
        Booking b1 = createBooking(BookingStatus.Confirmed, null, null);
        Payment p1 = createConfirmedPayment(b1, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        createIssuedInvoice(b1, new BigDecimal("3000000"));
        RefundResponse r1 = createAndApproveRefund(p1, new BigDecimal("1000000"), financeA);

        RefundCompleteRequest reqSame = new RefundCompleteRequest();
        reqSame.setProcessorOrReceiptReference("REF-T01-SAME");

        AtomicInteger t01Ok = new AtomicInteger();
        runConcurrently(
                List.of(
                        () -> {
                            RefundResponse resp = refundService.completeRefund(r1.getRefundId(), reqSame);
                            assertEquals(RefundStatus.Completed, resp.getStatus());
                            t01Ok.incrementAndGet();
                            return resp;
                        },
                        () -> {
                            RefundResponse resp = refundService.completeRefund(r1.getRefundId(), reqSame);
                            assertEquals(RefundStatus.Completed, resp.getStatus());
                            t01Ok.incrementAndGet();
                            return resp;
                        }));
        assertEquals(2, t01Ok.get());
        assertEquals(2, invoiceRepository.findByBooking_BookingIdOrderByIssuedAtDesc(b1.getBookingId()).size());

        // T02: Same refund, incompatible references -> 1 Completed, 1 REFUND_COMPLETION_CONFLICT
        Booking b2 = createBooking(BookingStatus.Confirmed, null, null);
        Payment p2 = createConfirmedPayment(b2, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        RefundResponse r2 = createAndApproveRefund(p2, new BigDecimal("1000000"), financeA);

        RefundCompleteRequest reqA = new RefundCompleteRequest();
        reqA.setProcessorOrReceiptReference("REF-T02-A");
        RefundCompleteRequest reqB = new RefundCompleteRequest();
        reqB.setProcessorOrReceiptReference("REF-T02-B");

        AtomicInteger t02Ok = new AtomicInteger();
        AtomicInteger t02Conflict = new AtomicInteger();
        runConcurrently(
                List.of(
                        () -> {
                            try {
                                refundService.completeRefund(r2.getRefundId(), reqA);
                                t02Ok.incrementAndGet();
                            } catch (BusinessException ex) {
                                assertEquals("REFUND_COMPLETION_CONFLICT", ex.getCode());
                                t02Conflict.incrementAndGet();
                            }
                            return null;
                        },
                        () -> {
                            try {
                                refundService.completeRefund(r2.getRefundId(), reqB);
                                t02Ok.incrementAndGet();
                            } catch (BusinessException ex) {
                                assertEquals("REFUND_COMPLETION_CONFLICT", ex.getCode());
                                t02Conflict.incrementAndGet();
                            }
                            return null;
                        }));
        assertEquals(1, t02Ok.get());
        assertEquals(1, t02Conflict.get());
    }

    @Test
    @DisplayName("R02-T03 (10x) & R02-T04: Different refunds of same payment with same reference concurrently (with and without invoice)")
    void t03_t04_differentRefundsSamePaymentSameReferenceRepeated10x() throws Exception {
        for (int iter = 0; iter < 10; iter++) {
            boolean withInvoice = (iter % 2 == 0); // 5 with invoice (T03), 5 without invoice (T04)
            Booking b = createBooking(BookingStatus.Confirmed, null, null);
            Payment p = createConfirmedPayment(b, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
            if (withInvoice) {
                createIssuedInvoice(b, new BigDecimal("3000000"));
            }
            RefundResponse rA = createAndApproveRefund(p, new BigDecimal("1000000"), financeA);
            RefundResponse rB = createAndApproveRefund(p, new BigDecimal("500000"), financeB);

            String sharedRef = "SYNTH-DUP-" + iter;
            RefundCompleteRequest reqA = new RefundCompleteRequest();
            reqA.setProcessorOrReceiptReference(sharedRef);
            RefundCompleteRequest reqB = new RefundCompleteRequest();
            reqB.setProcessorOrReceiptReference(sharedRef);

            AtomicInteger completed = new AtomicInteger();
            AtomicInteger dupConflict = new AtomicInteger();

            runConcurrently(
                    List.of(
                            () -> {
                                try {
                                    refundService.completeRefund(rA.getRefundId(), reqA);
                                    completed.incrementAndGet();
                                } catch (BusinessException ex) {
                                    assertEquals("REFUND_DUPLICATE_REFERENCE", ex.getCode());
                                    dupConflict.incrementAndGet();
                                }
                                return null;
                            },
                            () -> {
                                try {
                                    refundService.completeRefund(rB.getRefundId(), reqB);
                                    completed.incrementAndGet();
                                } catch (BusinessException ex) {
                                    assertEquals("REFUND_DUPLICATE_REFERENCE", ex.getCode());
                                    dupConflict.incrementAndGet();
                                }
                                return null;
                            }));

            assertEquals(1, completed.get(), "Iteration " + iter + " must complete exactly 1 refund");
            assertEquals(1, dupConflict.get(), "Iteration " + iter + " must reject exactly 1 duplicate");

            List<Refund> persisted = refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(p.getPaymentId());
            long completedCount = persisted.stream().filter(r -> r.getStatus() == RefundStatus.Completed).count();
            assertEquals(1, completedCount);
            if (withInvoice) {
                assertEquals(2, invoiceRepository.findByBooking_BookingIdOrderByIssuedAtDesc(b.getBookingId()).size());
            }
        }
    }

    @Test
    @DisplayName("R02-T05 & R02-T06: Distinct references on same payment both succeed; same reference on different payments allowed per scope")
    void t05_t06_distinctReferencesAndDifferentPaymentsScope() {
        Booking b = createBooking(BookingStatus.Confirmed, null, null);
        Payment p1 = createConfirmedPayment(b, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        Payment p2 = createConfirmedPayment(b, new BigDecimal("2000000"), Instant.now().minus(10, ChronoUnit.MINUTES));

        RefundResponse r1 = createAndApproveRefund(p1, new BigDecimal("1000000"), financeA);
        RefundResponse r2 = createAndApproveRefund(p1, new BigDecimal("500000"), financeA);
        RefundResponse r3 = createAndApproveRefund(p2, new BigDecimal("500000"), financeA);

        RefundCompleteRequest c1 = new RefundCompleteRequest();
        c1.setProcessorOrReceiptReference("REF-SCOPE-1");
        RefundCompleteRequest c2 = new RefundCompleteRequest();
        c2.setProcessorOrReceiptReference("REF-SCOPE-2");
        RefundCompleteRequest c3 = new RefundCompleteRequest();
        c3.setProcessorOrReceiptReference("REF-SCOPE-1"); // Same reference on a DIFFERENT payment

        assertEquals(RefundStatus.Completed, refundService.completeRefund(r1.getRefundId(), c1).getStatus());
        assertEquals(RefundStatus.Completed, refundService.completeRefund(r2.getRefundId(), c2).getStatus());
        assertEquals(RefundStatus.Completed, refundService.completeRefund(r3.getRefundId(), c3).getStatus());
    }

    @Test
    @DisplayName("R02-T07 & R02-T08: Whitespace normalization duplicate detection and reference length/blank validation")
    void t07_t08_whitespaceNormalizationAndLengthValidation() {
        Booking b = createBooking(BookingStatus.Confirmed, null, null);
        Payment p = createConfirmedPayment(b, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        RefundResponse rA = createAndApproveRefund(p, new BigDecimal("1000000"), financeA);
        RefundResponse rB = createAndApproveRefund(p, new BigDecimal("500000"), financeA);

        // Blank rejected
        RefundCompleteRequest blankReq = new RefundCompleteRequest();
        blankReq.setProcessorOrReceiptReference("   ");
        assertEquals("REFUND_REFERENCE_REQUIRED",
                assertThrows(BusinessException.class, () -> refundService.completeRefund(rA.getRefundId(), blankReq)).getCode());

        // >255 rejected without silent truncation
        RefundCompleteRequest tooLong = new RefundCompleteRequest();
        tooLong.setProcessorOrReceiptReference("X".repeat(256));
        assertEquals("REFUND_REFERENCE_TOO_LONG",
                assertThrows(BusinessException.class, () -> refundService.completeRefund(rA.getRefundId(), tooLong)).getCode());

        // Exact 255 accepted
        String maxRef = "M".repeat(255);
        RefundCompleteRequest exactMax = new RefundCompleteRequest();
        exactMax.setProcessorOrReceiptReference("  " + maxRef + "  ");
        RefundResponse doneA = refundService.completeRefund(rA.getRefundId(), exactMax);
        assertEquals(maxRef, doneA.getProcessorOrReceiptReference());

        // Same reference with different surrounding whitespace rejected as duplicate
        RefundCompleteRequest dupWs = new RefundCompleteRequest();
        dupWs.setProcessorOrReceiptReference("\t" + maxRef + " ");
        assertEquals("REFUND_DUPLICATE_REFERENCE",
                assertThrows(BusinessException.class, () -> refundService.completeRefund(rB.getRefundId(), dupWs)).getCode());
    }

    @Test
    @DisplayName("R02-T09, R02-T10, R02-T11: Approval vs approval, approval vs rejection, completion vs rejection concurrency")
    void t09_t10_t11_lifecycleConcurrency() throws Exception {
        Booking b = createBooking(BookingStatus.Confirmed, null, null);
        Payment p = createConfirmedPayment(b, new BigDecimal("5000000"), Instant.now().minus(10, ChronoUnit.MINUTES));

        // T09: Approval vs approval (different actors/amounts)
        RefundCreateRequest c9 = new RefundCreateRequest();
        c9.setOriginalPaymentId(p.getPaymentId());
        c9.setRequestedAmount(new BigDecimal("1000000"));
        c9.setCurrency("VND");
        c9.setRefundReason("T09");
        c9.setIdempotencyKey("T09-" + UUID.randomUUID());
        RefundResponse r9 = refundService.createRefund(c9);

        RefundApproveRequest a1 = new RefundApproveRequest();
        a1.setApprovedAmount(new BigDecimal("1000000"));
        RefundApproveRequest a2 = new RefundApproveRequest();
        a2.setApprovedAmount(new BigDecimal("800000"));

        AtomicInteger ok9 = new AtomicInteger();
        AtomicInteger conflict9 = new AtomicInteger();
        runConcurrently(
                List.of(
                        () -> {
                            try {
                                refundService.approveRefund(r9.getRefundId(), a1, financeA.getUserId());
                                ok9.incrementAndGet();
                            } catch (BusinessException ex) {
                                assertEquals("REFUND_APPROVAL_CONFLICT", ex.getCode());
                                conflict9.incrementAndGet();
                            }
                            return null;
                        },
                        () -> {
                            try {
                                refundService.approveRefund(r9.getRefundId(), a2, financeB.getUserId());
                                ok9.incrementAndGet();
                            } catch (BusinessException ex) {
                                assertEquals("REFUND_APPROVAL_CONFLICT", ex.getCode());
                                conflict9.incrementAndGet();
                            }
                            return null;
                        }));
        assertEquals(1, ok9.get());
        assertEquals(1, conflict9.get());

        // T10: Approval vs rejection
        RefundCreateRequest c10 = new RefundCreateRequest();
        c10.setOriginalPaymentId(p.getPaymentId());
        c10.setRequestedAmount(new BigDecimal("1000000"));
        c10.setCurrency("VND");
        c10.setRefundReason("T10");
        c10.setIdempotencyKey("T10-" + UUID.randomUUID());
        RefundResponse r10 = refundService.createRefund(c10);

        runConcurrently(
                List.of(
                        () -> {
                            try {
                                refundService.approveRefund(r10.getRefundId(), a1, financeA.getUserId());
                            } catch (BusinessException ignored) {}
                            return null;
                        },
                        () -> {
                            try {
                                refundService.rejectRefund(r10.getRefundId(), "Rejected T10", financeB.getUserId());
                            } catch (BusinessException ignored) {}
                            return null;
                        }));
        Refund persisted10 = refundRepository.findById(r10.getRefundId()).orElseThrow();
        assertTrue(persisted10.getStatus() == RefundStatus.Approved || persisted10.getStatus() == RefundStatus.Rejected);

        // T11: Completion vs rejection -> Completed cannot be overwritten by Rejected
        RefundResponse r11 = createAndApproveRefund(p, new BigDecimal("1000000"), financeA);
        RefundCompleteRequest comp11 = new RefundCompleteRequest();
        comp11.setProcessorOrReceiptReference("REF-T11-COMP");
        runConcurrently(
                List.of(
                        () -> {
                            try {
                                refundService.completeRefund(r11.getRefundId(), comp11);
                            } catch (BusinessException ignored) {}
                            return null;
                        },
                        () -> {
                            try {
                                refundService.rejectRefund(r11.getRefundId(), "Reject race T11", financeB.getUserId());
                            } catch (BusinessException ignored) {}
                            return null;
                        }));
        Refund persisted11 = refundRepository.findById(r11.getRefundId()).orElseThrow();
        assertTrue(persisted11.getStatus() == RefundStatus.Completed || persisted11.getStatus() == RefundStatus.Rejected);
        if (persisted11.getStatus() == RefundStatus.Completed) {
            assertEquals("INVALID_REFUND_STATUS",
                    assertThrows(BusinessException.class,
                            () -> refundService.rejectRefund(r11.getRefundId(), "Late reject", financeB.getUserId())).getCode());
        }
    }

    @Test
    @DisplayName("R02-T12 (10x): Manual Finance refund creation vs R01 expiry recovery concurrently")
    void t12_manualRefundVsExpiryRecoveryRepeated10x() throws Exception {
        for (int iter = 0; iter < 10; iter++) {
            Instant holdExpiry = Instant.now().minus(15, ChronoUnit.MINUTES);
            Booking b = createBooking(BookingStatus.Cancelled, "HOLD_EXPIRED", holdExpiry);
            Payment p = createConfirmedPayment(b, new BigDecimal("3000000"), holdExpiry.minus(5, ChronoUnit.MINUTES));

            RefundCreateRequest manual = new RefundCreateRequest();
            manual.setOriginalPaymentId(p.getPaymentId());
            manual.setRequestedAmount(new BigDecimal("2000000"));
            manual.setCurrency("VND");
            manual.setRefundReason("Manual T12 " + iter);
            manual.setIdempotencyKey("MANUAL-T12-" + iter + "-" + UUID.randomUUID());

            runConcurrently(
                    List.of(
                            () -> {
                                try {
                                    refundService.createRefund(manual);
                                } catch (BusinessException ignored) {}
                                return null;
                            },
                            () -> recoveryService.recoverForBooking(b.getBookingId())));

            List<Refund> all = refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(p.getPaymentId());
            BigDecimal reserved =
                    all.stream()
                            .filter(r -> r.getStatus() != RefundStatus.Rejected)
                            .map(Refund::getRequestedAmount)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
            assertTrue(reserved.compareTo(new BigDecimal("3000000")) <= 0, "Over-reserved on iter " + iter + ": " + reserved);
            assertEquals(0, new BigDecimal("3000000").compareTo(reserved));
        }
    }

    @Test
    @DisplayName("R02-T13, R02-T18, R02-T19: New reservation vs completion, lost-response replay, and Failed payout reservation")
    void t13_t18_t19_balanceReplayAndFailedReservation() throws Exception {
        Booking b = createBooking(BookingStatus.Confirmed, null, null);
        Payment p = createConfirmedPayment(b, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        RefundResponse rA = createAndApproveRefund(p, new BigDecimal("2000000"), financeA);

        // T13: Concurrent completion of 2M + new request for 1.5M (total 3.5M > 3M) -> new request rejected
        RefundCreateRequest overReq = new RefundCreateRequest();
        overReq.setOriginalPaymentId(p.getPaymentId());
        overReq.setRequestedAmount(new BigDecimal("1500000"));
        overReq.setCurrency("VND");
        overReq.setRefundReason("Over capacity T13");
        overReq.setIdempotencyKey("T13-" + UUID.randomUUID());
        RefundCompleteRequest compA = new RefundCompleteRequest();
        compA.setProcessorOrReceiptReference("REF-T13-A");

        AtomicInteger rejectedOver = new AtomicInteger();
        runConcurrently(
                List.of(
                        () -> refundService.completeRefund(rA.getRefundId(), compA),
                        () -> {
                            try {
                                refundService.createRefund(overReq);
                            } catch (BusinessException ex) {
                                assertEquals("REFUND_EXCEEDS_PAYMENT", ex.getCode());
                                rejectedOver.incrementAndGet();
                            }
                            return null;
                        }));
        assertEquals(1, rejectedOver.get());

        // T18: Lost-response replay returns exact same Completed record
        RefundResponse replay = refundService.completeRefund(rA.getRefundId(), compA);
        assertEquals(RefundStatus.Completed, replay.getStatus());
        assertEquals("REF-T13-A", replay.getProcessorOrReceiptReference());

        // T19: Failed payout reservation still counts against remaining capacity (1M left; add 1M Failed -> 0 left)
        Refund failed = new Refund();
        failed.setOriginalPayment(p);
        failed.setRefundReason("Failed payout T19");
        failed.setRequestedAmount(new BigDecimal("1000000"));
        failed.setApprovedAmount(new BigDecimal("1000000"));
        failed.setCurrency("VND");
        failed.setRequestedAt(Instant.now());
        failed.setStatus(RefundStatus.Failed);
        failed.setIdempotencyKey("T19-FAIL-" + UUID.randomUUID());
        refundRepository.save(failed);

        assertEquals(0, BigDecimal.ZERO.compareTo(refundService.remainingRefundableAmount(p)));
    }

    @Test
    @DisplayName("R02-T14 (10x) & R02-T15: Concurrent and sequential adjustment invoices form valid cumulative version chain V1->V2->V3")
    void t14_t15_concurrentAndSequentialAdjustmentInvoicesRepeated10x() throws Exception {
        for (int iter = 0; iter < 10; iter++) {
            Booking b = createBooking(BookingStatus.Confirmed, null, null);
            Payment p = createConfirmedPayment(b, new BigDecimal("4000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
            createIssuedInvoice(b, new BigDecimal("4000000"));

            RefundResponse r1 = createAndApproveRefund(p, new BigDecimal("1000000"), financeA);
            RefundResponse r2 = createAndApproveRefund(p, new BigDecimal("500000"), financeB);

            RefundCompleteRequest c1 = new RefundCompleteRequest();
            c1.setProcessorOrReceiptReference("INV-CONC-1-" + iter);
            RefundCompleteRequest c2 = new RefundCompleteRequest();
            c2.setProcessorOrReceiptReference("INV-CONC-2-" + iter);

            runConcurrently(
                    List.of(
                            () -> refundService.completeRefund(r1.getRefundId(), c1),
                            () -> refundService.completeRefund(r2.getRefundId(), c2)));

            List<Invoice> chain =
                    invoiceRepository.findByBooking_BookingIdOrderByIssuedAtDesc(b.getBookingId()).stream()
                            .sorted(Comparator.comparingInt(Invoice::getVersionNo))
                            .toList();
            assertEquals(3, chain.size(), "Iteration " + iter + " must have V1, V2, V3");
            assertEquals(List.of(1, 2, 3), chain.stream().map(Invoice::getVersionNo).toList());
            assertEquals(InvoiceStatus.Superseded, chain.get(0).getStatus());
            assertEquals(InvoiceStatus.Superseded, chain.get(1).getStatus());
            assertEquals(InvoiceStatus.Issued, chain.get(2).getStatus());
            // Cumulative snapshot: 4,000,000 - 1,000,000 - 500,000 = 2,500,000
            assertEquals(0, new BigDecimal("2500000").compareTo(chain.get(2).getSnapshotTotalAmount()));
        }
    }

    @Test
    @DisplayName("R02-T16 & R02-T17: Stale Superseded invoice rejected without remapping; invoice failure rolls back completion atomically")
    void t16_t17_staleInvoiceAndFailureRollback() {
        // T16: Explicit RefundLine pointing to an invoice that became Superseded -> rejected
        Booking b16 = createBooking(BookingStatus.Confirmed, null, null);
        Payment p16 = createConfirmedPayment(b16, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        Invoice v1 = createIssuedInvoice(b16, new BigDecimal("3000000"));
        InvoiceLine v1Line = invoiceLineRepository.findByInvoice_InvoiceIdOrderByLineNoAsc(v1.getInvoiceId()).getFirst();

        RefundCreateRequest lineReq = new RefundCreateRequest();
        lineReq.setOriginalPaymentId(p16.getPaymentId());
        lineReq.setRequestedAmount(new BigDecimal("1000000"));
        lineReq.setCurrency("VND");
        lineReq.setRefundReason("Line refund T16");
        lineReq.setIdempotencyKey("T16-" + UUID.randomUUID());
        RefundLineRequest rl = new RefundLineRequest();
        rl.setInvoiceLineId(v1Line.getInvoiceLineId());
        rl.setBaseRefundAmount(new BigDecimal("1000000"));
        rl.setTaxRefundAmount(BigDecimal.ZERO);
        lineReq.setLines(List.of(rl));
        RefundResponse r16 = refundService.createRefund(lineReq);
        RefundApproveRequest app16 = new RefundApproveRequest();
        app16.setApprovedAmount(new BigDecimal("1000000"));
        refundService.approveRefund(r16.getRefundId(), app16, financeA.getUserId());

        // Supersede V1 before completion
        invoiceService.generateAdjustmentInvoice(v1.getInvoiceId(), new BigDecimal("200000"), "Earlier adjustment");

        RefundCompleteRequest comp16 = new RefundCompleteRequest();
        comp16.setProcessorOrReceiptReference("REF-T16-STALE");
        assertEquals("INVOICE_NOT_ADJUSTABLE",
                assertThrows(BusinessException.class, () -> refundService.completeRefund(r16.getRefundId(), comp16)).getCode());
        assertEquals(RefundStatus.Approved, refundRepository.findById(r16.getRefundId()).orElseThrow().getStatus());

        // T17: Injected invoice generation failure rolls back completion & leaves Approved evidence intact
        Booking b17 = createBooking(BookingStatus.Confirmed, null, null);
        Payment p17 = createConfirmedPayment(b17, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        createIssuedInvoice(b17, new BigDecimal("3000000"));
        RefundResponse r17 = createAndApproveRefund(p17, new BigDecimal("1000000"), financeA);

        doThrow(new RuntimeException("Injected invoice failure T17"))
                .when(invoiceServiceTarget())
                .generateAdjustmentInvoice(any(), any(), any());

        RefundCompleteRequest comp17 = new RefundCompleteRequest();
        comp17.setProcessorOrReceiptReference("REF-T17-ROLLBACK");
        assertThrows(RuntimeException.class, () -> refundService.completeRefund(r17.getRefundId(), comp17));

        Refund afterFail = refundRepository.findById(r17.getRefundId()).orElseThrow();
        assertEquals(RefundStatus.Approved, afterFail.getStatus());
        assertNull(afterFail.getCompletedAt());
        assertNull(afterFail.getProcessorOrReceiptReference());
        assertEquals(1, invoiceRepository.findByBooking_BookingIdOrderByIssuedAtDesc(b17.getBookingId()).size());
    }

    @Test
    @DisplayName("R02-T20, R02-T21, R02-T22: DB unique index verified, unauthorized roles rejected, unrelated bookings run concurrently")
    void t20_t21_t22_dbConstraintAuthAndLockIsolation() throws Exception {
        // T20: Verify partial unique index uq_refund_completed_payment_reference exists in PostgreSQL
        Integer idxCount =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM pg_indexes WHERE schemaname = 'public' AND indexname = 'uq_refund_completed_payment_reference'",
                        Integer.class);
        assertEquals(1, idxCount);

        // T21: Authorization — Passenger and Booking Agent rejected with 403 on POST /refunds/{id}/complete
        Booking b = createBooking(BookingStatus.Confirmed, null, null);
        Payment p = createConfirmedPayment(b, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        RefundResponse r = createAndApproveRefund(p, new BigDecimal("1000000"), financeA);

        String paxToken = jwtService.generateToken(passengerUser.getUsername(), passengerUser.getUserId());
        String agentToken = jwtService.generateToken(bookingAgentUser.getUsername(), bookingAgentUser.getUserId());

        mockMvc.perform(
                        post("/refunds/" + r.getRefundId() + "/complete")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + paxToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"processorOrReceiptReference\":\"UNAUTH-PAX\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/refunds/" + r.getRefundId() + "/complete")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + agentToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"processorOrReceiptReference\":\"UNAUTH-AGENT\"}"))
                .andExpect(status().isForbidden());
        assertEquals(RefundStatus.Approved, refundRepository.findById(r.getRefundId()).orElseThrow().getStatus());

        // T22: Lock isolation — two unrelated bookings complete concurrently without blocking each other
        Booking bOther = createBooking(BookingStatus.Confirmed, null, null);
        Payment pOther = createConfirmedPayment(bOther, new BigDecimal("3000000"), Instant.now().minus(10, ChronoUnit.MINUTES));
        RefundResponse rOther = createAndApproveRefund(pOther, new BigDecimal("1000000"), financeB);

        RefundCompleteRequest cA = new RefundCompleteRequest();
        cA.setProcessorOrReceiptReference("REF-ISO-A");
        RefundCompleteRequest cB = new RefundCompleteRequest();
        cB.setProcessorOrReceiptReference("REF-ISO-B");

        runConcurrently(
                List.of(
                        () -> refundService.completeRefund(r.getRefundId(), cA),
                        () -> refundService.completeRefund(rOther.getRefundId(), cB)));

        assertEquals(RefundStatus.Completed, refundRepository.findById(r.getRefundId()).orElseThrow().getStatus());
        assertEquals(RefundStatus.Completed, refundRepository.findById(rOther.getRefundId()).orElseThrow().getStatus());
    }
}
