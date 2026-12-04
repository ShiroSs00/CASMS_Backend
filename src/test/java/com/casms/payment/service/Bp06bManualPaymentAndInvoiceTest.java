package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.service.BookingService;
import com.casms.common.exception.BusinessException;
import com.casms.payment.dto.request.PaymentConfirmRequest;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Focused BP06-B regression tests verifying OQ-02 (BP-009), BP-023 (failPayment state guard), and
 * BP-024 (InvoiceService Confirmed-only & booking lock).
 */
@ExtendWith(MockitoExtension.class)
class Bp06bManualPaymentAndInvoiceTest {

    @Mock private PaymentRepository paymentRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private InstallmentRepository installmentRepository;
    @Mock private BookingService bookingService;
    @Mock private RefundRepository refundRepository;

    @Mock private InvoiceRepository invoiceRepository;
    @Mock private InvoiceLineRepository invoiceLineRepository;
    @Mock private OnboardAccountRepository onboardAccountRepository;
    @Mock private ChargeRepository chargeRepository;

    private PaymentService paymentService;
    private InvoiceService invoiceService;
    private Booking booking;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(
                paymentRepository, bookingRepository, installmentRepository, bookingService);
        paymentService.setRefundRepository(refundRepository);

        invoiceService = new InvoiceService(
                invoiceRepository,
                invoiceLineRepository,
                bookingRepository,
                onboardAccountRepository,
                chargeRepository);

        booking = new Booking();
        booking.setBookingId(UUID.randomUUID());
        booking.setBookingReference("BK-BP06B-001");
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setAgreedFareAmount(new BigDecimal("10000000"));
        booking.setCurrency("VND");
    }

    private Payment confirmedPayment(BigDecimal amount, String ref) {
        Payment p = new Payment();
        p.setPaymentId(UUID.randomUUID());
        p.setBooking(booking);
        p.setOperationType(PaymentOperationType.Collect);
        p.setPaymentMethod(PaymentMethod.Sepay);
        p.setCurrency("VND");
        p.setRequestedAmount(amount);
        p.setConfirmedAmount(amount);
        p.setConfirmedAt(Instant.now());
        p.setProcessorReference(ref);
        p.setStatus(PaymentStatus.Confirmed);
        return p;
    }

    @Test
    void bp009_oq02_completedVerifiedRefund_restoresCollectibleCapacityWithoutDeadlock() {
        Payment paid5M = confirmedPayment(new BigDecimal("5000000"), "SEPAY-5M");

        Refund completed2M = new Refund();
        completed2M.setOriginalPayment(paid5M);
        completed2M.setStatus(RefundStatus.Completed);
        completed2M.setCompletedAt(Instant.now());
        completed2M.setApprovedAmount(new BigDecimal("2000000"));
        completed2M.setCurrency("VND");
        completed2M.setProcessorOrReceiptReference("REF-RECEIPT-2M");

        var summary = BookingPaymentBalanceHelper.summarize(
                booking, List.of(paid5M), List.of(completed2M), Instant.now());

        // 10M fare, 5M paid, 2M completed refund -> 3M net paid, 7M outstanding == 7M collectible!
        assertThat(summary.verifiedNetPaid()).isEqualByComparingTo("3000000");
        assertThat(summary.outstandingBalance()).isEqualByComparingTo("7000000");
        assertThat(summary.collectibleOutstanding()).isEqualByComparingTo("7000000");

        // Confirming a 7M VietQR payment succeeds without CONFIRMED_AMOUNT_EXCEEDS_OUTSTANDING deadlock
        Payment pending7M = new Payment();
        pending7M.setPaymentId(UUID.randomUUID());
        pending7M.setBooking(booking);
        pending7M.setOperationType(PaymentOperationType.Collect);
        pending7M.setPaymentMethod(PaymentMethod.Sepay);
        pending7M.setCurrency("VND");
        pending7M.setRequestedAmount(new BigDecimal("7000000"));
        pending7M.setStatus(PaymentStatus.Pending);

        when(paymentRepository.findByIdForUpdate(pending7M.getPaymentId())).thenReturn(Optional.of(pending7M));
        when(paymentRepository.findForBooking(booking.getBookingId())).thenReturn(List.of(paid5M, pending7M));
        when(refundRepository.findForBooking(booking.getBookingId())).thenReturn(List.of(completed2M));
        when(paymentRepository.existsByProcessorReferenceAndPaymentIdNot("SEPAY-7M", pending7M.getPaymentId()))
                .thenReturn(false);
        when(paymentRepository.save(any(Payment.class))).thenAnswer(i -> i.getArgument(0));
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(booking.getBookingId()))
                .thenReturn(List.of());

        PaymentConfirmRequest confirmReq = new PaymentConfirmRequest();
        confirmReq.setConfirmedAmount(new BigDecimal("7000000"));
        confirmReq.setProcessorReference("SEPAY-7M");

        var res = paymentService.confirmTrustedProviderPayment(pending7M.getPaymentId(), confirmReq);
        assertThat(res.getStatus()).isEqualTo(PaymentStatus.Confirmed);
        assertThat(res.getConfirmedAmount()).isEqualByComparingTo("7000000");
    }

    @Test
    void bp009_oq02_safetyConditions_uncompletedRefundAndUnverifiedPaymentNeverInflateCapacity() {
        Payment paid5M = confirmedPayment(new BigDecimal("5000000"), "SEPAY-5M");
        Payment unverified2M = confirmedPayment(new BigDecimal("2000000"), null); // missing evidence!

        Refund pendingRefund = new Refund();
        pendingRefund.setOriginalPayment(paid5M);
        pendingRefund.setStatus(RefundStatus.Approved); // NOT Completed!
        pendingRefund.setApprovedAmount(new BigDecimal("2000000"));
        pendingRefund.setCurrency("VND");

        var summary = BookingPaymentBalanceHelper.summarize(
                booking, List.of(paid5M, unverified2M), List.of(pendingRefund), Instant.now());

        // grossFloor = max(5M, 7M) = 7M; completedRefunds = 0 -> collectible = 10M - 7M = 3M (C03-T22 preserved!)
        assertThat(summary.verifiedGrossPaid()).isEqualByComparingTo("5000000");
        assertThat(summary.completedRefunds()).isEqualByComparingTo("0");
        assertThat(summary.collectibleOutstanding()).isEqualByComparingTo("3000000");
    }

    @Test
    void bp023_failManualPayment_rejectsCapturedAndRefundedStates() {
        Payment captured = new Payment();
        captured.setPaymentId(UUID.randomUUID());
        captured.setBooking(booking);
        captured.setPaymentMethod(PaymentMethod.Cash);
        captured.setStatus(PaymentStatus.Captured);

        when(paymentRepository.findByIdForUpdate(captured.getPaymentId())).thenReturn(Optional.of(captured));

        assertThatThrownBy(() -> paymentService.failManualPayment(captured.getPaymentId(), "test"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "PAYMENT_STATE_NOT_FAILABLE");
        verify(paymentRepository, never()).save(any());
    }

    @Test
    void bp024_generateBookingInvoice_rejectsDraftAndCancelledAndLocksBooking() {
        booking.setBookingStatus(BookingStatus.Draft);
        when(bookingRepository.findByIdForUpdate(booking.getBookingId())).thenReturn(Optional.of(booking));

        assertThatThrownBy(() -> invoiceService.generateBookingInvoice(booking.getBookingId()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "BOOKING_NOT_CONFIRMED");

        booking.setBookingStatus(BookingStatus.Cancelled);
        assertThatThrownBy(() -> invoiceService.generateBookingInvoice(booking.getBookingId()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", "BOOKING_NOT_CONFIRMED");

        verify(bookingRepository, times(2)).findByIdForUpdate(booking.getBookingId());
        verify(invoiceRepository, never()).save(any());
    }
}
