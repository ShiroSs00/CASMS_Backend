package com.casms.payment.service;

import com.casms.payment.entity.Payment;
import com.casms.payment.entity.Refund;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.RefundStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

final class RefundBalance {
    private RefundBalance() {}

    /**
     * Authoritative verified settled amount eligible for refund calculation (E02-02).
     * Never falls back to requestedAmount: requestedAmount is NOT proof that funds were received.
     */
    static BigDecimal eligible(Payment payment) {
        if (payment == null || payment.getStatus() == null) {
            return BigDecimal.ZERO;
        }
        if (payment.getStatus() == PaymentStatus.Captured) {
            return payment.getCapturedAmount() != null && payment.getCapturedAmount().signum() > 0
                    ? payment.getCapturedAmount()
                    : BigDecimal.ZERO;
        }
        if (payment.getStatus() == PaymentStatus.Confirmed) {
            return payment.getConfirmedAmount() != null && payment.getConfirmedAmount().signum() > 0
                    ? payment.getConfirmedAmount()
                    : BigDecimal.ZERO;
        }
        return BigDecimal.ZERO;
    }

    static BigDecimal gatewayRefunded(Payment payment) {
        return Objects.requireNonNullElse(payment.getRefundedAmount(), BigDecimal.ZERO);
    }

    static BigDecimal remaining(Payment payment, List<Refund> manualRefunds) {
        // Preserve reservations for failed payouts until reconciliation can establish
        // whether they settled. Unmatched gateway and manual records are both counted.
        BigDecimal manualTotal = manualRefunds.stream()
                .filter(refund -> refund.getStatus() != RefundStatus.Rejected)
                .map(refund -> Objects.requireNonNullElse(refund.getApprovedAmount(), refund.getRequestedAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return eligible(payment).subtract(gatewayRefunded(payment)).subtract(manualTotal).max(BigDecimal.ZERO);
    }
}
