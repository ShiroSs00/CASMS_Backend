package com.casms.payment.service;

import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.entity.User;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.request.*;
import com.casms.payment.dto.response.RefundLineResponse;
import com.casms.payment.dto.response.RefundResponse;
import com.casms.payment.entity.*;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.*;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class RefundService {

    private final RefundRepository refundRepository;
    private final RefundLineRepository refundLineRepository;
    private final PaymentRepository paymentRepository;
    private final FinalSettlementRepository finalSettlementRepository;
    private final InvoiceLineRepository invoiceLineRepository;
    private final InvoiceRepository invoiceRepository;
    private final UserRepository userRepository;
    private final InvoiceService invoiceService;
    @Autowired(required = false)
    private BookingRepository bookingRepository;

    private static final int MAX_REFERENCE_LENGTH = 255;

    /**
     * Acquires aggregate locks in the approved C02/R01/R02 order:
     * Booking (if booking-backed) -> Original Payment -> Refund.
     * Resolves immutable scope without holding a Refund lock first to avoid lock-order inversion.
     */
    private Refund lockRefundAggregate(UUID refundId) {
        Optional<RefundRepository.RefundLockScope> scopeOpt =
                refundRepository.findLockScope(refundId);
        if (scopeOpt.isPresent()) {
            RefundRepository.RefundLockScope scope = scopeOpt.get();
            if (scope.getBookingId() != null && bookingRepository != null) {
                bookingRepository.findByIdForUpdate(scope.getBookingId());
            }
            if (scope.getOriginalPaymentId() != null) {
                paymentRepository.findByIdForUpdate(scope.getOriginalPaymentId());
            }
            Refund locked =
                    refundRepository
                            .findByIdForUpdate(refundId)
                            .orElseThrow(() -> new ResourceNotFoundException("Refund", refundId));
            if (scope.getOriginalPaymentId() != null
                    && (locked.getOriginalPayment() == null
                            || !scope.getOriginalPaymentId()
                                    .equals(locked.getOriginalPayment().getPaymentId()))) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "REFUND_PAYMENT_ASSOCIATION_CHANGED",
                        "Liên kết giao dịch thanh toán gốc của hồ sơ hoàn tiền không còn nhất quán.");
            }
            return locked;
        }
        return refundRepository
                .findByIdForUpdate(refundId)
                .orElseThrow(() -> new ResourceNotFoundException("Refund", refundId));
    }

    @Transactional
    public RefundResponse createRefund(RefundCreateRequest request) {
        if (request.getIdempotencyKey() == null || request.getIdempotencyKey().isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REFUND_IDEMPOTENCY_KEY_REQUIRED",
                    "Khóa chống trùng lặp là bắt buộc.");
        }
        String key = request.getIdempotencyKey().trim();
        if (request.getRefundReason() == null || request.getRefundReason().isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REFUND_REASON_REQUIRED",
                    "Lý do hoàn tiền là bắt buộc.");
        }
        String reason = request.getRefundReason().trim();

        if (request.getRequestedAmount() == null
                || request.getRequestedAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REQUESTED_AMOUNT",
                    "Requested refund amount must be strictly greater than 0");
        }

        // Approved C02/R01/R02 lock order: Booking (if booking-backed) -> Payment -> Refund/InvoiceLines.
        if (bookingRepository != null && request.getOriginalPaymentId() != null) {
            paymentRepository
                    .findBookingIdByPaymentId(request.getOriginalPaymentId())
                    .ifPresent(bookingRepository::findByIdForUpdate);
        }

        Payment payment =
                paymentRepository
                        .findByIdForUpdate(request.getOriginalPaymentId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Payment", request.getOriginalPaymentId()));

        String paymentCurrency = payment.getCurrency();
        if (paymentCurrency == null || paymentCurrency.isBlank()
                || (request.getCurrency() != null && !paymentCurrency.strip().equalsIgnoreCase(request.getCurrency().strip()))) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REFUND_CURRENCY_MISMATCH",
                    "Kiểm tra đơn vị tiền tệ theo giao dịch thanh toán gốc.");
        }
        validateRefundMoneyPrecision(
                request.getRequestedAmount(), paymentCurrency, "INVALID_REQUESTED_AMOUNT");

        var existing = refundRepository.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            Refund refund = existing.get();
            if (!payment.getPaymentId().equals(refund.getOriginalPayment().getPaymentId())
                    || request.getRequestedAmount().compareTo(refund.getRequestedAmount()) != 0
                    || !Objects.equals(reason, refund.getRefundReason())
                    || !Objects.equals(request.getFinalSettlementId(), refund.getFinalSettlement() == null
                            ? null : refund.getFinalSettlement().getFinalSettlementId())) {
                throw new BusinessException(HttpStatus.CONFLICT, "REFUND_IDEMPOTENCY_CONFLICT",
                        "Khóa chống trùng lặp đã được dùng cho yêu cầu hoàn tiền khác.");
            }
            var lines = refundLineRepository.findByRefund_RefundId(refund.getRefundId());
            if (!matchesRequestedLines(request.getLines(), lines)) {
                throw new BusinessException(HttpStatus.CONFLICT, "REFUND_IDEMPOTENCY_CONFLICT",
                        "Khóa chống trùng lặp đã được dùng cho yêu cầu hoàn tiền khác.");
            }
            return toRefundResponse(refund, lines);
        }

        if (payment.getStatus() != PaymentStatus.Confirmed) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "PAYMENT_NOT_CONFIRMED",
                    "Can only refund confirmed payments");
        }
        if (payment.getOperationType() != null
                && payment.getOperationType() != PaymentOperationType.Collect) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "PAYMENT_OPERATION_NOT_REFUNDABLE",
                    "Chỉ có thể hoàn tiền cho giao dịch thu tiền hợp lệ.");
        }
        if (payment.getConfirmedAmount() == null || payment.getConfirmedAmount().signum() <= 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "PAYMENT_SETTLEMENT_EVIDENCE_REQUIRED",
                    "Giao dịch thanh toán chưa có số tiền xác nhận thực thu hợp lệ.");
        }
        if (bookingId(payment) != null
                && (payment.getConfirmedAt() == null
                        || !BookingPaymentBalanceHelper.hasSettlementEvidence(payment))) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "PAYMENT_SETTLEMENT_EVIDENCE_REQUIRED",
                    "Giao dịch thanh toán đặt chỗ thiếu chứng từ hoặc thời điểm xác nhận thu tiền.");
        }

        BigDecimal remainingRefundable = RefundBalance.remaining(payment,
                refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(payment.getPaymentId()));
        if (request.getRequestedAmount().compareTo(remainingRefundable) > 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REFUND_EXCEEDS_PAYMENT",
                    "Requested refund amount of " + request.getRequestedAmount()
                            + " exceeds remaining refundable balance of " + remainingRefundable);
        }

        FinalSettlement settlement = null;
        if (request.getFinalSettlementId() != null) {
            settlement =
                    finalSettlementRepository
                            .findById(request.getFinalSettlementId())
                            .orElseThrow(
                                    () ->
                                            new ResourceNotFoundException(
                                                    "FinalSettlement",
                                                    request.getFinalSettlementId()));
        }

        if (settlement != null && (payment.getOnboardAccount() == null || settlement.getOnboardAccount() == null
                || !Objects.equals(payment.getOnboardAccount().getOnboardAccountId(),
                        settlement.getOnboardAccount().getOnboardAccountId())
                || (payment.getFinalSettlement() != null && !settlement.getFinalSettlementId()
                        .equals(payment.getFinalSettlement().getFinalSettlementId())))) {
            throw new BusinessException("REFUND_SETTLEMENT_MISMATCH",
                    "Phiên quyết toán không thuộc giao dịch thanh toán.");
        }
        List<RefundLine> lines = validateRequestedLines(payment, settlement, request);

        Refund refund = new Refund();
        refund.setOriginalPayment(payment);
        refund.setFinalSettlement(settlement);
        refund.setRefundReason(reason);
        refund.setRequestedAmount(request.getRequestedAmount());
        refund.setApprovedAmount(null);
        refund.setCurrency(paymentCurrency.strip());
        refund.setRequestedAt(Instant.now());
        refund.setStatus(RefundStatus.Requested);
        refund.setIdempotencyKey(key);

        Refund savedRefund = refundRepository.save(refund);

        List<RefundLine> savedLines = new ArrayList<>();
        for (var line : lines) {
            line.setRefund(savedRefund);
            savedLines.add(refundLineRepository.save(line));
        }
        return toRefundResponse(savedRefund, savedLines);
    }

    /**
     * Durable independent-transaction wrapper for system-triggered hold-expiry refund handoff
     * (B01-DEC-EXPIRED-PAID). Invoked after booking cancellation commits so any refund creation
     * error cannot roll back expired booking cancellation or cabin release, and avoids self-deadlock
     * on the Booking row lock.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RefundResponse createRefundIsolated(RefundCreateRequest request) {
        return createRefund(request);
    }

    /**
     * Authoritative remaining refundable amount for a Confirmed payment, subtracting both
     * gateway-refunded amounts and all non-Rejected manual refund requests (C03/E01-09).
     */
    @Transactional(readOnly = true)
    public BigDecimal remainingRefundableAmount(Payment payment) {
        if (payment == null || payment.getPaymentId() == null) {
            return BigDecimal.ZERO;
        }
        return RefundBalance.remaining(
                payment,
                refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(
                        payment.getPaymentId()));
    }

    @Transactional(readOnly = true)
    public boolean existsByIdempotencyKey(String idempotencyKey) {
        return idempotencyKey != null
                && !idempotencyKey.isBlank()
                && refundRepository.findByIdempotencyKey(idempotencyKey.trim()).isPresent();
    }

    private void validateRefundMoneyPrecision(
            BigDecimal amount, String currency, String errorCode) {
        if (amount == null || currency == null) return;
        int scale = amount.stripTrailingZeros().scale();
        if ("VND".equalsIgnoreCase(currency.strip()) && scale > 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    errorCode,
                    "Số tiền hoàn bằng VND phải là số nguyên (không chứa phần thập phân).");
        }
        if (scale > 4) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    errorCode,
                    "Số tiền hoàn vượt quá độ chính xác thập phân tối đa được hỗ trợ (4 chữ số).");
        }
    }

    private List<RefundLine> validateRequestedLines(Payment payment, FinalSettlement settlement,
            RefundCreateRequest request) {
        if (request.getLines() == null || request.getLines().isEmpty()) return List.of();

        // All manual writers acquire the original Payment first and then source lines
        // in ascending ID order, even when the same invoice covers several Payments.
        var inputs = request.getLines().stream()
                .sorted(Comparator.comparing(RefundLineRequest::getInvoiceLineId)).toList();
        List<RefundLine> lines = new ArrayList<>();
        Set<UUID> lineIds = new HashSet<>();
        UUID invoiceId = null;
        BigDecimal total = BigDecimal.ZERO;
        for (var input : inputs) {
            UUID lineId = input.getInvoiceLineId();
            if (!lineIds.add(lineId)) {
                throw new BusinessException("REFUND_DUPLICATE_INVOICE_LINE", "Dòng hóa đơn bị trùng.");
            }
            var source = invoiceLineRepository.findByIdForUpdate(lineId)
                    .orElseThrow(() -> new ResourceNotFoundException("InvoiceLine", lineId));
            validateInvoiceContext(payment, settlement, source.getInvoice());
            if (invoiceId == null) invoiceId = source.getInvoice().getInvoiceId();
            if (!invoiceId.equals(source.getInvoice().getInvoiceId())) {
                throw new BusinessException("REFUND_INVOICE_MISMATCH", "Các dòng hoàn tiền phải thuộc cùng một hóa đơn.");
            }
            BigDecimal base = input.getBaseRefundAmount();
            BigDecimal tax = input.getTaxRefundAmount();
            if (base == null || tax == null || base.signum() < 0 || tax.signum() < 0
                    || base.add(tax).signum() <= 0) {
                throw new BusinessException("REFUND_INVALID_LINE_AMOUNT", "Số tiền hoàn trên dòng hóa đơn không hợp lệ.");
            }
            validateRefundMoneyPrecision(base, payment.getCurrency(), "REFUND_INVALID_LINE_AMOUNT");
            validateRefundMoneyPrecision(tax, payment.getCurrency(), "REFUND_INVALID_LINE_AMOUNT");
            BigDecimal reservedBase = BigDecimal.ZERO;
            BigDecimal reservedTax = BigDecimal.ZERO;
            for (var allocation : refundLineRepository.findAllocationsForLine(lineId)) {
                if (allocation.getRefund().getStatus() == RefundStatus.Rejected) continue;
                reservedBase = reservedBase.add(allocation.getBaseRefundAmount());
                reservedTax = reservedTax.add(allocation.getTaxRefundAmount());
            }
            if (base.add(reservedBase).compareTo(source.getBaseAmountSnapshot()) > 0
                    || tax.add(reservedTax).compareTo(source.getTaxAmountSnapshot()) > 0) {
                throw new BusinessException("REFUND_LINE_EXCEEDS_BALANCE",
                        "Số tiền hoàn vượt quá số dư có thể hoàn trên dòng hóa đơn.");
            }
            var line = new RefundLine();
            line.setInvoiceLine(source);
            line.setBaseRefundAmount(base);
            line.setTaxRefundAmount(tax);
            lines.add(line);
            total = total.add(base).add(tax);
        }
        if (total.compareTo(request.getRequestedAmount()) != 0) {
            throw new BusinessException("REFUND_LINE_TOTAL_MISMATCH", "Tổng tiền các dòng phải bằng số tiền yêu cầu hoàn.");
        }
        return lines;
    }

    private static boolean matchesRequestedLines(List<RefundLineRequest> requested, List<RefundLine> existing) {
        if (requested == null || requested.isEmpty()) return existing.isEmpty();
        if (requested.size() != existing.size()) return false;
        Map<UUID, RefundLine> byInvoiceLine = new HashMap<>();
        for (var line : existing) byInvoiceLine.put(line.getInvoiceLine().getInvoiceLineId(), line);
        for (var input : requested) {
            var line = byInvoiceLine.remove(input.getInvoiceLineId());
            if (line == null || input.getBaseRefundAmount().compareTo(line.getBaseRefundAmount()) != 0
                    || input.getTaxRefundAmount().compareTo(line.getTaxRefundAmount()) != 0) return false;
        }
        return byInvoiceLine.isEmpty();
    }

    @Transactional
    public RefundResponse approveRefund(
            UUID refundId, RefundApproveRequest request, UUID approvedByUserId) {
        if (approvedByUserId == null) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "REFUND_ACTOR_REQUIRED",
                    "Cần danh tính người phê duyệt yêu cầu hoàn tiền.");
        }
        User user =
                userRepository
                        .findById(approvedByUserId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                HttpStatus.FORBIDDEN,
                                                "REFUND_ACTOR_REQUIRED",
                                                "Không tìm thấy tài khoản người phê duyệt yêu cầu hoàn tiền."));

        if (request.getApprovedAmount() == null
                || request.getApprovedAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_APPROVED_AMOUNT",
                    "Approved amount must be strictly greater than 0");
        }

        Refund refund = lockRefundAggregate(refundId);

        validateRefundMoneyPrecision(
                request.getApprovedAmount(), refund.getCurrency(), "INVALID_APPROVED_AMOUNT");

        if (refund.getStatus() == RefundStatus.Approved) {
            UUID existingApprover =
                    refund.getApprovedByUser() != null
                            ? refund.getApprovedByUser().getUserId()
                            : null;
            if (approvedByUserId.equals(existingApprover)
                    && refund.getApprovedAmount() != null
                    && request.getApprovedAmount().compareTo(refund.getApprovedAmount()) == 0) {
                return toRefundResponse(refund, refundLineRepository.findByRefund_RefundId(refundId));
            }
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "REFUND_APPROVAL_CONFLICT",
                    "Yêu cầu hoàn tiền đã được phê duyệt với số tiền hoặc người duyệt khác.");
        }

        if (refund.getStatus() != RefundStatus.Requested) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REFUND_STATUS",
                    "Can only approve refunds in Requested status, current: " + refund.getStatus());
        }

        if (request.getApprovedAmount().compareTo(refund.getRequestedAmount()) > 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "APPROVED_AMOUNT_EXCEEDED",
                    "Approved amount cannot exceed requested amount of "
                            + refund.getRequestedAmount());
        }

        refund.setApprovedAmount(request.getApprovedAmount());
        refund.setApprovedByUser(user);
        refund.setApprovedAt(Instant.now());
        refund.setStatus(RefundStatus.Approved);

        Refund saved = refundRepository.save(refund);
        List<RefundLine> lines = refundLineRepository.findByRefund_RefundId(refundId);
        return toRefundResponse(saved, lines);
    }

    @Transactional
    public RefundResponse completeRefund(UUID refundId, RefundCompleteRequest request) {
        String reference = request != null ? request.getProcessorOrReceiptReference() : null;
        if (reference == null || reference.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REFUND_REFERENCE_REQUIRED",
                    "Cần mã biên lai hoặc mã giao dịch hoàn tiền.");
        }
        reference = reference.trim();
        if (reference.length() > MAX_REFERENCE_LENGTH) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "REFUND_REFERENCE_TOO_LONG",
                    "Mã biên lai hoặc giao dịch hoàn tiền không được vượt quá "
                            + MAX_REFERENCE_LENGTH
                            + " ký tự.");
        }

        // Approved C02/R01/R02 lock order: Booking (if booking-backed) -> Payment -> Refund -> Invoice.
        Refund refund = lockRefundAggregate(refundId);

        if (refund.getStatus() == RefundStatus.Completed) {
            String persistedRef =
                    refund.getProcessorOrReceiptReference() != null
                            ? refund.getProcessorOrReceiptReference().trim()
                            : null;
            if (!reference.equals(persistedRef)) {
                throw new BusinessException(HttpStatus.CONFLICT, "REFUND_COMPLETION_CONFLICT",
                        "Yêu cầu hoàn tiền đã hoàn tất với mã giao dịch khác.");
            }
            return toRefundResponse(refund, refundLineRepository.findByRefund_RefundId(refundId));
        }
        if (refund.getStatus() != RefundStatus.Approved) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_REFUND_STATUS",
                    "Can only complete refunds in Approved status, current: " + refund.getStatus());
        }
        // E02-07: Never fall back to requestedAmount when approval evidence is missing.
        if (refund.getApprovedAmount() == null
                || refund.getApprovedAmount().signum() <= 0
                || refund.getApprovedAt() == null) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "REFUND_APPROVAL_EVIDENCE_MISSING",
                    "Yêu cầu hoàn tiền thiếu bằng chứng phê duyệt hợp lệ nên chưa thể hoàn tất.");
        }

        // R02-BE-02 & R02-BE-05: Under Booking -> Payment -> Refund locks, recheck monetary
        // reservation (excluding self so this Approved refund is not subtracted twice) and
        // reject duplicate payout references across Completed refunds of the same original Payment.
        if (refund.getOriginalPayment() != null && refund.getOriginalPayment().getPaymentId() != null) {
            Payment originalPayment = refund.getOriginalPayment();
            List<Refund> siblingRefunds =
                    refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(
                            originalPayment.getPaymentId());
            String finalRef = reference;
            boolean duplicateRef =
                    siblingRefunds.stream()
                            .anyMatch(
                                    other ->
                                            other.getStatus() == RefundStatus.Completed
                                                    && !refundId.equals(other.getRefundId())
                                                    && other.getProcessorOrReceiptReference() != null
                                                    && finalRef.equals(
                                                            other.getProcessorOrReceiptReference()
                                                                    .trim()));
            if (duplicateRef) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "REFUND_DUPLICATE_REFERENCE",
                        "Mã chứng từ này đã được ghi nhận cho một khoản hoàn khác của cùng giao dịch thanh toán. Vui lòng kiểm tra lại chứng từ trước khi tiếp tục.");
            }
            List<Refund> otherRefunds =
                    siblingRefunds.stream()
                            .filter(other -> !refundId.equals(other.getRefundId()))
                            .toList();
            BigDecimal availableForSelf = RefundBalance.remaining(originalPayment, otherRefunds);
            if (refund.getApprovedAmount().compareTo(availableForSelf) > 0) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "REFUND_EXCEEDS_PAYMENT",
                        "Số tiền duyệt hoàn vượt quá hạn mức còn lại có thể hoàn của giao dịch thanh toán gốc.");
            }
        }

        List<RefundLine> lines = refundLineRepository.findByRefund_RefundId(refundId);
        BigDecimal amount = refund.getApprovedAmount();
        if (!lines.isEmpty()) {
            UUID invoiceId = lines.getFirst().getInvoiceLine().getInvoice().getInvoiceId();
            for (var line : lines) {
                var invoice = line.getInvoiceLine().getInvoice();
                validateInvoiceContext(refund.getOriginalPayment(), refund.getFinalSettlement(), invoice);
                if (!invoiceId.equals(invoice.getInvoiceId())) {
                    throw new BusinessException("REFUND_INVOICE_MISMATCH",
                            "Các dòng hoàn tiền phải thuộc cùng một hóa đơn.");
                }
            }
            var adjustment = invoiceService.generateAdjustmentInvoice(invoiceId, amount, refund.getRefundReason());
            refund.setAdjustmentInvoiceId(adjustment.getInvoiceId());
        } else {
            UUID bookingId = bookingId(refund.getOriginalPayment());
            if (bookingId != null) {
                invoiceRepository.findFirstByBooking_BookingIdOrderByVersionNoDesc(bookingId)
                        .ifPresent(invoice -> {
                            validateInvoiceContext(refund.getOriginalPayment(), refund.getFinalSettlement(), invoice);
                            var adjustment = invoiceService.generateAdjustmentInvoice(
                                    invoice.getInvoiceId(), amount, refund.getRefundReason());
                            refund.setAdjustmentInvoiceId(adjustment.getInvoiceId());
                        });
            }
        }

        refund.setProcessorOrReceiptReference(reference);
        refund.setCompletedAt(Instant.now());
        refund.setStatus(RefundStatus.Completed);
        return toRefundResponse(refundRepository.save(refund), lines);
    }

    private static UUID bookingId(Payment payment) {
        if (payment == null) return null;
        if (payment.getBooking() != null) return payment.getBooking().getBookingId();
        return payment.getInstallment() == null || payment.getInstallment().getBooking() == null
                ? null : payment.getInstallment().getBooking().getBookingId();
    }

    private static void validateInvoiceContext(Payment payment, FinalSettlement settlement, Invoice invoice) {
        UUID expectedBooking = bookingId(payment);
        var paymentAccount = payment.getOnboardAccount();
        boolean matches = expectedBooking != null
                ? invoice.getBooking() != null && expectedBooking.equals(invoice.getBooking().getBookingId())
                : paymentAccount != null && invoice.getOnboardAccount() != null
                        && paymentAccount.getOnboardAccountId().equals(invoice.getOnboardAccount().getOnboardAccountId());
        if (!matches || payment.getCurrency() == null || invoice.getCurrency() == null
                || !payment.getCurrency().strip().equalsIgnoreCase(invoice.getCurrency().strip())
                || (settlement != null && settlement.getFinalInvoice() != null
                    && !settlement.getFinalInvoice().getInvoiceId().equals(invoice.getInvoiceId()))) {
            throw new BusinessException("REFUND_INVOICE_MISMATCH",
                    "Hóa đơn không thuộc giao dịch thanh toán hoặc không cùng đơn vị tiền tệ.");
        }
    }

    @Transactional
    public RefundResponse rejectRefund(UUID refundId, String reason, UUID actorId) {
        if (actorId == null) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "REFUND_ACTOR_REQUIRED",
                    "Cần danh tính người từ chối yêu cầu hoàn tiền.");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REFUND_REJECTION_REASON_REQUIRED",
                    "Lý do từ chối hoàn tiền là bắt buộc.");
        }
        String normalizedReason = reason.strip();
        Refund refund = lockRefundAggregate(refundId);

        if (refund.getStatus() == RefundStatus.Rejected
                && actorId.equals(refund.getRejectedByUserId())
                && normalizedReason.equals(refund.getRejectionReason())) {
            return toRefundResponse(refund, refundLineRepository.findByRefund_RefundId(refundId));
        }
        if (refund.getStatus() != RefundStatus.Requested
                && refund.getStatus() != RefundStatus.Approved) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_REFUND_STATUS",
                    "Cannot reject refund in status " + refund.getStatus());
        }

        refund.setStatus(RefundStatus.Rejected);
        refund.setRejectionReason(normalizedReason);
        refund.setRejectedByUserId(actorId);
        refund.setRejectedAt(Instant.now());
        Refund saved = refundRepository.save(refund);
        List<RefundLine> lines = refundLineRepository.findByRefund_RefundId(refundId);
        return toRefundResponse(saved, lines);
    }

    @Transactional(readOnly = true)
    public RefundResponse getRefund(UUID refundId) {
        Refund refund =
                refundRepository
                        .findById(refundId)
                        .orElseThrow(() -> new ResourceNotFoundException("Refund", refundId));
        List<RefundLine> lines = refundLineRepository.findByRefund_RefundId(refundId);
        return toRefundResponse(refund, lines);
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> getRefundsForBooking(UUID bookingId) {
        List<Refund> refunds = refundRepository.findForBooking(bookingId);
        return refunds.stream()
                .map(
                        r ->
                                toRefundResponse(
                                        r,
                                        refundLineRepository.findByRefund_RefundId(
                                                r.getRefundId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<RefundResponse> getRefundsForPayment(UUID paymentId) {
        List<Refund> refunds =
                refundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc(paymentId);
        return refunds.stream()
                .map(
                        r ->
                                toRefundResponse(
                                        r,
                                        refundLineRepository.findByRefund_RefundId(
                                                r.getRefundId())))
                .toList();
    }

    private RefundResponse toRefundResponse(Refund r, List<RefundLine> lines) {
        List<RefundLineResponse> lineResponses =
                lines.stream()
                        .map(
                                l ->
                                        RefundLineResponse.builder()
                                                .refundLineId(l.getRefundLineId())
                                                .refundId(r.getRefundId())
                                                .invoiceLineId(
                                                        l.getInvoiceLine() != null
                                                                ? l.getInvoiceLine()
                                                                        .getInvoiceLineId()
                                                                : null)
                                                .baseRefundAmount(l.getBaseRefundAmount())
                                                .taxRefundAmount(l.getTaxRefundAmount())
                                                .reversalChargeId(
                                                        l.getReversalCharge() != null
                                                                ? l.getReversalCharge()
                                                                        .getChargeId()
                                                                : null)
                                                .build())
                        .toList();

        return RefundResponse.builder()
                .refundId(r.getRefundId())
                .originalPaymentId(
                        r.getOriginalPayment() != null
                                ? r.getOriginalPayment().getPaymentId()
                                : null)
                .finalSettlementId(
                        r.getFinalSettlement() != null
                                ? r.getFinalSettlement().getFinalSettlementId()
                                : null)
                .refundReason(r.getRefundReason())
                .requestedAmount(r.getRequestedAmount())
                .approvedAmount(r.getApprovedAmount())
                .currency(r.getCurrency())
                .requestedAt(r.getRequestedAt())
                .approvedByUserId(
                        r.getApprovedByUser() != null ? r.getApprovedByUser().getUserId() : null)
                .approvedAt(r.getApprovedAt())
                .rejectionReason(r.getRejectionReason())
                .rejectedByUserId(r.getRejectedByUserId())
                .rejectedAt(r.getRejectedAt())
                .adjustmentInvoiceId(r.getAdjustmentInvoiceId())
                .completedAt(r.getCompletedAt())
                .processorOrReceiptReference(r.getProcessorOrReceiptReference())
                .status(r.getStatus())
                .idempotencyKey(r.getIdempotencyKey())
                .lines(lineResponses)
                .build();
    }
}
