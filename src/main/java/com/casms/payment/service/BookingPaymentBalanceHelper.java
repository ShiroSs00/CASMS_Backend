package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.InstallmentStatus;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Single source of truth for booking payment balance, verified net collections (minus completed
 * evidenced refunds), hold-expiry check, and waterfall installment allocation. Mirrors
 * BookingService.verifiedNetPaid and BookingService.tryAutoConfirm.
 */
public final class BookingPaymentBalanceHelper {

    private BookingPaymentBalanceHelper() {}

    public record FinancialSummary(
            BigDecimal agreedFare,
            BigDecimal verifiedGrossPaid,
            BigDecimal completedRefunds,
            BigDecimal verifiedNetPaid,
            BigDecimal outstandingBalance,
            BigDecimal collectibleOutstanding,
            boolean fullyPaid) {}

    public static boolean isSettledBookingPaymentStatus(PaymentStatus status) {
        return status == PaymentStatus.Confirmed
                || status == PaymentStatus.Captured
                || status == PaymentStatus.PartiallyRefunded
                || status == PaymentStatus.Refunded;
    }

    public static BigDecimal settledAmount(Payment p) {
        if (p == null) {
            return BigDecimal.ZERO;
        }
        if (p.getConfirmedAmount() != null && p.getConfirmedAmount().signum() > 0) {
            return p.getConfirmedAmount();
        }
        if (p.getStatus() != PaymentStatus.Confirmed
                && p.getCapturedAmount() != null
                && p.getCapturedAmount().signum() > 0) {
            return p.getCapturedAmount();
        }
        return BigDecimal.ZERO;
    }

    /**
     * Authoritative verified gross collections (Confirmed, Captured, PartiallyRefunded, or
     * Refunded Collect payments belonging strictly to this booking, excluding onboard accounts, in
     * the booking's currency, with valid confirmation timestamp and settlement evidence).
     * Preserves historical gross collected amount even after partial or full gateway refunds (BP-011).
     */
    public static BigDecimal verifiedGrossPaid(Booking booking, List<Payment> payments) {
        if (booking == null
                || booking.getBookingId() == null
                || booking.getCurrency() == null
                || booking.getCurrency().isBlank()) {
            return BigDecimal.ZERO;
        }
        UUID bookingId = booking.getBookingId();
        String bookingCurrency = booking.getCurrency().trim();
        return (payments == null ? List.<Payment>of() : payments)
                .stream()
                .filter(
                        p ->
                                p != null
                                        && isSettledBookingPaymentStatus(p.getStatus())
                                        && p.getOnboardAccount() == null
                                        && p.getConfirmedAt() != null
                                        && settledAmount(p).signum() > 0
                                        && p.getOperationType() == PaymentOperationType.Collect
                                        && belongsToBooking(p, bookingId)
                                        && hasSettlementEvidence(p)
                                        && matchesCurrency(p.getCurrency(), bookingCurrency))
                .map(BookingPaymentBalanceHelper::settledAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Raw settled Collect collections for this booking regardless of missing historical receipt
     * evidence. Used as a conservative floor for collection limits so malformed historical rows
     * can never silently inflate collectible balance (C03-T22).
     */
    public static BigDecimal rawConfirmedGrossPaid(Booking booking, List<Payment> payments) {
        if (booking == null
                || booking.getBookingId() == null
                || booking.getCurrency() == null
                || booking.getCurrency().isBlank()) {
            return BigDecimal.ZERO;
        }
        UUID bookingId = booking.getBookingId();
        String bookingCurrency = booking.getCurrency().trim();
        return (payments == null ? List.<Payment>of() : payments)
                .stream()
                .filter(
                        p ->
                                p != null
                                        && isSettledBookingPaymentStatus(p.getStatus())
                                        && p.getOnboardAccount() == null
                                        && settledAmount(p).signum() > 0
                                        && p.getOperationType() == PaymentOperationType.Collect
                                        && belongsToBooking(p, bookingId)
                                        && matchesCurrency(p.getCurrency(), bookingCurrency))
                .map(BookingPaymentBalanceHelper::settledAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Authoritative completed gateway refunds recorded directly on settled booking payments
     * (Payment.refundedAmount). Distinct from manual Refund entities so combining both never
     * double-counts (BP-011).
     */
    public static BigDecimal completedGatewayRefunds(Booking booking, List<Payment> payments) {
        if (booking == null
                || booking.getBookingId() == null
                || booking.getCurrency() == null
                || booking.getCurrency().isBlank()) {
            return BigDecimal.ZERO;
        }
        UUID bookingId = booking.getBookingId();
        String bookingCurrency = booking.getCurrency().trim();
        return (payments == null ? List.<Payment>of() : payments)
                .stream()
                .filter(
                        p ->
                                p != null
                                        && isSettledBookingPaymentStatus(p.getStatus())
                                        && p.getOnboardAccount() == null
                                        && p.getConfirmedAt() != null
                                        && p.getOperationType() == PaymentOperationType.Collect
                                        && p.getRefundedAmount() != null
                                        && p.getRefundedAmount().signum() > 0
                                        && belongsToBooking(p, bookingId)
                                        && hasSettlementEvidence(p)
                                        && matchesCurrency(p.getCurrency(), bookingCurrency))
                .map(p -> p.getRefundedAmount().min(settledAmount(p)).max(BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Authoritative completed evidenced refunds belonging strictly to this booking (via
     * originalPayment) in the booking's currency. Excludes Requested/Approved/Rejected/Failed.
     */
    public static BigDecimal completedEvidencedRefunds(Booking booking, List<Refund> refunds) {
        if (booking == null
                || booking.getBookingId() == null
                || booking.getCurrency() == null
                || booking.getCurrency().isBlank()) {
            return BigDecimal.ZERO;
        }
        UUID bookingId = booking.getBookingId();
        String bookingCurrency = booking.getCurrency().trim();
        return (refunds == null ? List.<Refund>of() : refunds)
                .stream()
                .filter(
                        r ->
                                r != null
                                        && r.getStatus() == RefundStatus.Completed
                                        && r.getCompletedAt() != null
                                        && r.getApprovedAmount() != null
                                        && r.getApprovedAmount().signum() > 0
                                        && r.getOriginalPayment() != null
                                        && belongsToBooking(r.getOriginalPayment(), bookingId)
                                        && matchesCurrency(r.getCurrency(), bookingCurrency)
                                        && r.getProcessorOrReceiptReference() != null
                                        && !r.getProcessorOrReceiptReference().isBlank())
                .map(Refund::getApprovedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public static BigDecimal verifiedNetPaid(
            Booking booking, List<Payment> payments, List<Refund> refunds) {
        BigDecimal gross = verifiedGrossPaid(booking, payments);
        BigDecimal completedRefunds =
                completedEvidencedRefunds(booking, refunds)
                        .add(completedGatewayRefunds(booking, payments));
        return gross.subtract(completedRefunds).max(BigDecimal.ZERO);
    }

    public static FinancialSummary summarize(
            Booking booking, List<Payment> payments, List<Refund> refunds, Instant now) {
        BigDecimal agreedFare =
                booking != null && booking.getAgreedFareAmount() != null
                        ? booking.getAgreedFareAmount().max(BigDecimal.ZERO)
                        : BigDecimal.ZERO;
        BigDecimal gross = verifiedGrossPaid(booking, payments);
        BigDecimal refunded =
                completedEvidencedRefunds(booking, refunds)
                        .add(completedGatewayRefunds(booking, payments));
        BigDecimal netPaid = gross.subtract(refunded).max(BigDecimal.ZERO);

        if (booking == null || booking.getBookingStatus() == BookingStatus.Cancelled) {
            return new FinancialSummary(
                    agreedFare, gross, refunded, netPaid, BigDecimal.ZERO, BigDecimal.ZERO, false);
        }

        BigDecimal outstanding = agreedFare.subtract(netPaid).max(BigDecimal.ZERO);
        // OQ-02 Option A (approved with safety conditions): active eligible bookings may re-collect
        // amounts after verified completed refunds while rawConfirmedGrossPaid continues to protect
        // against unverified historical rows inflating collection capacity (C03-T22).
        BigDecimal grossFloor = gross.max(rawConfirmedGrossPaid(booking, payments));
        BigDecimal netFloor = grossFloor.subtract(refunded).max(BigDecimal.ZERO);
        BigDecimal collectible =
                isHoldExpired(booking, now)
                        ? BigDecimal.ZERO
                        : agreedFare.subtract(netFloor).max(BigDecimal.ZERO);
        boolean fullyPaid = outstanding.signum() == 0;
        return new FinancialSummary(
                agreedFare, gross, refunded, netPaid, outstanding, collectible, fullyPaid);
    }

    public static BigDecimal outstandingBalance(Booking booking, BigDecimal netPaid) {
        if (booking == null || booking.getBookingStatus() == BookingStatus.Cancelled) {
            return BigDecimal.ZERO;
        }
        BigDecimal agreedFare =
                booking.getAgreedFareAmount() != null
                        ? booking.getAgreedFareAmount()
                        : BigDecimal.ZERO;
        BigDecimal paid = netPaid != null ? netPaid : BigDecimal.ZERO;
        return agreedFare.subtract(paid).max(BigDecimal.ZERO);
    }

    public static Map<UUID, BigDecimal> allocateWaterfall(
            BigDecimal netPaid, List<Installment> installments) {
        Map<UUID, BigDecimal> allocated = new HashMap<>();
        if (installments == null || installments.isEmpty()) {
            return allocated;
        }
        BigDecimal remaining = netPaid != null ? netPaid.max(BigDecimal.ZERO) : BigDecimal.ZERO;
        for (Installment inst : installments) {
            if (inst.getStatus() == InstallmentStatus.Cancelled) {
                allocated.put(inst.getInstallmentId(), BigDecimal.ZERO);
                continue;
            }
            BigDecimal required =
                    inst.getRequiredAmount() != null ? inst.getRequiredAmount() : BigDecimal.ZERO;
            BigDecimal alloc = remaining.min(required).max(BigDecimal.ZERO);
            allocated.put(inst.getInstallmentId(), alloc);
            remaining = remaining.subtract(alloc).max(BigDecimal.ZERO);
        }
        return allocated;
    }

    public static boolean isHoldExpired(Booking booking, Instant now) {
        if (booking == null) {
            return false;
        }
        return booking.getBookingStatus() == BookingStatus.Draft
                && booking.getHoldExpiresAt() != null
                && !booking.getHoldExpiresAt().isAfter(now);
    }

    public static boolean belongsToBooking(Payment payment, UUID bookingId) {
        if (payment == null || bookingId == null) {
            return false;
        }
        UUID directId = payment.getBooking() != null ? payment.getBooking().getBookingId() : null;
        UUID instBookingId =
                payment.getInstallment() != null && payment.getInstallment().getBooking() != null
                        ? payment.getInstallment().getBooking().getBookingId()
                        : null;
        if (directId != null && instBookingId != null) {
            return bookingId.equals(directId) && bookingId.equals(instBookingId);
        }
        if (directId != null) {
            return bookingId.equals(directId);
        }
        return instBookingId != null && bookingId.equals(instBookingId);
    }

    public static boolean hasSettlementEvidence(Payment payment) {
        if (payment == null) {
            return false;
        }
        PaymentMethod method = payment.getPaymentMethod();
        if (method == null) {
            return false;
        }
        return switch (method) {
            case Cash ->
                    payment.getInternalReceiptReference() != null
                            && !payment.getInternalReceiptReference().isBlank();
            case GatewaySandbox, Sepay, CreditCard, TokenizedCard ->
                    payment.getProcessorReference() != null
                            && !payment.getProcessorReference().isBlank();
        };
    }

    public static boolean matchesCurrency(String candidate, String bookingCurrency) {
        if (bookingCurrency == null || bookingCurrency.isBlank() || candidate == null || candidate.isBlank()) {
            return false;
        }
        return bookingCurrency.trim().equalsIgnoreCase(candidate.trim());
    }
}
