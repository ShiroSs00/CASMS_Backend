package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.v1.InternationalPaymentDtos.*;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.PaymentWebhookEvent;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.gateway.MockInternationalPaymentGateway;
import com.casms.payment.gateway.PaymentGateway;
import com.casms.payment.gateway.PaymentGatewayConfiguration;
import com.casms.payment.gateway.UnavailableInternationalPaymentGateway;
import com.casms.payment.repository.*;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.repository.CruiseRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Positive security regression tests verifying BP06-A.2 remediation of REV-01 through REV-05.
 */
@ExtendWith(MockitoExtension.class)
class Bp06a1IndependentSecurityAuditTest {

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
    private User owner;
    private User finance;
    private CasmsPrincipal ownerPrincipal;
    private CasmsPrincipal financePrincipal;
    private Booking booking;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        currencyExchangeService = new CurrencyExchangeService(currencyExchangeRateRepository);

        owner = new User();
        owner.setUserId(UUID.randomUUID());
        owner.setEmail("owner@audit.casms");
        owner.setStatus(UserStatus.ACTIVE);
        owner.setRoles(Set.of(Role.PASSENGER));
        ownerPrincipal = new CasmsPrincipal(owner, null);

        finance = new User();
        finance.setUserId(UUID.randomUUID());
        finance.setEmail("finance@audit.casms");
        finance.setStatus(UserStatus.ACTIVE);
        finance.setRoles(Set.of(Role.FINANCE_OFFICER));
        financePrincipal = new CasmsPrincipal(finance, null);

        booking = new Booking();
        booking.setBookingId(UUID.randomUUID());
        booking.setBookingReference("BK-REV-001");
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setHoldExpiresAt(Instant.now().plusSeconds(3600));
        booking.setAgreedFareAmount(new BigDecimal("10000000"));
        booking.setCurrency("VND");
        booking.setBookedByUser(owner);
    }

    private InternationalCruisePaymentService intlService(PaymentGateway gw) {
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

    @Test
    void rev01_mixedProdAndDevOrTestProfile_neverActivatesMockGateway() {
        for (String profiles : new String[]{"prod,dev", "prod,test"}) {
            new ApplicationContextRunner()
                    .withUserConfiguration(PaymentGatewayConfiguration.class)
                    .withPropertyValues(
                            "spring.profiles.active=" + profiles,
                            "casms.payment.gateway.mock.enabled=true")
                    .run(context -> {
                        assertThat(context).hasSingleBean(PaymentGateway.class);
                        assertThat(context.getBean(PaymentGateway.class))
                                .isInstanceOf(UnavailableInternationalPaymentGateway.class);
                    });
        }
    }

    @Test
    void rev02_authorizeIntentReplayedOnChargeEndpoint_rejectedWithConflict() {
        var svc = intlService(new MockInternationalPaymentGateway());
        Payment authorized = new Payment();
        authorized.setPaymentId(UUID.randomUUID());
        authorized.setBooking(booking);
        authorized.setOperationType(PaymentOperationType.Collect);
        authorized.setPaymentMethod(PaymentMethod.TokenizedCard);
        authorized.setCurrency("VND");
        authorized.setRequestedAmount(new BigDecimal("5000000.0000"));
        authorized.setAuthorizedAmount(new BigDecimal("5000000.0000"));
        authorized.setStatus(PaymentStatus.Authorized);
        authorized.setIdempotencyKey("KEY-AUTH-THEN-CHARGE");

        when(paymentRepository.findByIdempotencyKey("KEY-AUTH-THEN-CHARGE"))
                .thenReturn(Optional.of(authorized));
        when(paymentAttemptRepository.findByPayment_PaymentIdOrderByAttemptNoAsc(authorized.getPaymentId()))
                .thenReturn(List.of());

        var chargeReq = new DirectChargePaymentRequest(
                null, booking.getBookingId(), null, "tok_visa",
                new BigDecimal("5000000"), "VND", null, false, "KEY-AUTH-THEN-CHARGE", "charge");

        assertThatThrownBy(() -> svc.chargePayment(chargeReq, ownerPrincipal))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "IDEMPOTENCY_KEY_CONFLICT");
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void rev03_lateVerifiedWebhookOnCancelledBooking_conservesEvidenceAsReconciliationRequired() throws Exception {
        MockInternationalPaymentGateway mockGw = new MockInternationalPaymentGateway();
        mockGw.setWebhookSecret("test-secret-rev03");
        var svc = intlService(mockGw);

        booking.setBookingStatus(BookingStatus.Cancelled);
        Payment pending = new Payment();
        pending.setPaymentId(UUID.randomUUID());
        pending.setBooking(booking);
        pending.setCurrency("VND");
        pending.setRequestedAmount(new BigDecimal("5000000"));
        pending.setStatus(PaymentStatus.Pending);

        when(paymentWebhookEventRepository.findByExternalEventId("ev-late-1")).thenReturn(Optional.empty());
        when(paymentRepository.findById(pending.getPaymentId())).thenReturn(Optional.of(pending));
        when(bookingRepository.findByIdForUpdate(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(paymentRepository.findByIdForUpdate(pending.getPaymentId())).thenReturn(Optional.of(pending));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(i -> i.getArgument(0));
        when(paymentWebhookEventRepository.save(any(PaymentWebhookEvent.class))).thenAnswer(i -> {
            PaymentWebhookEvent ev = i.getArgument(0);
            ev.setWebhookEventId(UUID.randomUUID());
            return ev;
        });

        String raw = "{\"externalEventId\":\"ev-late-1\",\"eventType\":\"PAYMENT_CAPTURED\",\"paymentId\":\""
                + pending.getPaymentId() + "\",\"processorReference\":\"PSP-LATE-777\",\"amount\":5000000,\"currency\":\"VND\"}";
        String sig = "sha256=" + mockGw.computeHmacSha256(raw, "test-secret-rev03");

        var result = svc.processGatewayWebhook("MOCK", sig, raw, objectMapper);

        assertThat(result.get("status")).isEqualTo("RECONCILIATION_REQUIRED");
        assertThat(booking.getBookingStatus()).isEqualTo(BookingStatus.Cancelled);
        assertThat(pending.getStatus()).isEqualTo(PaymentStatus.Pending); // Not resurrected/captured
        assertThat(pending.getProcessorReference()).isEqualTo("PSP-LATE-777"); // Evidence conserved
        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(paymentWebhookEventRepository).save(captor.capture());
        assertThat(captor.getValue().getProcessingStatus()).isEqualTo("RECONCILIATION_REQUIRED");
    }

    @Test
    void rev04_capturePayment_revalidatesCollectibleBalanceBeforeGatewayCall() {
        PaymentGateway spyGw = spy(new MockInternationalPaymentGateway());
        var svc = intlService(spyGw);

        Payment authorized10M = new Payment();
        authorized10M.setPaymentId(UUID.randomUUID());
        authorized10M.setBooking(booking);
        authorized10M.setOperationType(PaymentOperationType.Collect);
        authorized10M.setPaymentMethod(PaymentMethod.TokenizedCard);
        authorized10M.setCurrency("VND");
        authorized10M.setRequestedAmount(new BigDecimal("10000000.0000"));
        authorized10M.setAuthorizedAmount(new BigDecimal("10000000.0000"));
        authorized10M.setProcessorReference("GW-AUTH-123456");
        authorized10M.setStatus(PaymentStatus.Authorized);

        Payment independent5M = new Payment();
        independent5M.setPaymentId(UUID.randomUUID());
        independent5M.setBooking(booking);
        independent5M.setOperationType(PaymentOperationType.Collect);
        independent5M.setPaymentMethod(PaymentMethod.Sepay);
        independent5M.setCurrency("VND");
        independent5M.setConfirmedAmount(new BigDecimal("5000000"));
        independent5M.setConfirmedAt(Instant.now());
        independent5M.setProcessorReference("SEPAY-5M");
        independent5M.setStatus(PaymentStatus.Confirmed);

        when(paymentRepository.findById(authorized10M.getPaymentId())).thenReturn(Optional.of(authorized10M));
        when(bookingRepository.findByIdForUpdate(booking.getBookingId())).thenReturn(Optional.of(booking));
        when(paymentRepository.findByIdForUpdate(authorized10M.getPaymentId())).thenReturn(Optional.of(authorized10M));
        when(paymentRepository.findForBooking(booking.getBookingId())).thenReturn(List.of(authorized10M, independent5M));

        var captureReq = new CapturePaymentRequest(
                authorized10M.getPaymentId(), new BigDecimal("10000000"), "CAP-OVER-1");

        assertThatThrownBy(() -> svc.capturePayment(captureReq, financePrincipal))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "AMOUNT_EXCEEDS_OUTSTANDING");
        verify(spyGw, never()).capture(any(), any(), any(), any());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void rev05_queryAndSyncPaymentStatus_isStrictlyNonMutatingReadOnly() {
        PaymentGateway spyGw = spy(new MockInternationalPaymentGateway());
        var svc = intlService(spyGw);
        booking.setBookingStatus(BookingStatus.Cancelled);

        Payment pending = new Payment();
        pending.setPaymentId(UUID.randomUUID());
        pending.setBooking(booking);
        pending.setCurrency("VND");
        pending.setRequestedAmount(new BigDecimal("5000000"));
        pending.setProcessorReference("GW-CHG-999999");
        pending.setStatus(PaymentStatus.Pending);

        when(paymentRepository.findById(pending.getPaymentId())).thenReturn(Optional.of(pending));
        lenient().when(paymentAttemptRepository.findByPayment_PaymentIdOrderByAttemptNoAsc(any())).thenReturn(List.of());

        var res = svc.queryAndSyncPaymentStatus(pending.getPaymentId(), ownerPrincipal);
        assertThat(res.status()).isEqualTo(PaymentStatus.Pending);
        verify(spyGw, never()).getPaymentStatus(any());
        verify(paymentRepository, never()).save(any());
    }
}
