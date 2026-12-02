package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.service.BookingService;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.payment.dto.request.PaymentConfirmRequest;
import com.casms.payment.dto.request.PaymentCreateRequest;
import com.casms.payment.dto.response.PaymentResponse;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.time.Duration;
import org.springframework.security.access.AccessDeniedException;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final InstallmentRepository installmentRepository;
    private final BookingService bookingService;

    @Value("${casms.payment.sandbox-enabled:true}")
    private boolean sandboxEnabled = true;

    @Autowired(required = false)
    private Environment environment;

    @Autowired(required = false)
    private PlatformTransactionManager transactionManager;

    private boolean isSandboxCurrentlyAllowed() {
        if (!sandboxEnabled) {
            return false;
        }
        if (environment != null) {
            boolean prodActive =
                    Arrays.stream(environment.getActiveProfiles())
                            .anyMatch(
                                    p ->
                                            "prod".equalsIgnoreCase(p)
                                                    || "production".equalsIgnoreCase(p));
            if (prodActive) {
                return false;
            }
        }
        return true;
    }

    private void assertManualPaymentMethodAllowed(PaymentMethod method) {
        if (method == PaymentMethod.Cash) {
            return;
        }
        if (method == PaymentMethod.GatewaySandbox) {
            if (!isSandboxCurrentlyAllowed()) {
                throw new BusinessException(
                        HttpStatus.FORBIDDEN,
                        "PAYMENT_SANDBOX_DISABLED",
                        "Phương thức cổng thanh toán thử nghiệm không được bật trong môi trường hiện tại.");
            }
            return;
        }
        throw new BusinessException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "MANUAL_PAYMENT_METHOD_NOT_ALLOWED",
                "Giao dịch qua cổng thanh toán không thể tạo hoặc xác nhận thủ công; cần xác nhận tự động từ cổng thanh toán hoặc qua quy trình đối soát Tài chính.");
    }

    private void assertTrustedProviderMethod(PaymentMethod method) {
        if (method == PaymentMethod.Sepay
                || method == PaymentMethod.CreditCard
                || method == PaymentMethod.TokenizedCard) {
            return;
        }
        throw new BusinessException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "PROVIDER_PAYMENT_METHOD_REQUIRED",
                "Luồng xác nhận từ cổng thanh toán chỉ áp dụng cho phương thức thanh toán qua cổng.");
    }

    /**
     * Staff/manual payment creation entry point exposed by {@code POST /payment/process}.
     * Only Cash (and GatewaySandbox in non-prod when enabled) may be created manually.
     * Resolves concurrent duplicate idempotency keys safely outside an aborted transaction (C04).
     */
    public PaymentResponse createManualPayment(PaymentCreateRequest request) {
        assertManualPaymentMethodAllowed(request.getPaymentMethod());
        if (transactionManager == null) {
            return createPaymentInternal(request);
        }
        TransactionTemplate writeTx = new TransactionTemplate(transactionManager);
        try {
            return writeTx.execute(status -> createPaymentInternal(request));
        } catch (DataIntegrityViolationException dupEx) {
            String key =
                    request.getIdempotencyKey() != null ? request.getIdempotencyKey().trim() : null;
            if (key != null && !key.isBlank()) {
                TransactionTemplate readTx = new TransactionTemplate(transactionManager);
                readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                readTx.setReadOnly(true);
                Payment existing =
                        readTx.execute(
                                status ->
                                        paymentRepository
                                                .findByIdempotencyKey(key)
                                                .orElse(null));
                if (existing != null) {
                    return verifyIdempotentCreateReplay(existing, request, key);
                }
            }
            throw dupEx;
        }
    }

    public PaymentResponse createPayment(PaymentCreateRequest request) {
        return createManualPayment(request);
    }

    private PaymentResponse verifyIdempotentCreateReplay(
            Payment existing, PaymentCreateRequest request, String idempotencyKey) {
        boolean bookingMatches =
                existing.getBooking() != null
                        && existing.getBooking().getBookingId().equals(request.getBookingId());
        boolean operationMatches = existing.getOperationType() == PaymentOperationType.Collect;
        boolean methodMatches = existing.getPaymentMethod() == request.getPaymentMethod();
        boolean amountMatches =
                existing.getRequestedAmount() != null
                        && request.getRequestedAmount() != null
                        && existing.getRequestedAmount().compareTo(request.getRequestedAmount())
                                == 0;
        String reqCurrency =
                request.getCurrency() != null && !request.getCurrency().isBlank()
                        ? request.getCurrency().trim()
                        : (existing.getBooking() != null
                                ? existing.getBooking().getCurrency()
                                : null);
        boolean currencyMatches =
                reqCurrency == null
                        || (existing.getCurrency() != null
                                && existing.getCurrency().equalsIgnoreCase(reqCurrency));
        boolean installmentMatches = true;
        if (request.getInstallmentId() != null) {
            installmentMatches =
                    existing.getInstallment() != null
                            && request.getInstallmentId()
                                    .equals(existing.getInstallment().getInstallmentId());
        }
        if (installmentMatches && request.getSequenceNo() != null) {
            installmentMatches =
                    existing.getInstallment() != null
                            && request.getSequenceNo()
                                    .equals(existing.getInstallment().getSequenceNo());
        }

        if (!bookingMatches
                || !operationMatches
                || !methodMatches
                || !amountMatches
                || !currencyMatches
                || !installmentMatches) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_KEY_CONFLICT",
                    "Idempotency key already exists with different payment parameters");
        }

        log.info("Returning existing payment for idempotency key: {}", idempotencyKey);
        return toResponse(existing);
    }

    private PaymentResponse createPaymentInternal(PaymentCreateRequest request) {
        log.info(
                "Processing payment creation for booking {} with idempotency key {}",
                request.getBookingId(),
                request.getIdempotencyKey());

        if (request.getIdempotencyKey() == null || request.getIdempotencyKey().isBlank()) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "IDEMPOTENCY_KEY_REQUIRED",
                    "Idempotency key is required");
        }
        String idempotencyKey = request.getIdempotencyKey().trim();

        if (request.getRequestedAmount() == null
                || request.getRequestedAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REQUESTED_AMOUNT",
                    "Requested amount must be strictly positive");
        }

        // 1. Fast-path idempotency check
        Optional<Payment> existingPayment = paymentRepository.findByIdempotencyKey(idempotencyKey);
        if (existingPayment.isPresent()) {
            return verifyIdempotentCreateReplay(existingPayment.get(), request, idempotencyKey);
        }

        // 2. Acquire booking-level pessimistic lock FIRST to serialize all booking financial mutations
        Booking booking =
                bookingRepository
                        .findByIdForUpdate(request.getBookingId())
                        .or(() -> bookingRepository.findById(request.getBookingId()))
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Booking not found with id: "
                                                        + request.getBookingId()));

        // 2b. Recheck idempotency key inside the authoritative Booking lock (handles same-booking concurrent retries)
        Optional<Payment> lockedExisting = paymentRepository.findByIdempotencyKey(idempotencyKey);
        if (lockedExisting.isPresent()) {
            return verifyIdempotentCreateReplay(lockedExisting.get(), request, idempotencyKey);
        }

        if (booking.getBookingStatus() == BookingStatus.Cancelled) {
            throw new BusinessException(
                    "BOOKING_CANCELLED", "Cannot initiate payment for a cancelled booking");
        }
        if (BookingPaymentBalanceHelper.isHoldExpired(booking, Instant.now())) {
            throw new BusinessException(
                    "BOOKING_HOLD_EXPIRED",
                    "Booking hold has expired. Please create a new booking.");
        }

        String currency =
                request.getCurrency() != null
                        ? request.getCurrency().trim()
                        : booking.getCurrency();
        if (booking.getCurrency() == null
                || currency == null
                || !currency.equalsIgnoreCase(booking.getCurrency().trim())) {
            throw new BusinessException(
                    "PAYMENT_CURRENCY_MISMATCH",
                    "Payment currency must match the booking currency");
        }
        if ("VND".equalsIgnoreCase(currency) && request.getRequestedAmount().stripTrailingZeros().scale() > 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "VND_WHOLE_AMOUNT_REQUIRED",
                    "Nhập số tiền thu theo số đồng nguyên.");
        }

        // 3. Authoritative collectible outstanding validation via BookingPaymentBalanceHelper (C03)
        List<Payment> existingPayments = paymentRepository.findForBooking(booking.getBookingId());
        BigDecimal collectibleOutstanding =
                BookingPaymentBalanceHelper.summarize(
                                booking, existingPayments, List.of(), Instant.now())
                        .collectibleOutstanding();

        if (request.getRequestedAmount().compareTo(collectibleOutstanding) > 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AMOUNT_EXCEEDS_OUTSTANDING_BALANCE",
                    "Requested amount "
                            + request.getRequestedAmount()
                            + " exceeds outstanding balance "
                            + collectibleOutstanding);
        }

        // 4. Create payment record and associate installment
        Payment payment = new Payment();
        payment.setBooking(booking);

        Installment targetInstallment = null;
        if (request.getInstallmentId() != null) {
            targetInstallment =
                    installmentRepository
                            .findById(request.getInstallmentId())
                            .orElseThrow(
                                    () ->
                                            new ResourceNotFoundException(
                                                    "Installment not found with id: "
                                                            + request.getInstallmentId()));
            if (!targetInstallment.getBooking().getBookingId().equals(booking.getBookingId())) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "INSTALLMENT_BOOKING_MISMATCH",
                        "The specified installment does not belong to the booking");
            }
            final UUID targetInstId = targetInstallment.getInstallmentId();
            BigDecimal confirmedForInst =
                    paymentRepository.findForBooking(booking.getBookingId()).stream()
                            .filter(
                                    p ->
                                            (p.getStatus() == PaymentStatus.Confirmed || p.getStatus() == PaymentStatus.Captured)
                                                    && p.getOperationType()
                                                            == PaymentOperationType.Collect
                                                    && p.getInstallment() != null
                                                    && p.getInstallment()
                                                            .getInstallmentId()
                                                            .equals(targetInstId)
                                                    && p.getConfirmedAmount() != null)
                            .map(Payment::getConfirmedAmount)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal remainingForInst =
                    targetInstallment.getRequiredAmount().subtract(confirmedForInst);
            if (remainingForInst.compareTo(BigDecimal.ZERO) < 0) {
                remainingForInst = BigDecimal.ZERO;
            }
            if (request.getRequestedAmount().compareTo(remainingForInst) > 0) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "AMOUNT_EXCEEDS_INSTALLMENT",
                        "Requested amount "
                                + request.getRequestedAmount()
                                + " exceeds remaining amount for target installment "
                                + remainingForInst);
            }
        } else {
            List<Installment> insts =
                    installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(
                            booking.getBookingId());
            for (Installment inst : insts) {
                final UUID instId = inst.getInstallmentId();
                BigDecimal confirmedForInst =
                        paymentRepository.findForBooking(booking.getBookingId()).stream()
                                .filter(
                                        p ->
                                                (p.getStatus() == PaymentStatus.Confirmed || p.getStatus() == PaymentStatus.Captured)
                                                        && p.getOperationType()
                                                                == PaymentOperationType.Collect
                                                        && p.getInstallment() != null
                                                        && p.getInstallment()
                                                                .getInstallmentId()
                                                                .equals(instId)
                                                        && p.getConfirmedAmount() != null)
                                .map(Payment::getConfirmedAmount)
                                .reduce(BigDecimal.ZERO, BigDecimal::add);
                if (confirmedForInst.compareTo(inst.getRequiredAmount()) < 0) {
                    targetInstallment = inst;
                    break;
                }
            }
            if (targetInstallment == null && !insts.isEmpty()) {
                targetInstallment = insts.get(insts.size() - 1);
            }
        }
        payment.setInstallment(targetInstallment);

        payment.setOperationType(PaymentOperationType.Collect);
        payment.setPaymentMethod(request.getPaymentMethod());
        payment.setRequestedAmount(request.getRequestedAmount());
        payment.setCurrency(currency.toUpperCase(Locale.ROOT));
        payment.setRequestedAt(Instant.now());
        payment.setStatus(PaymentStatus.Pending);
        payment.setIdempotencyKey(idempotencyKey);
        Payment saved =
                transactionManager != null
                        ? paymentRepository.saveAndFlush(payment)
                        : paymentRepository.save(payment);
        return toResponse(saved);
    }

    private record LockedPaymentContext(Booking booking, Payment payment) {}

    private static UUID resolveAuthoritativeBookingId(Payment payment) {
        if (payment == null) {
            return null;
        }
        if (payment.getBooking() != null && payment.getBooking().getBookingId() != null) {
            return payment.getBooking().getBookingId();
        }
        if (payment.getInstallment() != null
                && payment.getInstallment().getBooking() != null
                && payment.getInstallment().getBooking().getBookingId() != null) {
            return payment.getInstallment().getBooking().getBookingId();
        }
        return null;
    }

    /**
     * Common booking-level serialization boundary (C02):
     * 1) Resolve authoritative bookingId via scalar query without locking Payment first.
     * 2) Acquire pessimistic Booking lock FIRST.
     * 3) Acquire pessimistic Payment lock SECOND.
     * 4) Revalidate payment-to-booking association.
     */
    private LockedPaymentContext lockBookingThenPayment(UUID paymentId) {
        UUID preBookingId = paymentRepository.findBookingIdByPaymentId(paymentId).orElse(null);
        Booking lockedBooking =
                preBookingId != null
                        ? bookingRepository.findByIdForUpdate(preBookingId).orElse(null)
                        : null;
        Payment payment =
                paymentRepository
                        .findByIdForUpdate(paymentId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Payment not found with id: " + paymentId));
        UUID actualBookingId = resolveAuthoritativeBookingId(payment);
        if (preBookingId != null && actualBookingId != null && !preBookingId.equals(actualBookingId)) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "PAYMENT_BOOKING_CHANGED",
                    "Liên kết đặt chỗ của giao dịch vừa thay đổi. Vui lòng tải lại và thử lại.");
        }
        if (lockedBooking == null && actualBookingId != null && preBookingId != null) {
            lockedBooking = bookingRepository.findByIdForUpdate(actualBookingId).orElse(null);
        }
        return new LockedPaymentContext(lockedBooking, payment);
    }

    /**
     * Staff/manual payment confirmation entry point exposed by {@code POST /payment/{paymentId}/confirm}.
     * Enforces manual trust boundary: only Cash (and GatewaySandbox when enabled in non-prod) may be confirmed manually.
     */
    @Transactional
    public PaymentResponse confirmManualPayment(UUID paymentId, PaymentConfirmRequest request) {
        log.info("Confirming manual payment {}", paymentId);
        LockedPaymentContext ctx = lockBookingThenPayment(paymentId);
        assertManualPaymentMethodAllowed(ctx.payment().getPaymentMethod());
        return confirmPaymentInternal(ctx.booking(), ctx.payment(), request);
    }

    /**
     * Trusted internal confirmation entry point for verified provider webhooks and approved Finance reconciliation.
     * NEVER expose this method directly to client HTTP controllers.
     */
    @Transactional
    public PaymentResponse confirmTrustedProviderPayment(
            UUID paymentId, PaymentConfirmRequest request) {
        log.info("Confirming trusted provider payment {}", paymentId);
        LockedPaymentContext ctx = lockBookingThenPayment(paymentId);
        assertTrustedProviderMethod(ctx.payment().getPaymentMethod());
        return confirmPaymentInternal(ctx.booking(), ctx.payment(), request);
    }

    @Transactional
    public PaymentResponse confirmPayment(UUID paymentId, PaymentConfirmRequest request) {
        return confirmManualPayment(paymentId, request);
    }

    private PaymentResponse confirmPaymentInternal(
            Booking preLockedBooking, Payment payment, PaymentConfirmRequest request) {
        UUID paymentId = payment.getPaymentId();

        // Idempotent confirmation — replay MUST strictly match persisted amount & settlement evidence (C04-03)
        if (payment.getStatus() == PaymentStatus.Confirmed) {
            String incomingRef =
                    request.getProcessorReference() != null
                            ? request.getProcessorReference().trim()
                            : null;
            String existingRef =
                    payment.getPaymentMethod() == PaymentMethod.Cash
                            ? payment.getInternalReceiptReference()
                            : payment.getProcessorReference();
            boolean amountMatches =
                    request.getConfirmedAmount() != null
                            && payment.getConfirmedAmount() != null
                            && request.getConfirmedAmount().compareTo(payment.getConfirmedAmount())
                                    == 0;
            boolean refMatches =
                    incomingRef != null
                            && !incomingRef.isBlank()
                            && existingRef != null
                            && incomingRef.equals(existingRef.trim());
            if (!amountMatches || !refMatches) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "PAYMENT_ALREADY_CONFIRMED",
                        "Giao dịch đã được xác nhận trước đó với thông tin khác và không thể ghi đè.");
            }
            log.info("Payment {} is already confirmed with matching evidence", paymentId);
            return toResponse(payment);
        }

        if (payment.getStatus() != PaymentStatus.Pending) {
            throw new BusinessException(
                    "PAYMENT_NOT_PENDING", "Only pending payments can be confirmed");
        }
        if (payment.getOperationType() != PaymentOperationType.Collect) {
            throw new BusinessException(
                    "PAYMENT_NOT_COLLECTION",
                    "Only collection payments can be confirmed through this endpoint");
        }
        Booking authoritativeBooking =
                preLockedBooking != null
                        ? preLockedBooking
                        : (payment.getBooking() != null
                                ? payment.getBooking()
                                : (payment.getInstallment() != null
                                        ? payment.getInstallment().getBooking()
                                        : null));
        if (authoritativeBooking != null) {
            if (authoritativeBooking.getBookingStatus() == BookingStatus.Cancelled) {
                throw new BusinessException(
                        "BOOKING_CANCELLED", "Cannot confirm payment for a cancelled booking");
            }
            if (BookingPaymentBalanceHelper.isHoldExpired(authoritativeBooking, Instant.now())) {
                throw new BusinessException(
                        "BOOKING_HOLD_EXPIRED", "Booking hold has expired and cannot be confirmed");
            }
            if (payment.getCurrency() == null
                    || authoritativeBooking.getCurrency() == null
                    || !payment.getCurrency()
                            .trim()
                            .equalsIgnoreCase(authoritativeBooking.getCurrency().trim())) {
                throw new BusinessException(
                        "PAYMENT_CURRENCY_MISMATCH",
                        "Payment currency must match the booking currency");
            }
        }
        BigDecimal confirmedAmount = request.getConfirmedAmount();
        if (confirmedAmount == null
                || confirmedAmount.signum() <= 0
                || payment.getRequestedAmount() == null
                || confirmedAmount.compareTo(payment.getRequestedAmount()) > 0) {
            throw new BusinessException(
                    "INVALID_CONFIRMED_AMOUNT",
                    "Confirmed amount must be positive and cannot exceed the requested payment"
                        + " amount");
        }
        // E02 / C03: Prevent confirmation from exceeding authoritative collectible balance (serialized under Booking lock).
        if (authoritativeBooking != null && authoritativeBooking.getAgreedFareAmount() != null) {
            List<Payment> otherPayments =
                    paymentRepository.findForBooking(authoritativeBooking.getBookingId()).stream()
                            .filter(p -> !paymentId.equals(p.getPaymentId()))
                            .toList();
            BigDecimal remainingBalance =
                    BookingPaymentBalanceHelper.summarize(
                                    authoritativeBooking, otherPayments, List.of(), Instant.now())
                            .collectibleOutstanding();
            if (confirmedAmount.compareTo(remainingBalance) > 0) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "CONFIRMED_AMOUNT_EXCEEDS_OUTSTANDING",
                        "Số tiền xác nhận vượt quá số dư còn phải thanh toán của đặt chỗ ("
                                + remainingBalance
                                + " "
                                + payment.getCurrency()
                                + ").");
            }
        }
        if (request.getProcessorReference() == null || request.getProcessorReference().isBlank()) {
            throw new BusinessException(
                    "PAYMENT_EVIDENCE_REQUIRED",
                    "A processor or cash receipt reference is required to confirm payment");
        }

        String ref = request.getProcessorReference().trim();
        if (payment.getPaymentMethod() == PaymentMethod.Cash) {
            if (paymentRepository.existsByInternalReceiptReferenceAndPaymentIdNot(ref, paymentId)) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "DUPLICATE_PAYMENT_REFERENCE",
                        "Cash receipt reference has already been used by another transaction");
            }
            payment.setInternalReceiptReference(ref);
        } else {
            if (paymentRepository.existsByProcessorReferenceAndPaymentIdNot(ref, paymentId)) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "DUPLICATE_PAYMENT_REFERENCE",
                        "Payment processor reference has already been used by another transaction");
            }
            payment.setProcessorReference(ref);
        }

        payment.setStatus(PaymentStatus.Confirmed);
        payment.setConfirmedAmount(confirmedAmount);
        payment.setConfirmedAt(Instant.now());

        Payment updated = paymentRepository.save(payment);

        // Synchronize installments and auto-confirm booking if deposit met & contract accepted
        if (updated.getBooking() != null) {
            allocateInstallmentsAndSync(updated.getBooking());
        }

        return toResponse(updated);
    }

    /**
     * Staff/manual payment failure entry point exposed by {@code POST /payment/{paymentId}/fail}.
     * Provider-managed payments cannot be manually failed via this endpoint.
     */
    @Transactional
    public PaymentResponse failManualPayment(UUID paymentId, String reason) {
        log.warn("Recording manual payment failure for {} with reason: {}", paymentId, reason);
        LockedPaymentContext ctx = lockBookingThenPayment(paymentId);
        assertManualPaymentMethodAllowed(ctx.payment().getPaymentMethod());
        return failPaymentInternal(ctx.payment(), reason);
    }

    /** BE-16: Ghi nhận trạng thái thanh toán thất bại (Failed) có Idempotent. */
    @Transactional
    public PaymentResponse failPayment(UUID paymentId, String reason) {
        return failManualPayment(paymentId, reason);
    }

    private PaymentResponse failPaymentInternal(Payment payment, String reason) {
        UUID paymentId = payment.getPaymentId();

        if (payment.getStatus() == PaymentStatus.Failed) {
            log.info("Payment {} is already marked as Failed", paymentId);
            return toResponse(payment); // Idempotent retry
        }

        if (payment.getStatus() == PaymentStatus.Confirmed) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "PAYMENT_ALREADY_CONFIRMED",
                    "Cannot mark an already confirmed payment as failed");
        }

        payment.setStatus(PaymentStatus.Failed);
        payment.setFailureReason(
                reason != null && !reason.isBlank() ? reason.trim() : "Payment processing failed");
        Payment saved =
                transactionManager != null
                        ? paymentRepository.saveAndFlush(payment)
                        : paymentRepository.save(payment);
        return toResponse(saved);
    }

    public void allocateInstallmentsAndSync(Booking booking) {
        List<Installment> installments =
                installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(
                        booking.getBookingId());
        if (installments.isEmpty()) return;

        List<Installment> activeInstallments =
                installments.stream()
                        .filter(i -> i.getStatus() != com.casms.payment.enums.InstallmentStatus.Cancelled)
                        .toList();
        if (activeInstallments.isEmpty()) return;

        List<Payment> confirmedPayments =
                paymentRepository.findForBooking(booking.getBookingId()).stream()
                        .filter(
                                p ->
                                        (p.getStatus() == PaymentStatus.Confirmed || p.getStatus() == PaymentStatus.Captured)
                                                && p.getOperationType()
                                                        == PaymentOperationType.Collect
                                                && p.getConfirmedAmount() != null
                                                && p.getConfirmedAmount().signum() > 0
                                                && BookingPaymentBalanceHelper.belongsToBooking(p, booking.getBookingId())
                                                && BookingPaymentBalanceHelper.hasSettlementEvidence(p))
                        .sorted(
                                Comparator.comparing(
                                                Payment::getConfirmedAt,
                                                Comparator.nullsLast(Comparator.naturalOrder()))
                                        .thenComparing(Payment::getRequestedAt))
                        .toList();

        int instIdx = 0;
        BigDecimal allocatedForCurrentInst = BigDecimal.ZERO;
        for (Payment p : confirmedPayments) {
            if (p.getInstallment() == null && instIdx < activeInstallments.size()) {
                p.setInstallment(activeInstallments.get(instIdx));
                paymentRepository.save(p);
            }
            if (p.getConfirmedAmount() != null) {
                BigDecimal remainingFromPayment = p.getConfirmedAmount();
                while (instIdx < activeInstallments.size() && remainingFromPayment.signum() > 0) {
                    BigDecimal neededForCurrent =
                            activeInstallments
                                    .get(instIdx)
                                    .getRequiredAmount()
                                    .subtract(allocatedForCurrentInst);
                    if (neededForCurrent.compareTo(BigDecimal.ZERO) <= 0) {
                        instIdx++;
                        allocatedForCurrentInst = BigDecimal.ZERO;
                        continue;
                    }
                    if (remainingFromPayment.compareTo(neededForCurrent) >= 0) {
                        remainingFromPayment = remainingFromPayment.subtract(neededForCurrent);
                        instIdx++;
                        allocatedForCurrentInst = BigDecimal.ZERO;
                    } else {
                        allocatedForCurrentInst = allocatedForCurrentInst.add(remainingFromPayment);
                        remainingFromPayment = BigDecimal.ZERO;
                    }
                }
            }
        }

        // Auto-confirm booking if deposit requirement is satisfied and contract is Accepted.
        // BK-DEC-01: Do NOT auto-extend holdExpiresAt when contract is unsigned or payment is partial.
        bookingService.tryAutoConfirm(booking);
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> getPaymentsForBooking(
            UUID bookingId, UUID userId, boolean canReadAll) {
        Booking booking =
                bookingRepository
                        .findById(bookingId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Booking not found with id: " + bookingId));
        assertPaymentReadAccess(booking, userId, canReadAll);
        return paymentRepository.findByBooking_BookingId(bookingId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public PaymentResponse getPaymentDetail(UUID paymentId, UUID userId, boolean canReadAll) {
        Payment payment =
                paymentRepository
                        .findById(paymentId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Payment not found with id: " + paymentId));
        if (payment.getBooking() == null) {
            throw new AccessDeniedException(
                    "Payment is not associated with an accessible booking");
        }
        assertPaymentReadAccess(payment.getBooking(), userId, canReadAll);
        return toResponse(payment);
    }

    private void assertPaymentReadAccess(Booking booking, UUID userId, boolean canReadAll) {
        if (!canReadAll
                && (userId == null
                        || booking.getBookedByUser() == null
                        || !userId.equals(booking.getBookedByUser().getUserId()))) {
            throw new AccessDeniedException(
                    "You can only view transactions for your own booking");
        }
    }

    private PaymentResponse toResponse(Payment p) {
        UUID bId = p.getBooking() != null ? p.getBooking().getBookingId() : null;
        String bRef = p.getBooking() != null ? p.getBooking().getBookingReference() : null;
        UUID instId = p.getInstallment() != null ? p.getInstallment().getInstallmentId() : null;
        Integer seqNo = p.getInstallment() != null ? p.getInstallment().getSequenceNo() : null;

        return PaymentResponse.builder()
                .paymentId(p.getPaymentId())
                .bookingId(bId)
                .bookingReference(bRef)
                .installmentId(instId)
                .sequenceNo(seqNo)
                .operationType(p.getOperationType())
                .paymentMethod(p.getPaymentMethod())
                .requestedAmount(p.getRequestedAmount())
                .confirmedAmount(p.getConfirmedAmount())
                .currency(p.getCurrency())
                .requestedAt(p.getRequestedAt())
                .confirmedAt(p.getConfirmedAt())
                .processorReference(p.getProcessorReference())
                .internalReceiptReference(p.getInternalReceiptReference())
                .status(p.getStatus())
                .failureReason(p.getFailureReason())
                .idempotencyKey(p.getIdempotencyKey())
                .provider(p.getProvider())
                .build();
    }
}
