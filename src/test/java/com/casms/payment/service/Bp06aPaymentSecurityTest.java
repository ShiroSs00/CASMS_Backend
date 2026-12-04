package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.service.BookingService;
import com.casms.common.exception.BusinessException;
import com.casms.ship.repository.CruiseRepository;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.config.SepayProperties;
import com.casms.payment.dto.request.SepayCardCheckoutRequest;
import com.casms.payment.dto.request.SepayQuickCheckoutRequest;
import com.casms.payment.dto.v1.InternationalPaymentDtos.*;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.PaymentWebhookEvent;
import com.casms.payment.entity.RegisteredPaymentMethod;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.gateway.MockInternationalPaymentGateway;
import com.casms.payment.gateway.PaymentGateway;
import com.casms.payment.gateway.UnavailableInternationalPaymentGateway;
import com.casms.payment.repository.*;
import com.casms.security.principal.CasmsPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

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
 * Focused BP06-A security, ownership, idempotency, gateway isolation, and webhook trust boundary
 * regression tests (BP06A-T01 through BP06A-T20).
 */
@ExtendWith(MockitoExtension.class)
class Bp06aPaymentSecurityTest {

    @Mock private SepayProperties sepayProperties;
    @Mock private PaymentRepository paymentRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private InstallmentRepository installmentRepository;
    @Mock private SepayTransactionRepository sepayTransactionRepository;
    @Mock private RefundRepository refundRepository;
    @Mock private BookingContractRepository bookingContractRepository;
    @Mock private SepayReconciliationAuditRepository auditRepository;
    @Mock private PaymentService paymentService;
    @Mock private BookingService bookingService;

    @Mock private OnboardAccountRepository onboardAccountRepository;
    @Mock private OnboardAccountMemberRepository onboardAccountMemberRepository;
    @Mock private SpendingLimitRepository spendingLimitRepository;
    @Mock private OnboardTransactionRepository onboardTransactionRepository;
    @Mock private RegisteredPaymentMethodRepository registeredPaymentMethodRepository;
    @Mock private PaymentAttemptRepository paymentAttemptRepository;
    @Mock private PaymentWebhookEventRepository paymentWebhookEventRepository;
    @Mock private OfflineSyncLogRepository offlineSyncLogRepository;
    @Mock private FinalSettlementRepository finalSettlementRepository;
    @Mock private SettlementItemRepository settlementItemRepository;
    @Mock private ChargeDisputeRepository chargeDisputeRepository;
    @Mock private InvoiceRepository invoiceRepository;
    @Mock private CruiseRepository cruiseRepository;
    @Mock private PassengerRepository passengerRepository;
    @Mock private UserRepository userRepository;
    @Mock private CurrencyExchangeRateRepository currencyExchangeRateRepository;

    private SepayService sepayService;
    private CurrencyExchangeService currencyExchangeService;
    private ObjectMapper objectMapper;

    private User ownerA;
    private User ownerB;
    private Booking bookingA;
    private Booking bookingB;
    private CasmsPrincipal principalA;
    private CasmsPrincipal principalB;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        currencyExchangeService = new CurrencyExchangeService(currencyExchangeRateRepository);

        SepayWebhookIngestionService webhookIngestionService = new SepayWebhookIngestionService(
                sepayProperties,
                sepayTransactionRepository,
                auditRepository,
                paymentRepository,
                bookingRepository,
                refundRepository,
                paymentService);
        sepayService = new SepayService(
                sepayProperties,
                paymentRepository,
                bookingRepository,
                installmentRepository,
                sepayTransactionRepository,
                refundRepository,
                bookingContractRepository,
                paymentService,
                bookingService,
                webhookIngestionService);

        ownerA = new User();
        ownerA.setUserId(UUID.randomUUID());
        ownerA.setEmail("ownerA@test.casms");
        ownerA.setStatus(UserStatus.ACTIVE);
        ownerA.setRoles(Set.of(Role.PASSENGER));

        ownerB = new User();
        ownerB.setUserId(UUID.randomUUID());
        ownerB.setEmail("ownerB@test.casms");
        ownerB.setStatus(UserStatus.ACTIVE);
        ownerB.setRoles(Set.of(Role.PASSENGER));

        bookingA = new Booking();
        bookingA.setBookingId(UUID.randomUUID());
        bookingA.setBookingReference("BK-A-0001");
        bookingA.setBookingStatus(BookingStatus.Draft);
        bookingA.setHoldExpiresAt(Instant.now().plusSeconds(3600));
        bookingA.setAgreedFareAmount(new BigDecimal("10000000"));
        bookingA.setCurrency("VND");
        bookingA.setBookedByUser(ownerA);

        bookingB = new Booking();
        bookingB.setBookingId(UUID.randomUUID());
        bookingB.setBookingReference("BK-B-0002");
        bookingB.setBookingStatus(BookingStatus.Draft);
        bookingB.setHoldExpiresAt(Instant.now().plusSeconds(3600));
        bookingB.setAgreedFareAmount(new BigDecimal("10000000"));
        bookingB.setCurrency("VND");
        bookingB.setBookedByUser(ownerB);

        principalA = new CasmsPrincipal(ownerA, null);
        principalB = new CasmsPrincipal(ownerB, null);
    }

    private InternationalCruisePaymentService intlService(PaymentGateway gateway) {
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
                gateway,
                objectMapper);
    }

    private void stubSepayEnabled() {
        lenient().when(sepayProperties.isEnabled()).thenReturn(true);
        lenient().when(sepayProperties.getCardEnabled()).thenReturn(Boolean.TRUE);
        lenient().when(sepayProperties.getUsdToVndRate()).thenReturn(new BigDecimal("25000"));
        lenient().when(sepayProperties.getAccountNumber()).thenReturn("0901452366");
        lenient().when(sepayProperties.getBankName()).thenReturn("MBBank");
        lenient().when(sepayProperties.getAccountName()).thenReturn("CASMS");
        lenient().when(sepayProperties.getQrTemplate()).thenReturn("compact");
        lenient().when(sepayProperties.getSupportedCurrencies()).thenReturn(List.of("VND", "USD"));
        lenient().when(sepayProperties.getSupportedCardBrands()).thenReturn(List.of("VISA", "MASTERCARD"));
        lenient().when(sepayProperties.getMerchantId()).thenReturn("MERCHANT");
        lenient().when(sepayProperties.getCardGatewayUrl()).thenReturn("https://pay.sepay.vn/v1/card-checkout");
    }

    private Payment pendingQuickPayment(Booking booking, BigDecimal amount, String key) {
        Payment p = new Payment();
        p.setPaymentId(UUID.randomUUID());
        p.setBooking(booking);
        p.setOperationType(PaymentOperationType.Collect);
        p.setPaymentMethod(PaymentMethod.Sepay);
        p.setProvider("SEPAY_VIETQR");
        p.setCurrency("VND");
        p.setOriginalCurrency("VND");
        p.setRequestedAmount(amount);
        p.setOriginalAmount(amount);
        p.setStatus(PaymentStatus.Pending);
        p.setIdempotencyKey(key);
        p.setInternalReceiptReference("CASMS " + booking.getBookingReference().replace("-", "") + "F");
        p.setRequestedAt(Instant.now());
        return p;
    }

    @Test
    void bp06aT01_validQuickCheckoutReplay_returnsOriginalWithoutMutation() {
        stubSepayEnabled();
        Payment existing = pendingQuickPayment(bookingA, new BigDecimal("5000000"), "QUICK-KEY-1");
        when(bookingRepository.findByIdForUpdate(bookingA.getBookingId())).thenReturn(Optional.of(bookingA));
        when(paymentRepository.findForBooking(bookingA.getBookingId())).thenReturn(List.of());
        when(paymentRepository.findByIdempotencyKey("QUICK-KEY-1")).thenReturn(Optional.of(existing));

        var req = SepayQuickCheckoutRequest.builder()
                .bookingId(bookingA.getBookingId())
                .currency("VND")
                .amountVnd(new BigDecimal("5000000"))
                .paymentChannel("VIETQR")
                .idempotencyKey("QUICK-KEY-1")
                .build();

        var res = sepayService.createQuickCheckout(req, ownerA.getUserId(), false);

        assertThat(res.getPaymentId()).isEqualTo(existing.getPaymentId());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void bp06aT02_and_T19_quickCheckoutAmountMismatch_rejectsConflictWithoutMutation() {
        stubSepayEnabled();
        Payment existing = pendingQuickPayment(bookingA, new BigDecimal("5000000"), "QUICK-KEY-2");
        when(bookingRepository.findByIdForUpdate(bookingA.getBookingId())).thenReturn(Optional.of(bookingA));
        when(paymentRepository.findByIdempotencyKey("QUICK-KEY-2")).thenReturn(Optional.of(existing));

        var req = SepayQuickCheckoutRequest.builder()
                .bookingId(bookingA.getBookingId())
                .currency("VND")
                .amountVnd(new BigDecimal("6000000"))
                .paymentChannel("VIETQR")
                .idempotencyKey("QUICK-KEY-2")
                .build();

        assertThatThrownBy(() -> sepayService.createQuickCheckout(req, ownerA.getUserId(), false))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "IDEMPOTENCY_KEY_CONFLICT");

        assertThat(existing.getRequestedAmount()).isEqualByComparingTo("5000000");
        assertThat(existing.getBooking().getBookingId()).isEqualTo(bookingA.getBookingId());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void bp06aT03_and_T19_cardCheckoutCrossBookingReassignment_blockedWithoutMutation() {
        stubSepayEnabled();
        bookingB.setBookedByUser(ownerA); // same owner, different booking
        Payment existing = pendingQuickPayment(bookingA, new BigDecimal("5000000"), "CARD-KEY-X");
        existing.setProvider("SEPAY_VISA");

        when(bookingRepository.findByIdForUpdate(bookingB.getBookingId())).thenReturn(Optional.of(bookingB));
        when(paymentRepository.findForBooking(bookingB.getBookingId())).thenReturn(List.of());
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(bookingB.getBookingId()))
                .thenReturn(List.of());
        when(paymentRepository.findByIdempotencyKey("CARD-KEY-X")).thenReturn(Optional.of(existing));

        var req = SepayCardCheckoutRequest.builder()
                .bookingId(bookingB.getBookingId())
                .currency("VND")
                .amountVnd(new BigDecimal("5000000"))
                .cardBrand("VISA")
                .cardToken("tok_test_visa_1234")
                .idempotencyKey("CARD-KEY-X")
                .build();

        assertThatThrownBy(() -> sepayService.createCardCheckout(req, ownerA.getUserId(), false))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "IDEMPOTENCY_KEY_CONFLICT");

        assertThat(existing.getBooking().getBookingId()).isEqualTo(bookingA.getBookingId());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void bp06aT04_crossCustomerInternationalCharge_deniedBeforeGatewayOrSave() {
        PaymentGateway spyGateway = spy(new MockInternationalPaymentGateway());
        var svc = intlService(spyGateway);
        when(paymentRepository.findByIdempotencyKey("INTL-IDOR-1")).thenReturn(Optional.empty());
        when(bookingRepository.findByIdForUpdate(bookingA.getBookingId())).thenReturn(Optional.of(bookingA));

        var req = new DirectChargePaymentRequest(
                null, bookingA.getBookingId(), null, "tok_visa_1234",
                new BigDecimal("1000000"), "VND", null, false, "INTL-IDOR-1", "idor");

        assertThatThrownBy(() -> svc.chargePayment(req, principalB))
                .isInstanceOf(AccessDeniedException.class);

        verify(spyGateway, never()).charge(any());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void bp06aT05_providerConflictOnCardReplay_rejectedWithoutMutation() {
        stubSepayEnabled();
        Payment existing = pendingQuickPayment(bookingA, new BigDecimal("5000000"), "PROV-KEY-1");
        existing.setProvider("SEPAY_MASTERCARD");

        when(bookingRepository.findByIdForUpdate(bookingA.getBookingId())).thenReturn(Optional.of(bookingA));
        when(paymentRepository.findForBooking(bookingA.getBookingId())).thenReturn(List.of());
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(bookingA.getBookingId()))
                .thenReturn(List.of());
        when(paymentRepository.findByIdempotencyKey("PROV-KEY-1")).thenReturn(Optional.of(existing));

        var req = SepayCardCheckoutRequest.builder()
                .bookingId(bookingA.getBookingId())
                .currency("VND")
                .amountVnd(new BigDecimal("5000000"))
                .cardBrand("VISA")
                .cardToken("tok_test_visa_5678")
                .idempotencyKey("PROV-KEY-1")
                .build();

        assertThatThrownBy(() -> sepayService.createCardCheckout(req, ownerA.getUserId(), false))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "IDEMPOTENCY_KEY_CONFLICT");
        assertThat(existing.getProvider()).isEqualTo("SEPAY_MASTERCARD");
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void bp06aT06_paymentMethodListing_isolatesPassengerAndRedactsToken() {
        var svc = intlService(new UnavailableInternationalPaymentGateway());
        Passenger paxA = new Passenger();
        paxA.setPassengerId(UUID.randomUUID());
        paxA.setUser(ownerA);

        RegisteredPaymentMethod pmA = new RegisteredPaymentMethod();
        pmA.setPaymentMethodId(UUID.randomUUID());
        pmA.setPassenger(paxA);
        pmA.setProvider("STRIPE");
        pmA.setPaymentToken("pm_live_secret_reusable_token_999");
        pmA.setCardBrand("VISA");
        pmA.setCardLast4("4242");
        pmA.setStatus("ACTIVE");

        when(registeredPaymentMethodRepository.findByPassenger_User_UserIdOrderByCreatedAtDesc(ownerA.getUserId()))
                .thenReturn(List.of(pmA));

        List<RegisteredPaymentMethodResponse> methods = svc.getPaymentMethods(null, principalA);

        assertThat(methods).hasSize(1);
        assertThat(methods.get(0).cardLast4()).isEqualTo("4242");
        assertThat(methods.get(0).paymentToken()).isNull(); // Redacted!
        verify(registeredPaymentMethodRepository, never()).findAll();
    }

    @Test
    void bp06aT07_foreignRegisteredPaymentMethod_rejectedBeforeGateway() {
        PaymentGateway spyGateway = spy(new MockInternationalPaymentGateway());
        var svc = intlService(spyGateway);

        Passenger paxB = new Passenger();
        paxB.setPassengerId(UUID.randomUUID());
        paxB.setUser(ownerB);
        RegisteredPaymentMethod pmB = new RegisteredPaymentMethod();
        pmB.setPaymentMethodId(UUID.randomUUID());
        pmB.setPassenger(paxB);
        pmB.setProvider("MOCK");
        pmB.setPaymentToken("tok_other_user");
        pmB.setStatus("ACTIVE");

        when(paymentRepository.findByIdempotencyKey("PM-OWN-1")).thenReturn(Optional.empty());
        when(bookingRepository.findByIdForUpdate(bookingA.getBookingId())).thenReturn(Optional.of(bookingA));
        when(paymentRepository.findForBooking(bookingA.getBookingId())).thenReturn(List.of());
        when(registeredPaymentMethodRepository.findById(pmB.getPaymentMethodId())).thenReturn(Optional.of(pmB));

        var req = new DirectChargePaymentRequest(
                null, bookingA.getBookingId(), pmB.getPaymentMethodId(), null,
                new BigDecimal("1000000"), "VND", null, false, "PM-OWN-1", "test");

        assertThatThrownBy(() -> svc.chargePayment(req, principalA))
                .isInstanceOf(AccessDeniedException.class);
        verify(spyGateway, never()).charge(any());
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void bp06aT08_cancelledBooking_rejectedAcrossQuickCheckoutAndInternationalCharge() {
        stubSepayEnabled();
        bookingA.setBookingStatus(BookingStatus.Cancelled);

        when(bookingRepository.findByIdForUpdate(bookingA.getBookingId())).thenReturn(Optional.of(bookingA));
        var quickReq = SepayQuickCheckoutRequest.builder()
                .bookingId(bookingA.getBookingId())
                .currency("VND")
                .amountVnd(new BigDecimal("1000000"))
                .paymentChannel("VIETQR")
                .idempotencyKey("CANCEL-Q-1")
                .build();
        assertThatThrownBy(() -> sepayService.createQuickCheckout(quickReq, ownerA.getUserId(), false))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "BOOKING_CANCELLED");

        var svc = intlService(new MockInternationalPaymentGateway());
        when(paymentRepository.findByIdempotencyKey("CANCEL-I-1")).thenReturn(Optional.empty());
        var intlReq = new DirectChargePaymentRequest(
                null, bookingA.getBookingId(), null, "tok_visa_1",
                new BigDecimal("1000000"), "VND", null, false, "CANCEL-I-1", "test");
        assertThatThrownBy(() -> svc.chargePayment(intlReq, principalA))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "BOOKING_CANCELLED");
    }

    @Test
    void bp06aT09_holdExpiryInclusiveBoundary_expiredAtExactEquality() {
        Instant t = Instant.parse("2026-12-04T10:00:00Z");
        bookingA.setHoldExpiresAt(t);

        // Before expiry: allowed
        BookingPaymentGuard.assertBookingOpenForCollection(bookingA, t.minusMillis(1));

        // Exactly at expiry (now == holdExpiresAt): expired!
        assertThatThrownBy(() -> BookingPaymentGuard.assertBookingOpenForCollection(bookingA, t))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "BOOKING_HOLD_EXPIRED");

        // After expiry: expired!
        assertThatThrownBy(() -> BookingPaymentGuard.assertBookingOpenForCollection(bookingA, t.plusSeconds(1)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "BOOKING_HOLD_EXPIRED");
    }

    @Test
    void bp06aT10_currencyMismatchAndCollectibleCeiling_enforced() {
        assertThatThrownBy(() -> BookingPaymentGuard.assertBookingEligibleForCollection(
                bookingA, "USD", new BigDecimal("100"), List.of(), Instant.now()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "CURRENCY_MISMATCH");

        assertThatThrownBy(() -> BookingPaymentGuard.assertBookingEligibleForCollection(
                bookingA, "VND", new BigDecimal("15000000"), List.of(), Instant.now()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "AMOUNT_EXCEEDS_OUTSTANDING");
    }

    @Test
    void bp06aT13_webhookTrust_unavailableGatewayAndInvalidRawSignatureRejected() {
        var unavailableSvc = intlService(new UnavailableInternationalPaymentGateway());
        assertThatThrownBy(() -> unavailableSvc.processGatewayWebhook(
                "STRIPE", "sha256=abc", "{\"externalEventId\":\"e1\",\"eventType\":\"PAYMENT_CAPTURED\"}", objectMapper))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "INTERNATIONAL_GATEWAY_UNAVAILABLE");

        MockInternationalPaymentGateway mockGw = new MockInternationalPaymentGateway();
        mockGw.setWebhookSecret("test-secret-only");
        var mockSvc = intlService(mockGw);

        String rawWithSpaces = "{ \"externalEventId\" : \"ev-1\", \"eventType\" : \"PAYMENT_CAPTURED\" }";
        String badSig = mockGw.computeHmacSha256("{\"externalEventId\":\"ev-1\",\"eventType\":\"PAYMENT_CAPTURED\"}", "test-secret-only");
        // Signature computed over compact JSON must NOT match raw body with different formatting
        assertThatThrownBy(() -> mockSvc.processGatewayWebhook("MOCK", "sha256=" + badSig, rawWithSpaces, objectMapper))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "WEBHOOK_SIGNATURE_INVALID");
    }

    @Test
    void bp06aT14_duplicateWebhookEventAndTerminalStateGuard() throws Exception {
        MockInternationalPaymentGateway mockGw = new MockInternationalPaymentGateway();
        mockGw.setWebhookSecret("test-secret-only");
        var mockSvc = intlService(mockGw);

        PaymentWebhookEvent existing = new PaymentWebhookEvent();
        existing.setWebhookEventId(UUID.randomUUID());
        existing.setExternalEventId("ev-dup-1");
        when(paymentWebhookEventRepository.findByExternalEventId("ev-dup-1"))
                .thenReturn(Optional.of(existing));

        String raw = "{\"externalEventId\":\"ev-dup-1\",\"eventType\":\"PAYMENT_CAPTURED\"}";
        String validSig = "sha256=" + mockGw.computeHmacSha256(raw, "test-secret-only");

        var result = mockSvc.processGatewayWebhook("MOCK", validSig, raw, objectMapper);
        assertThat(result.get("status")).isEqualTo("DUPLICATE_IGNORED");
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void bp06aT20_unavailableGateway_blocksNewChargeButPreservesHistoricalReads() {
        var svc = intlService(new UnavailableInternationalPaymentGateway());

        // New charge fails closed with 503 BEFORE any DB write
        when(paymentRepository.findByIdempotencyKey("UNAVAIL-1")).thenReturn(Optional.empty());
        when(bookingRepository.findByIdForUpdate(bookingA.getBookingId())).thenReturn(Optional.of(bookingA));
        when(paymentRepository.findForBooking(bookingA.getBookingId())).thenReturn(List.of());
        var req = new DirectChargePaymentRequest(
                null, bookingA.getBookingId(), null, "tok_visa_1",
                new BigDecimal("1000000"), "VND", null, false, "UNAVAIL-1", "test");
        assertThatThrownBy(() -> svc.chargePayment(req, principalA))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "INTERNATIONAL_GATEWAY_UNAVAILABLE");
        verify(paymentRepository, never()).save(any());

        // Historical read still works for authorized owner
        Payment historical = pendingQuickPayment(bookingA, new BigDecimal("1000000"), "HIST-1");
        historical.setStatus(PaymentStatus.Confirmed);
        when(paymentRepository.findById(historical.getPaymentId())).thenReturn(Optional.of(historical));
        when(paymentAttemptRepository.findByPayment_PaymentIdOrderByAttemptNoAsc(historical.getPaymentId()))
                .thenReturn(List.of());

        var read = svc.getGatewayPayment(historical.getPaymentId(), principalA);
        assertThat(read.paymentId()).isEqualTo(historical.getPaymentId());
        assertThat(read.status()).isEqualTo(PaymentStatus.Confirmed);
    }
}
