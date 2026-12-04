package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.Role;
import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.security.principal.CasmsPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Shared internal security and eligibility guardrails for booking payment channels (BP-012 /
 * BP-013 / OQ-01). Reuses BookingPaymentBalanceHelper without altering the conservative
 * collectibleOutstanding ceiling prior to BP06-B / BP07-A.
 */
public final class BookingPaymentGuard {

    private BookingPaymentGuard() {}

    /**
     * Verifies that the authenticated principal is either the booking owner or authorized staff
     * permitted to process booking payments. Never trusts client-supplied identity.
     */
    public static void assertBookingPaymentActorAccess(Booking booking, CasmsPrincipal principal) {
        if (principal == null || !principal.isEnabled() || !principal.isAccountNonLocked()) {
            throw new AccessDeniedException("An active authenticated account is required");
        }
        if (booking == null) {
            throw new AccessDeniedException("Booking target is required");
        }
        if (isAuthorizedPaymentStaff(principal)) {
            return;
        }
        if (booking.getBookedByUser() != null
                && principal.getUserId() != null
                && principal.getUserId().equals(booking.getBookedByUser().getUserId())) {
            return;
        }
        throw new AccessDeniedException(
                "You do not have permission to perform payment operations for this booking");
    }

    public static boolean isAuthorizedPaymentStaff(CasmsPrincipal principal) {
        if (principal == null || !principal.isEnabled() || !principal.isAccountNonLocked()) {
            return false;
        }
        if (principal.hasRole(Role.PASSENGER)) {
            return false;
        }
        if (principal.hasRole(Role.ADMIN) || principal.hasRole(Role.FINANCE_OFFICER)) {
            return true;
        }
        return principal.getRolePermissionRepository() != null
                && principal.hasPermission(Permission.PAYMENT_PROCESS);
    }

    /**
     * Enforces canonical booking status and inclusive hold-expiry policy (OQ-01: now >= holdExpiresAt).
     */
    public static void assertBookingOpenForCollection(Booking booking, Instant now) {
        if (booking == null) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "BOOKING_REQUIRED",
                    "Đơn đặt chỗ không hợp lệ.");
        }
        if (booking.getBookingStatus() == BookingStatus.Cancelled) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "BOOKING_CANCELLED",
                    "Không thể thanh toán cho đơn đặt chỗ đã bị hủy.");
        }
        if (BookingPaymentBalanceHelper.isHoldExpired(booking, now)) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "BOOKING_HOLD_EXPIRED",
                    "Thời gian giữ chỗ của đơn đã hết hạn. Vui lòng tạo đơn mới.");
        }
    }

    public static BigDecimal assertBookingEligibleForCollection(
            Booking booking,
            String requestedCurrency,
            BigDecimal requestedAmount,
            List<Payment> existingPayments,
            Instant now) {
        return assertBookingEligibleForCollection(
                booking, requestedCurrency, requestedAmount, existingPayments, List.of(), now);
    }

    /**
     * Enforces booking status, inclusive hold expiry, positive amount, currency match, and
     * authoritative OQ-02 collectibleOutstanding ceiling.
     */
    public static BigDecimal assertBookingEligibleForCollection(
            Booking booking,
            String requestedCurrency,
            BigDecimal requestedAmount,
            List<Payment> existingPayments,
            List<Refund> existingRefunds,
            Instant now) {
        assertBookingOpenForCollection(booking, now);

        if (requestedAmount == null || requestedAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_AMOUNT",
                    "Số tiền thanh toán phải lớn hơn 0.");
        }
        if (booking.getCurrency() != null
                && !booking.getCurrency().isBlank()
                && !BookingPaymentBalanceHelper.matchesCurrency(
                        requestedCurrency, booking.getCurrency())) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "CURRENCY_MISMATCH",
                    "Loại tiền tệ thanh toán không khớp với tiền tệ của đơn đặt chỗ ("
                            + booking.getCurrency().trim()
                            + ").");
        }

        BookingPaymentBalanceHelper.FinancialSummary summary =
                BookingPaymentBalanceHelper.summarize(
                        booking, existingPayments, existingRefunds, now);
        BigDecimal collectible = summary.collectibleOutstanding();
        if (collectible.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "BOOKING_ALREADY_PAID",
                    "Đơn đặt chỗ này đã được thanh toán toàn bộ hoặc không còn số dư được phép thu.");
        }
        if (requestedAmount.compareTo(collectible) > 0) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AMOUNT_EXCEEDS_OUTSTANDING",
                    "Số tiền yêu cầu thanh toán vượt quá số dư được phép thu hiện tại.");
        }
        return collectible;
    }
}
