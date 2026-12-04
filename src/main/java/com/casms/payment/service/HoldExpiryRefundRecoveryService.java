package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.payment.dto.request.RefundCreateRequest;
import com.casms.payment.dto.response.RefundResponse;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;

import lombok.extern.slf4j.Slf4j;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Durable reconciliation service for hold-expired bookings (B01-DEC-EXPIRED-PAID Option A / R01).
 *
 * <p>Recovers eligible {@code Refund.Requested} handoffs solely from persisted business records
 * ({@code BookingStatus.Cancelled}, {@code cancellationReason = 'HOLD_EXPIRED'}, verified {@code
 * Payment}, and existing {@code Refund} rows) without relying on in-memory callbacks. Each payment
 * is processed in an independent {@code REQUIRES_NEW} transaction acquiring locks in the approved
 * C02 order: {@code Booking -> Payment -> Refund}.
 */
@Slf4j
@Service
public class HoldExpiryRefundRecoveryService {

    public static final String HOLD_EXPIRED_REASON = "HOLD_EXPIRED";
    public static final String HOLD_EXPIRED_REFUND_REASON =
            "Đặt chỗ hết hạn giữ chỗ trước khi hoàn tất điều kiện xác nhận (HOLD_EXPIRED) — chuyển"
                + " bộ phận tài chính xem xét hoàn tiền.";
    public static final int DEFAULT_PAGE_SIZE = 50;
    public static final int DEFAULT_MAX_PAGES = 20;

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final RefundService refundService;
    private final TransactionTemplate requiresNewTx;

    public HoldExpiryRefundRecoveryService(
            BookingRepository bookingRepository,
            PaymentRepository paymentRepository,
            RefundRepository refundRepository,
            RefundService refundService,
            PlatformTransactionManager transactionManager) {
        this.bookingRepository = bookingRepository;
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
        this.refundService = refundService;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = template;
    }

    public static String idempotencyKey(UUID bookingId, UUID paymentId) {
        return HOLD_EXPIRED_REASON + ":" + bookingId + ":" + paymentId;
    }

    public enum PaymentRecoveryOutcome {
        CREATED,
        EXISTING_VALID_HANDOFF,
        NO_ELIGIBLE_BALANCE,
        INELIGIBLE_PAYMENT,
        REQUIRES_FINANCE_RECONCILIATION,
        RECONCILIATION_CONFLICT,
        RETRYABLE_FAILURE
    }

    public record PaymentRecoveryDetail(
            UUID bookingId,
            UUID paymentId,
            String idempotencyKey,
            PaymentRecoveryOutcome outcome,
            UUID refundId,
            String message) {}

    public record RecoveryBatchResult(
            int candidatesExamined,
            int refundRequestsCreated,
            int existingValidHandoffs,
            int noEligibleBalance,
            int retryableFailures,
            int reconciliationRequired,
            List<PaymentRecoveryDetail> details) {}

    /**
     * Periodically scans persisted {@code HOLD_EXPIRED} bookings using keyset pagination on {@code
     * bookingId} so permanently invalid or reconciliation-blocked candidates can never starve later
     * recoverable bookings, and resolved bookings never cause offset-shift skips.
     */
    public RecoveryBatchResult recoverPendingHoldExpiredRefunds() {
        return recoverPendingHoldExpiredRefunds(DEFAULT_PAGE_SIZE, DEFAULT_MAX_PAGES);
    }

    public RecoveryBatchResult recoverPendingHoldExpiredRefunds(int pageSize, int maxPages) {
        int safePageSize = Math.max(1, pageSize);
        int safeMaxPages = Math.max(1, maxPages);

        int candidatesExamined = 0;
        int created = 0;
        int existingValid = 0;
        int noBalance = 0;
        int retryable = 0;
        int reconciliation = 0;
        List<PaymentRecoveryDetail> allDetails = new ArrayList<>();

        UUID cursorBookingId = null;
        for (int page = 0; page < safeMaxPages; page++) {
            List<UUID> candidateBookingIds =
                    bookingRepository.findHoldExpiredRefundRecoveryCandidates(
                            cursorBookingId, PageRequest.of(0, safePageSize));
            if (candidateBookingIds == null || candidateBookingIds.isEmpty()) {
                break;
            }
            for (UUID bookingId : candidateBookingIds) {
                cursorBookingId = bookingId;
                candidatesExamined++;
                RecoveryBatchResult bookingResult = recoverForBooking(bookingId);
                created += bookingResult.refundRequestsCreated();
                existingValid += bookingResult.existingValidHandoffs();
                noBalance += bookingResult.noEligibleBalance();
                retryable += bookingResult.retryableFailures();
                reconciliation += bookingResult.reconciliationRequired();
                allDetails.addAll(bookingResult.details());
            }
            if (candidateBookingIds.size() < safePageSize) {
                break;
            }
        }

        return new RecoveryBatchResult(
                candidatesExamined,
                created,
                existingValid,
                noBalance,
                retryable,
                reconciliation,
                List.copyOf(allDetails));
    }

    /**
     * Recovers all eligible hold-expired payments for a single booking. Must be called outside any
     * outer lock-holding transaction (e.g. from {@code afterCommit} or the periodic recovery job).
     * A failure on one payment is isolated and never prevents recovery of other payments.
     */
    public RecoveryBatchResult recoverForBooking(UUID bookingId) {
        if (bookingId == null) {
            return new RecoveryBatchResult(0, 0, 0, 0, 0, 0, List.of());
        }

        List<UUID> paymentIds =
                paymentRepository.findForBookingReadOnly(bookingId).stream()
                        .filter(Objects::nonNull)
                        .map(Payment::getPaymentId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();

        int created = 0;
        int existingValid = 0;
        int noBalance = 0;
        int retryable = 0;
        int reconciliation = 0;
        List<PaymentRecoveryDetail> details = new ArrayList<>();

        for (UUID paymentId : paymentIds) {
            PaymentRecoveryDetail detail = recoverPaymentIsolated(bookingId, paymentId);
            details.add(detail);
            switch (detail.outcome()) {
                case CREATED -> created++;
                case EXISTING_VALID_HANDOFF -> existingValid++;
                case NO_ELIGIBLE_BALANCE -> noBalance++;
                case RETRYABLE_FAILURE -> retryable++;
                case REQUIRES_FINANCE_RECONCILIATION, RECONCILIATION_CONFLICT -> reconciliation++;
                case INELIGIBLE_PAYMENT -> {}
            }
        }

        return new RecoveryBatchResult(
                1, created, existingValid, noBalance, retryable, reconciliation, List.copyOf(details));
    }

    private PaymentRecoveryDetail recoverPaymentIsolated(UUID bookingId, UUID paymentId) {
        String idemKey = idempotencyKey(bookingId, paymentId);
        try {
            PaymentRecoveryDetail result =
                    requiresNewTx.execute(status -> recoverPaymentInTransaction(bookingId, paymentId, idemKey));
            return result != null
                    ? result
                    : new PaymentRecoveryDetail(
                            bookingId,
                            paymentId,
                            idemKey,
                            PaymentRecoveryOutcome.INELIGIBLE_PAYMENT,
                            null,
                            "No recovery action required");
        } catch (DataIntegrityViolationException ex) {
            // Concurrent writer inserted the same idempotency_key despite locking; re-verify persisted state.
            return verifyExistingAfterUniqueConflict(bookingId, paymentId, idemKey, ex);
        } catch (Exception ex) {
            log.error(
                    "Hold-expiry refund recovery failed transiently for booking {} payment {} (key={});"
                        + " candidate remains recoverable: {}",
                    bookingId,
                    paymentId,
                    idemKey,
                    ex.getMessage(),
                    ex);
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.RETRYABLE_FAILURE,
                    null,
                    ex.getMessage());
        }
    }

    private PaymentRecoveryDetail recoverPaymentInTransaction(
            UUID bookingId, UUID paymentId, String idemKey) {
        // Approved C02 lock order: Booking -> Payment -> Refund.
        Optional<Booking> bookingOpt = bookingRepository.findByIdForUpdate(bookingId);
        if (bookingOpt.isEmpty()) {
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.INELIGIBLE_PAYMENT,
                    null,
                    "Booking not found");
        }
        Booking booking = bookingOpt.get();
        if (booking.getBookingStatus() != BookingStatus.Cancelled
                || !HOLD_EXPIRED_REASON.equals(booking.getCancellationReason())) {
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.INELIGIBLE_PAYMENT,
                    null,
                    "Booking is not Cancelled with HOLD_EXPIRED");
        }

        Optional<Payment> paymentOpt = paymentRepository.findByIdForUpdate(paymentId);
        if (paymentOpt.isEmpty()) {
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.INELIGIBLE_PAYMENT,
                    null,
                    "Payment not found");
        }
        Payment payment = paymentOpt.get();

        // Base scope & payment type checks (BP-010: include Confirmed, Captured, PartiallyRefunded)
        if (!RefundBalance.isRefundableStatus(payment.getStatus())
                || payment.getOnboardAccount() != null
                || payment.getOperationType() != PaymentOperationType.Collect
                || !BookingPaymentBalanceHelper.belongsToBooking(payment, bookingId)) {
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.INELIGIBLE_PAYMENT,
                    null,
                    "Payment is not an eligible settled booking Collect payment");
        }

        if (!BookingPaymentBalanceHelper.matchesCurrency(payment.getCurrency(), booking.getCurrency())) {
            log.warn(
                    "Hold-expiry refund recovery skipped currency mismatch for booking {} ({}) payment {} ({})",
                    bookingId,
                    booking.getCurrency(),
                    paymentId,
                    payment.getCurrency());
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.INELIGIBLE_PAYMENT,
                    null,
                    "Payment currency does not match booking currency");
        }

        if (payment.getConfirmedAmount() == null
                || payment.getConfirmedAmount().signum() <= 0
                || payment.getConfirmedAt() == null
                || !BookingPaymentBalanceHelper.hasSettlementEvidence(payment)) {
            log.warn(
                    "Hold-expiry payment {} on booking {} lacks verified settlement evidence; requires Finance reconciliation",
                    paymentId,
                    bookingId);
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.REQUIRES_FINANCE_RECONCILIATION,
                    null,
                    "Missing or inconsistent verified settlement evidence");
        }

        // Settlement-time boundary: do not auto-convert post-expiry confirmed payments into ordinary pre-expiry refunds.
        if (booking.getHoldExpiresAt() != null
                && payment.getConfirmedAt().isAfter(booking.getHoldExpiresAt())) {
            log.warn(
                    "Hold-expiry payment {} on booking {} confirmed at {} after holdExpiresAt {}; requires Finance reconciliation",
                    paymentId,
                    bookingId,
                    payment.getConfirmedAt(),
                    booking.getHoldExpiresAt());
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.REQUIRES_FINANCE_RECONCILIATION,
                    null,
                    "Payment confirmed after hold expiry boundary; requires Finance reconciliation");
        }

        // Inspect existing deterministic idempotency key under lock.
        Optional<Refund> existingByKey = refundRepository.findByIdempotencyKey(idemKey);
        if (existingByKey.isPresent()) {
            return classifyExistingKey(bookingId, paymentId, payment, idemKey, existingByKey.get());
        }

        // Recalculate current remaining refundable capacity under lock.
        List<Refund> existingRefunds =
                refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(paymentId);
        BigDecimal remaining = RefundBalance.remaining(payment, existingRefunds);
        if (remaining.signum() <= 0) {
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.NO_ELIGIBLE_BALANCE,
                    null,
                    "Remaining refundable balance is zero (already covered or reserved)");
        }

        RefundCreateRequest request = new RefundCreateRequest();
        request.setOriginalPaymentId(paymentId);
        request.setRequestedAmount(remaining);
        request.setCurrency(payment.getCurrency().trim());
        request.setRefundReason(HOLD_EXPIRED_REFUND_REASON);
        request.setIdempotencyKey(idemKey);

        // Joins this REQUIRES_NEW transaction (Booking and Payment locks already held in C02 order).
        RefundResponse created = refundService.createRefund(request);
        log.info(
                "Created durable hold-expiry Refund.Requested {} for booking {} payment {} amount={} {}",
                created.getRefundId(),
                bookingId,
                paymentId,
                created.getRequestedAmount(),
                created.getCurrency());
        return new PaymentRecoveryDetail(
                bookingId,
                paymentId,
                idemKey,
                PaymentRecoveryOutcome.CREATED,
                created.getRefundId(),
                "Created Refund.Requested");
    }

    private PaymentRecoveryDetail classifyExistingKey(
            UUID bookingId, UUID paymentId, Payment payment, String idemKey, Refund existing) {
        boolean samePayment =
                existing.getOriginalPayment() != null
                        && paymentId.equals(existing.getOriginalPayment().getPaymentId());
        boolean noSettlement = existing.getFinalSettlement() == null;
        boolean sameCurrency =
                BookingPaymentBalanceHelper.matchesCurrency(existing.getCurrency(), payment.getCurrency());
        boolean compatibleReason = HOLD_EXPIRED_REFUND_REASON.equals(existing.getRefundReason());

        if (samePayment && noSettlement && sameCurrency && compatibleReason) {
            // Preserve Finance decisions (including Rejected) — never reopen or create an alternate key.
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.EXISTING_VALID_HANDOFF,
                    existing.getRefundId(),
                    "Existing compatible hold-expiry refund status=" + existing.getStatus());
        }

        log.error(
                "Reconciliation conflict: idempotencyKey {} already belongs to incompatible refund {}",
                idemKey,
                existing.getRefundId());
        return new PaymentRecoveryDetail(
                bookingId,
                paymentId,
                idemKey,
                PaymentRecoveryOutcome.RECONCILIATION_CONFLICT,
                existing.getRefundId(),
                "Idempotency key belongs to an incompatible refund record");
    }

    private PaymentRecoveryDetail verifyExistingAfterUniqueConflict(
            UUID bookingId, UUID paymentId, String idemKey, DataIntegrityViolationException ex) {
        try {
            return requiresNewTx.execute(
                    status -> {
                        Optional<Payment> paymentOpt = paymentRepository.findById(paymentId);
                        Optional<Refund> existingOpt = refundRepository.findByIdempotencyKey(idemKey);
                        if (paymentOpt.isPresent() && existingOpt.isPresent()) {
                            return classifyExistingKey(
                                    bookingId, paymentId, paymentOpt.get(), idemKey, existingOpt.get());
                        }
                        return new PaymentRecoveryDetail(
                                bookingId,
                                paymentId,
                                idemKey,
                                PaymentRecoveryOutcome.RETRYABLE_FAILURE,
                                null,
                                ex.getMessage());
                    });
        } catch (Exception verifyEx) {
            log.error(
                    "Failed verifying hold-expiry refund after unique conflict for booking {} payment {}: {}",
                    bookingId,
                    paymentId,
                    verifyEx.getMessage(),
                    verifyEx);
            return new PaymentRecoveryDetail(
                    bookingId,
                    paymentId,
                    idemKey,
                    PaymentRecoveryOutcome.RETRYABLE_FAILURE,
                    null,
                    verifyEx.getMessage());
        }
    }
}
