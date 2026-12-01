package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.service.BookingService;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.payment.config.SepayProperties;
import com.casms.payment.dto.request.PaymentConfirmRequest;
import com.casms.payment.dto.request.SepayCheckoutRequest;
import com.casms.payment.dto.request.SepayReconciliationResolveRequest;
import com.casms.payment.dto.request.SepayWebhookPayload;
import com.casms.payment.dto.response.BookingPaymentOptionsResponse;
import com.casms.payment.dto.response.SepayCheckoutResponse;
import com.casms.payment.dto.response.SepayTransactionResponse;
import com.casms.payment.dto.response.SepayWebhookResponse;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.entity.SepayTransaction;
import com.casms.payment.enums.InstallmentStatus;
import com.casms.payment.enums.InstallmentType;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.PaymentType;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.enums.SepayReconciliationAction;
import com.casms.payment.enums.SepayReconciliationStatus;
import com.casms.payment.enums.SepayTransactionStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.payment.repository.SepayReconciliationAuditRepository;
import com.casms.payment.repository.SepayTransactionRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class SepayVietQrFlowAndReconciliationTest {

    @Mock private SepayProperties sepayProperties;
    @Mock private PaymentRepository paymentRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private InstallmentRepository installmentRepository;
    @Mock private SepayTransactionRepository sepayTransactionRepository;
    @Mock private SepayReconciliationAuditRepository auditRepository;
    @Mock private RefundRepository refundRepository;
    @Mock private BookingContractRepository bookingContractRepository;
    @Mock private PaymentService paymentService;
    @Mock private BookingService bookingService;

    private SepayWebhookIngestionService ingestionService;
    private SepayService sepayService;
    private SepayReconciliationService reconciliationService;

    private UUID ownerId;
    private UUID otherUserId;
    private UUID bookingId;
    private Booking vndBooking;
    private Installment stage1;
    private Installment stage2;
    private Installment stage3;

    @BeforeEach
    void setUp() {
        ingestionService =
                new SepayWebhookIngestionService(
                        sepayProperties,
                        sepayTransactionRepository,
                        auditRepository,
                        paymentRepository,
                        bookingRepository,
                        refundRepository,
                        paymentService);
        sepayService =
                new SepayService(
                        sepayProperties,
                        paymentRepository,
                        bookingRepository,
                        installmentRepository,
                        sepayTransactionRepository,
                        refundRepository,
                        bookingContractRepository,
                        paymentService,
                        bookingService,
                        ingestionService);
        reconciliationService =
                new SepayReconciliationService(
                        sepayTransactionRepository,
                        auditRepository,
                        bookingRepository,
                        paymentRepository,
                        installmentRepository,
                        refundRepository,
                        paymentService,
                        ingestionService);

        ownerId = UUID.randomUUID();
        otherUserId = UUID.randomUUID();
        bookingId = UUID.randomUUID();

        User owner = new User();
        owner.setUserId(ownerId);
        owner.setUsername("passenger_a");

        vndBooking = new Booking();
        vndBooking.setBookingId(bookingId);
        vndBooking.setBookingReference("BK-8801");
        vndBooking.setBookingStatus(BookingStatus.Draft);
        vndBooking.setCurrency("VND");
        vndBooking.setAgreedFareAmount(new BigDecimal("10000000"));
        vndBooking.setRequiredDepositAmount(new BigDecimal("3000000"));
        vndBooking.setHoldExpiresAt(Instant.now().plusSeconds(3600));
        vndBooking.setBookedByUser(owner);

        stage1 = buildInstallment(1, InstallmentType.Deposit, "3000000", 86400);
        stage2 = buildInstallment(2, InstallmentType.Deposit, "4000000", 86400 * 10);
        stage3 = buildInstallment(3, InstallmentType.FinalFare, "3000000", 86400 * 20);

        lenient().when(sepayProperties.isEnabled()).thenReturn(true);
        lenient().when(sepayProperties.getBankName()).thenReturn("MBBank");
        lenient().when(sepayProperties.getAccountNumber()).thenReturn("0901452366");
        lenient().when(sepayProperties.getAccountName()).thenReturn("CASMS CRUISE");
        lenient().when(sepayProperties.getQrTemplate()).thenReturn("compact");
        lenient().when(sepayProperties.getUsdToVndRate()).thenReturn(new BigDecimal("25400"));
        lenient().when(refundRepository.findForBooking(any())).thenReturn(List.of());
        lenient().when(bookingContractRepository.findByBookingBookingId(any())).thenReturn(Optional.empty());
        lenient().when(paymentRepository.findActivePendingSepayVietQrForBooking(any())).thenReturn(List.of());
    }

    private Installment buildInstallment(
            int seq, InstallmentType type, String amount, long plusSeconds) {
        Installment inst = new Installment();
        inst.setInstallmentId(UUID.randomUUID());
        inst.setBooking(vndBooking);
        inst.setSequenceNo(seq);
        inst.setInstallmentType(type);
        inst.setRequiredAmount(new BigDecimal(amount));
        inst.setCurrency("VND");
        inst.setStatus(InstallmentStatus.Scheduled);
        inst.setDueAt(Instant.now().plusSeconds(plusSeconds));
        return inst;
    }

    @Test
    @DisplayName("PAY-01: STAGES VND options & checkout khớp số tiền chính xác và trừ hoàn tiền hoàn tất")
    void pay01_StagesVnd_CanonicalCalculationAndCompletedRefundDeduction() {
        Payment paidStage1 = new Payment();
        paidStage1.setPaymentId(UUID.randomUUID());
        paidStage1.setBooking(vndBooking);
        paidStage1.setInstallment(stage1);
        paidStage1.setOperationType(PaymentOperationType.Collect);
        paidStage1.setPaymentMethod(PaymentMethod.Sepay);
        paidStage1.setCurrency("VND");
        paidStage1.setStatus(PaymentStatus.Confirmed);
        paidStage1.setConfirmedAmount(new BigDecimal("3000000"));
        paidStage1.setConfirmedAt(Instant.now().minusSeconds(300));
        paidStage1.setProcessorReference("SEPAY-10001");

        Refund partialRefund = new Refund();
        partialRefund.setStatus(RefundStatus.Completed);
        partialRefund.setApprovedAmount(new BigDecimal("500000"));
        partialRefund.setCurrency("VND");
        partialRefund.setCompletedAt(Instant.now().minusSeconds(100));
        partialRefund.setProcessorOrReceiptReference("REF-001");

        BookingContract contract = new BookingContract();
        contract.setStatus(BookingContractStatus.Accepted);

        when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(vndBooking));
        when(bookingContractRepository.findByBookingBookingId(bookingId)).thenReturn(Optional.of(contract));
        when(paymentRepository.findForBookingReadOnly(bookingId)).thenReturn(List.of(paidStage1));
        when(refundRepository.findForBooking(bookingId)).thenReturn(List.of(partialRefund));
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(bookingId))
                .thenReturn(List.of(stage1, stage2, stage3));

        BookingPaymentOptionsResponse options =
                sepayService.getPaymentOptions(bookingId, ownerId, false);

        assertTrue(options.isVietQrEligible());
        assertEquals(PaymentPlan.STAGES, options.getConfiguredPaymentPlan());
        assertEquals(BookingContractStatus.Accepted, options.getContractStatus());
        assertEquals(0, new BigDecimal("2500000").compareTo(options.getTotalPaidAmountVnd()));
        assertEquals(0, new BigDecimal("7500000").compareTo(options.getOutstandingBalanceVnd()));
        assertNotNull(options.getRecommendedOption());
        assertEquals(PaymentType.STAGE, options.getRecommendedOption().getPaymentType());
        assertEquals(1, options.getRecommendedOption().getSequenceNo());
        assertEquals(0, new BigDecimal("500000").compareTo(options.getRecommendedOption().getAmountVnd()));
        assertEquals(stage1.getDueAt(), options.getRecommendedOption().getDueAt());
    }

    @Test
    @DisplayName("PAY-02: Số dư thay đổi từ lúc mở trang -> checkout từ chối 409 PAYMENT_BALANCE_CHANGED; đơn hết hạn/hủy bị khóa")
    void pay02_StaleBalanceConflictAndIneligibleBookings() {
        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(vndBooking));
        when(paymentRepository.findForBookingReadOnly(bookingId)).thenReturn(List.of());
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(bookingId))
                .thenReturn(List.of(stage1, stage2, stage3));

        SepayCheckoutRequest staleReq = new SepayCheckoutRequest();
        staleReq.setBookingId(bookingId);
        staleReq.setPaymentType(PaymentType.STAGE);
        staleReq.setSequenceNo(1);
        staleReq.setExpectedOutstandingBalance(new BigDecimal("9000000")); // Lệch với 10,000,000 hiện tại

        BusinessException conflict =
                assertThrows(
                        BusinessException.class,
                        () -> sepayService.createCheckout(staleReq, ownerId, false));
        assertEquals("PAYMENT_BALANCE_CHANGED", conflict.getCode());

        // Đơn hết hạn giữ chỗ không được mở nút VietQR trong options và bị chặn khi checkout
        vndBooking.setHoldExpiresAt(Instant.now().minusSeconds(60));
        when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(vndBooking));
        BookingPaymentOptionsResponse expiredOptions =
                sepayService.getPaymentOptions(bookingId, ownerId, false);
        assertFalse(expiredOptions.isVietQrEligible());
        assertEquals("BOOKING_HOLD_EXPIRED", expiredOptions.getIneligibleCode());

        BusinessException expiredEx =
                assertThrows(
                        BusinessException.class,
                        () -> sepayService.createCheckout(staleReq, ownerId, false));
        assertEquals("BOOKING_HOLD_EXPIRED", expiredEx.getCode());
    }

    @Test
    @DisplayName("PAY-03: Idempotency key trùng phạm vi trả lệnh cố định; sai phạm vi trả 409 IDEMPOTENCY_KEY_CONFLICT")
    void pay03_IdempotencyScopeAndImmutablePendingOrder() {
        Payment existing = new Payment();
        existing.setPaymentId(UUID.randomUUID());
        existing.setBooking(vndBooking);
        existing.setInstallment(stage1);
        existing.setCheckoutPaymentType(PaymentType.STAGE);
        existing.setPaymentMethod(PaymentMethod.Sepay);
        existing.setProvider("SEPAY_VIETQR");
        existing.setCurrency("VND");
        existing.setOriginalCurrency("VND");
        existing.setOriginalAmount(new BigDecimal("3000000"));
        existing.setRequestedAmount(new BigDecimal("3000000"));
        existing.setStatus(PaymentStatus.Pending);
        existing.setIdempotencyKey("KEY-STAGE-1");
        existing.setInternalReceiptReference("CASMS BK8801S1");
        existing.setQrCodeUrl("https://qr.sepay.vn/img?acc=0901452366&bank=MBBank&amount=3000000&des=CASMS+BK8801S1&template=compact");
        existing.setRequestedAt(Instant.now().minusSeconds(20));

        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(vndBooking));
        when(paymentRepository.findForBookingReadOnly(bookingId)).thenReturn(List.of());
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(bookingId))
                .thenReturn(List.of(stage1, stage2, stage3));
        when(paymentRepository.findByIdempotencyKey("KEY-STAGE-1")).thenReturn(Optional.of(existing));

        // 1. Gọi lại cùng khóa, cùng đợt -> trả đúng lệnh cố định không save/mutate
        SepayCheckoutRequest retryReq = new SepayCheckoutRequest();
        retryReq.setBookingId(bookingId);
        retryReq.setPaymentType(PaymentType.STAGE);
        retryReq.setSequenceNo(1);
        retryReq.setIdempotencyKey("KEY-STAGE-1");
        retryReq.setCurrency("VND");

        SepayCheckoutResponse sameResp = sepayService.createCheckout(retryReq, ownerId, false);
        assertEquals(existing.getPaymentId(), sameResp.getPaymentId());
        assertEquals("CASMS BK8801S1", sameResp.getTransferContent());
        verify(paymentRepository, never()).save(any());

        // 2. Dùng cùng khóa nhưng đổi sang FULL -> 409 IDEMPOTENCY_KEY_CONFLICT
        SepayCheckoutRequest mismatchReq = new SepayCheckoutRequest();
        mismatchReq.setBookingId(bookingId);
        mismatchReq.setPaymentType(PaymentType.FULL);
        mismatchReq.setIdempotencyKey("KEY-STAGE-1");
        mismatchReq.setCurrency("VND");

        BusinessException conflict =
                assertThrows(
                        BusinessException.class,
                        () -> sepayService.createCheckout(mismatchReq, ownerId, false));
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", conflict.getCode());
    }

    @Test
    @DisplayName("PAY-04: Phân tách quyền chủ đặt chỗ, khách khác, booking không chủ và Finance")
    void pay04_OwnershipAndFinancePermissionIsolation() {
        when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(vndBooking));
        when(paymentRepository.findForBookingReadOnly(bookingId)).thenReturn(List.of());
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(bookingId))
                .thenReturn(List.of(stage1, stage2, stage3));

        // Chủ booking đọc được
        assertNotNull(sepayService.getPaymentOptions(bookingId, ownerId, false));

        // Khách khác bị chặn
        assertThrows(
                AccessDeniedException.class,
                () -> sepayService.getPaymentOptions(bookingId, otherUserId, false));

        // Finance (canReadAll=true) đọc được
        assertNotNull(sepayService.getPaymentOptions(bookingId, otherUserId, true));

        // Booking không có chủ: khách/ẩn danh bị chặn, chỉ Finance có quyền mới được đọc
        vndBooking.setBookedByUser(null);
        assertThrows(
                AccessDeniedException.class,
                () -> sepayService.getPaymentOptions(bookingId, ownerId, false));
        assertThrows(
                AccessDeniedException.class,
                () -> sepayService.getPaymentOptions(bookingId, null, false));
        assertNotNull(sepayService.getPaymentOptions(bookingId, otherUserId, true));
    }

    @Test
    @DisplayName("PAY-05 & PAY-06: Webhook khớp chính xác 100% VND ghi sổ đúng 1 lần; trùng lặp đồng thời bị khử trùng")
    void pay05_pay06_ExactMatchAndConcurrentDuplicateDedupe() {
        Payment pending = new Payment();
        pending.setPaymentId(UUID.randomUUID());
        pending.setBooking(vndBooking);
        pending.setInstallment(stage1);
        pending.setCheckoutPaymentType(PaymentType.STAGE);
        pending.setPaymentMethod(PaymentMethod.Sepay);
        pending.setProvider("SEPAY_VIETQR");
        pending.setCurrency("VND");
        pending.setRequestedAmount(new BigDecimal("3000000"));
        pending.setStatus(PaymentStatus.Pending);
        pending.setInternalReceiptReference("CASMS BK8801S1");
        pending.setRequestedAt(Instant.now());

        UUID txId = UUID.randomUUID();
        SepayTransaction persistedTx = new SepayTransaction();
        persistedTx.setId(txId);
        persistedTx.setSepayId(555001L);
        persistedTx.setTransferType("in");
        persistedTx.setAccountNumber("0901452366");
        persistedTx.setTransferAmount(new BigDecimal("3000000"));
        persistedTx.setCurrency("VND");
        persistedTx.setContent("CASMS BK8801S1");
        persistedTx.setStatus(SepayTransactionStatus.RECEIVED);
        persistedTx.setReconciliationStatus(SepayReconciliationStatus.NONE);

        // Giả lập race condition khi 2 webhook đến cùng lúc: saveAndFlush ném DataIntegrityViolationException
        SepayWebhookPayload payload = new SepayWebhookPayload();
        payload.setId(555001L);
        payload.setTransferType("in");
        payload.setAccountNumber("0901452366");
        payload.setTransferAmount(new BigDecimal("3000000"));
        payload.setContent("CASMS BK8801S1");

        when(sepayTransactionRepository.findBySepayId(555001L))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(persistedTx));
        when(sepayTransactionRepository.saveAndFlush(any(SepayTransaction.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate sepay_id"));

        var raceResult = ingestionService.ingestEvent(payload);
        assertFalse(raceResult.newlyCreated());
        assertEquals(txId, raceResult.transactionId());

        // Pha 2: Khớp chính xác -> confirmPayment đúng 1 lần
        when(sepayTransactionRepository.findByIdForUpdate(txId)).thenReturn(Optional.of(persistedTx));
        when(paymentRepository.findByStatusAndPaymentMethod(PaymentStatus.Pending, PaymentMethod.Sepay))
                .thenReturn(List.of(pending));
        when(paymentRepository.findByIdForUpdate(pending.getPaymentId())).thenReturn(Optional.of(pending));
        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(vndBooking));
        when(paymentRepository.findForBooking(bookingId)).thenReturn(List.of());
        when(sepayTransactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        SepayWebhookResponse resp = ingestionService.postTransaction(txId);
        assertTrue(resp.isSuccess());
        assertEquals(SepayTransactionStatus.PROCESSED, persistedTx.getStatus());
        assertNotNull(persistedTx.getPostedAt());
        verify(paymentService, times(1))
                .confirmPayment(eq(pending.getPaymentId()), any(PaymentConfirmRequest.class));

        // Gọi lại lần 2 -> không gọi confirmPayment thêm lần nào
        SepayWebhookResponse replay = ingestionService.postTransaction(txId);
        assertEquals("Transaction already processed", replay.getMessage());
        verify(paymentService, times(1)).confirmPayment(any(), any());
    }

    @Test
    @DisplayName("PAY-07: Thiếu tiền, dư tiền, sai mã, đơn đã hủy hoặc hết hạn đều vào đối soát Finance; không tự hồi sinh")
    void pay07_ExceptionsGoToReconciliationWithoutResurrectingBooking() {
        Payment pending = new Payment();
        pending.setPaymentId(UUID.randomUUID());
        pending.setBooking(vndBooking);
        pending.setInstallment(stage1);
        pending.setPaymentMethod(PaymentMethod.Sepay);
        pending.setProvider("SEPAY_VIETQR");
        pending.setCurrency("VND");
        pending.setRequestedAmount(new BigDecimal("3000000"));
        pending.setStatus(PaymentStatus.Pending);
        pending.setInternalReceiptReference("CASMS BK8801S1");
        pending.setRequestedAt(Instant.now());

        when(paymentRepository.findByStatusAndPaymentMethod(PaymentStatus.Pending, PaymentMethod.Sepay))
                .thenReturn(List.of(pending));
        when(paymentRepository.findByIdForUpdate(pending.getPaymentId())).thenReturn(Optional.of(pending));
        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(vndBooking));
        when(paymentRepository.findForBooking(bookingId)).thenReturn(List.of());
        when(sepayTransactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // Case 1: Thiếu 1 đồng (2,999,999 vs 3,000,000) -> AMOUNT_MISMATCH / UNDERPAID
        SepayTransaction underpaid = buildReceivedTx(701L, "2999999", "CASMS BK8801S1");
        when(sepayTransactionRepository.findByIdForUpdate(underpaid.getId())).thenReturn(Optional.of(underpaid));
        ingestionService.postTransaction(underpaid.getId());
        assertEquals(SepayTransactionStatus.AMOUNT_MISMATCH, underpaid.getStatus());
        assertEquals("UNDERPAID", underpaid.getExceptionCode());
        assertEquals(SepayReconciliationStatus.PENDING_REVIEW, underpaid.getReconciliationStatus());

        // Case 2: Dư tiền (3,500,000 vs 3,000,000) -> AMOUNT_MISMATCH / OVERPAID (không tự phân bổ trên VietQR)
        SepayTransaction overpaid = buildReceivedTx(702L, "3500000", "CASMS BK8801S1");
        when(sepayTransactionRepository.findByIdForUpdate(overpaid.getId())).thenReturn(Optional.of(overpaid));
        ingestionService.postTransaction(overpaid.getId());
        assertEquals(SepayTransactionStatus.AMOUNT_MISMATCH, overpaid.getStatus());
        assertEquals("OVERPAID", overpaid.getExceptionCode());
        assertEquals(SepayReconciliationStatus.PENDING_REVIEW, overpaid.getReconciliationStatus());

        // Case 3: Đặt chỗ đã hủy -> RECONCILIATION_REQUIRED / BOOKING_CANCELLED (không tự hồi sinh)
        vndBooking.setBookingStatus(BookingStatus.Cancelled);
        SepayTransaction lateCancel = buildReceivedTx(703L, "3000000", "CASMS BK8801S1");
        when(sepayTransactionRepository.findByIdForUpdate(lateCancel.getId())).thenReturn(Optional.of(lateCancel));
        ingestionService.postTransaction(lateCancel.getId());
        assertEquals(SepayTransactionStatus.RECONCILIATION_REQUIRED, lateCancel.getStatus());
        assertEquals("BOOKING_CANCELLED", lateCancel.getExceptionCode());
        assertEquals(BookingStatus.Cancelled, vndBooking.getBookingStatus());

        verify(paymentService, never()).confirmPayment(any(), any());
    }

    @Test
    @DisplayName("BE-03 Finance Reconciliation: Lưu audit đầy đủ và chống xử lý lặp 409 RECONCILIATION_ALREADY_RESOLVED")
    void financeReconciliation_AuditedAndPreventsDoubleResolution() {
        SepayTransaction exceptionTx = buildReceivedTx(801L, "3500000", "CASMS BK8801S1");
        exceptionTx.setStatus(SepayTransactionStatus.AMOUNT_MISMATCH);
        exceptionTx.setExceptionCode("OVERPAID");
        exceptionTx.setReconciliationStatus(SepayReconciliationStatus.PENDING_REVIEW);
        exceptionTx.setBooking(vndBooking);

        when(sepayTransactionRepository.findByIdForUpdate(exceptionTx.getId()))
                .thenReturn(Optional.of(exceptionTx));
        when(sepayTransactionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(auditRepository.findBySepayTransactionIdOrderByCreatedAtAsc(exceptionTx.getId()))
                .thenReturn(List.of());

        SepayReconciliationResolveRequest req = new SepayReconciliationResolveRequest();
        req.setAction(SepayReconciliationAction.MARK_FOR_REFUND);
        req.setReason("Khách chuyển dư 500,000 VND, chuyển quy trình hoàn tiền sau đối chiếu sao kê.");
        req.setEvidenceReference("BB-DOISOAT-2026-01");

        UUID financeUserId = UUID.randomUUID();
        SepayTransactionResponse resolved =
                reconciliationService.resolve(
                        exceptionTx.getId(), req, financeUserId, "finance_officer_1");

        assertEquals(SepayReconciliationStatus.RESOLVED, resolved.getReconciliationStatus());
        assertEquals(SepayReconciliationAction.MARK_FOR_REFUND, resolved.getReconciliationAction());
        assertEquals("finance_officer_1", resolved.getReconciledByUsername());
        assertEquals("BB-DOISOAT-2026-01", resolved.getReconciliationEvidenceRef());
        verify(auditRepository, times(1)).save(any());

        // Gọi đối soát lần 2 -> bị chặn chống xử lý lặp
        BusinessException doubleResolve =
                assertThrows(
                        BusinessException.class,
                        () ->
                                reconciliationService.resolve(
                                        exceptionTx.getId(), req, financeUserId, "finance_officer_1"));
        assertEquals("RECONCILIATION_ALREADY_RESOLVED", doubleResolve.getCode());
    }

    private SepayTransaction buildReceivedTx(Long sepayId, String amount, String content) {
        SepayTransaction tx = new SepayTransaction();
        tx.setId(UUID.randomUUID());
        tx.setSepayId(sepayId);
        tx.setTransferType("in");
        tx.setAccountNumber("0901452366");
        tx.setTransferAmount(new BigDecimal(amount));
        tx.setCurrency("VND");
        tx.setContent(content);
        tx.setReferenceCode("FT-" + sepayId);
        tx.setStatus(SepayTransactionStatus.RECEIVED);
        tx.setReconciliationStatus(SepayReconciliationStatus.NONE);
        tx.setCreatedAt(Instant.now());
        return tx;
    }
}
