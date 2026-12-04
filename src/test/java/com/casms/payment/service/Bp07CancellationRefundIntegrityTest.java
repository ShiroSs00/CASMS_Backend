package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.v1.InternationalPaymentDtos.GatewayRefundRequest;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.PaymentAttempt;
import com.casms.payment.entity.PaymentWebhookEvent;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.*;
import com.casms.payment.gateway.MockInternationalPaymentGateway;
import com.casms.payment.repository.*;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.repository.CruiseRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Focused BP07-A & BP07-B regression tests for BP-010, BP-011, BP-018, and BP-020 Part 2.
 */
@ExtendWith(MockitoExtension.class)
class Bp07CancellationRefundIntegrityTest {

    @Mock private OnboardAccountRepository onboardAccountRepository;
    @Mock private OnboardAccountMemberRepository onboardAccountMemberRepository;
    @Mock private SpendingLimitRepository spendingLimitRepository;
    @Mock private OnboardTransactionRepository onboardTransactionRepository;
    @Mock private RegisteredPaymentMethodRepository registeredPaymentMethodRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private RefundRepository refundRepository;
    @Mock private PaymentAttemptRepository paymentAttemptRepository;
    @Mock private PaymentWebhookEventRepository paymentWebhookEventRepository;
    @Mock private OfflineSyncLogRepository offlineSyncLogRepository;
    @Mock private FinalSettlementRepository finalSettlementRepository;
    @Mock private SettlementItemRepository settlementItemRepository;
    @Mock private ChargeDisputeRepository chargeDisputeRepository;
    @Mock private InvoiceRepository invoiceRepository;
    @Mock private CruiseRepository cruiseRepository;
    @Mock private PassengerRepository passengerRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private PaymentService paymentService;
    @Mock private UserRepository userRepository;
    @Mock private CurrencyExchangeRateRepository currencyExchangeRateRepository;

    private ObjectMapper objectMapper;
    private CurrencyExchangeService currencyExchangeService;
    private Booking booking;
    private CasmsPrincipal financePrincipal;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        currencyExchangeService = new CurrencyExchangeService(currencyExchangeRateRepository);

        User finance = new User();
        finance.setUserId(UUID.randomUUID());
        finance.setEmail("finance@bp07.casms");
        finance.setStatus(UserStatus.ACTIVE);
        finance.setRoles(Set.of(Role.FINANCE_OFFICER));
        financePrincipal = new CasmsPrincipal(finance, null);

        booking = new Booking();
        booking.setBookingId(UUID.randomUUID());
        booking.setBookingReference("BK-BP07-001");
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setAgreedFareAmount(new BigDecimal("1000.00"));
        booking.setCurrency("USD");
    }

    private InternationalCruisePaymentService intlService(MockInternationalPaymentGateway gw) {
        return new InternationalCruisePaymentService(
                onboardAccountRepository,
                onboardAccountMemberRepository,
                spendingLimitRepository,
                onboardTransactionRepository,
                registeredPaymentMethodRepository,
                paymentRepository,
                refundRepository,
                paymentAttemptRepository,
                paymentWebhookEventRepository,
                offlineSyncLogRepository,
                finalSettlementRepository,
                settlementItemRepository,
                chargeDisputeRepository,
                invoiceRepository,
                cruiseRepository,
                passengerRepository,
                bookingRepository,
                paymentService,
                userRepository,
                currencyExchangeService,
                gw,
                objectMapper);
    }

    private Payment capturedBookingPayment(BigDecimal amount) {
        Payment p = new Payment();
        p.setPaymentId(UUID.randomUUID());
        p.setBooking(booking);
        p.setOperationType(PaymentOperationType.Collect);
        p.setPaymentMethod(PaymentMethod.TokenizedCard);
        p.setCurrency("USD");
        p.setRequestedAmount(amount);
        p.setCapturedAmount(amount);
        p.setConfirmedAmount(amount);
        p.setCapturedAt(Instant.now());
        p.setConfirmedAt(Instant.now());
        p.setProcessorReference("GW-CHG-1000");
        p.setStatus(PaymentStatus.Captured);
        return p;
    }

    @Test
    void bp011_partialGatewayRefund_preservesGrossAndNetPaidWithoutZeroing() {
        Payment p = capturedBookingPayment(new BigDecimal("1000.00"));
        p.setStatus(PaymentStatus.PartiallyRefunded);
        p.setRefundedAmount(new BigDecimal("10.00"));

        var summary = BookingPaymentBalanceHelper.summarize(booking, List.of(p), List.of(), Instant.now());

        assertThat(summary.verifiedGrossPaid()).isEqualByComparingTo("1000.00");
        assertThat(summary.completedRefunds()).isEqualByComparingTo("10.00");
        assertThat(summary.verifiedNetPaid()).isEqualByComparingTo("990.00");
        assertThat(summary.outstandingBalance()).isEqualByComparingTo("10.00");
        assertThat(summary.fullyPaid()).isFalse();
    }

    @Test
    void bp011_secondPartialGatewayRefund_succeedsAndCombinesWithManualRefundWithoutDoubleCounting() {
        MockInternationalPaymentGateway gw = new MockInternationalPaymentGateway();
        var svc = intlService(gw);

        Payment p = capturedBookingPayment(new BigDecimal("1000.00"));
        p.setStatus(PaymentStatus.PartiallyRefunded);
        p.setRefundedAmount(new BigDecimal("100.00"));

        // Add an existing manual Refund.Requested of 50.00 -> remaining should be 1000 - 100 - 50 = 850
        Refund manualPending = new Refund();
        manualPending.setOriginalPayment(p);
        manualPending.setStatus(RefundStatus.Requested);
        manualPending.setRequestedAmount(new BigDecimal("50.00"));

        assertThat(RefundBalance.eligible(p)).isEqualByComparingTo("1000.00");
        assertThat(RefundBalance.remaining(p, List.of(manualPending))).isEqualByComparingTo("850.00");

        when(paymentRepository.findById(p.getPaymentId())).thenReturn(Optional.of(p));
        when(bookingRepository.findByIdForUpdate(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(paymentRepository.findByIdForUpdate(p.getPaymentId())).thenReturn(Optional.of(p));
        when(paymentAttemptRepository.findFirstByPayment_PaymentIdAndOperationAndIdempotencyKeyOrderByAttemptNoDesc(
                p.getPaymentId(), "REFUND", "REF-2ND")).thenReturn(Optional.empty());
        when(refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(p.getPaymentId()))
                .thenReturn(List.of(manualPending));
        when(paymentAttemptRepository.save(any(PaymentAttempt.class))).thenAnswer(i -> i.getArgument(0));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(paymentAttemptRepository.findByPayment_PaymentIdOrderByAttemptNoAsc(any())).thenReturn(List.of());

        var res = svc.refundGatewayPayment(
                p.getPaymentId(),
                new GatewayRefundRequest(new BigDecimal("200.00"), "2nd partial refund", "REF-2ND"),
                financePrincipal);

        assertThat(res.status()).isEqualTo(PaymentStatus.PartiallyRefunded);
        assertThat(res.refundedAmount()).isEqualByComparingTo("300.00");
        verify(paymentService).allocateInstallmentsAndSync(booking);
    }

    @Test
    void bp010_refundableStatusHelper_includesConfirmedCapturedAndPartiallyRefunded() {
        assertThat(RefundBalance.isRefundableStatus(PaymentStatus.Confirmed)).isTrue();
        assertThat(RefundBalance.isRefundableStatus(PaymentStatus.Captured)).isTrue();
        assertThat(RefundBalance.isRefundableStatus(PaymentStatus.PartiallyRefunded)).isTrue();
        assertThat(RefundBalance.isRefundableStatus(PaymentStatus.Pending)).isFalse();
        assertThat(RefundBalance.isRefundableStatus(PaymentStatus.Authorized)).isFalse();
        assertThat(RefundBalance.isRefundableStatus(PaymentStatus.Refunded)).isFalse();
        assertThat(RefundBalance.isRefundableStatus(PaymentStatus.Cancelled)).isFalse();
    }

    @Test
    void bp020Part2_paymentRefundedWebhook_accumulatesRefundedAmountAndSyncsInstallments() throws Exception {
        MockInternationalPaymentGateway gw = new MockInternationalPaymentGateway();
        gw.setWebhookSecret("bp07-webhook-secret");
        var svc = intlService(gw);

        Payment p = capturedBookingPayment(new BigDecimal("1000.00"));
        p.setStatus(PaymentStatus.PartiallyRefunded);
        p.setRefundedAmount(new BigDecimal("100.00"));

        when(paymentWebhookEventRepository.findByExternalEventId("ev-ref-2")).thenReturn(Optional.empty());
        when(paymentRepository.findById(p.getPaymentId())).thenReturn(Optional.of(p));
        when(bookingRepository.findByIdForUpdate(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(paymentRepository.findByIdForUpdate(p.getPaymentId())).thenReturn(Optional.of(p));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(i -> i.getArgument(0));
        when(paymentWebhookEventRepository.save(any(PaymentWebhookEvent.class))).thenAnswer(i -> {
            PaymentWebhookEvent ev = i.getArgument(0);
            ev.setWebhookEventId(UUID.randomUUID());
            return ev;
        });

        String raw = "{\"externalEventId\":\"ev-ref-2\",\"eventType\":\"PAYMENT_REFUNDED\",\"paymentId\":\""
                + p.getPaymentId() + "\",\"amount\":250.00,\"currency\":\"USD\"}";
        String sig = "sha256=" + gw.computeHmacSha256(raw, "bp07-webhook-secret");

        var res = svc.processGatewayWebhook("MOCK", sig, raw, objectMapper);

        assertThat(res.get("status")).isEqualTo("PROCESSED");
        assertThat(p.getRefundedAmount()).isEqualByComparingTo("350.00");
        assertThat(p.getStatus()).isEqualTo(PaymentStatus.PartiallyRefunded);
        verify(paymentService).allocateInstallmentsAndSync(booking);
    }
}
