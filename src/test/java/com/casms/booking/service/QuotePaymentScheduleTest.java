package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;
import com.casms.booking.enums.PaymentPlan;
import com.casms.common.exception.BusinessException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class QuotePaymentScheduleTest {
    @InjectMocks BookingService service;
    private final Instant now = Instant.parse("2026-11-28T08:00:00Z");

    @Test void quoteRejectsDepositDeadlineBeforeInitialInstallmentAndOffersOnlyFull() {
        var failure = assertThrows(BusinessException.class, () -> service.validateQuotePaymentSchedule(
                PaymentPlan.DEPOSIT, now, now.plus(15, ChronoUnit.MINUTES), now.plus(13, ChronoUnit.DAYS), 7));
        assertEquals("PAYMENT_SCHEDULE_UNAVAILABLE", failure.getCode());
        assertEquals(List.of(PaymentPlan.FULL), failure.getDetails().get("eligiblePaymentPlans"));
    }

    @Test void quoteCannotOfferEvenFullWhenInitialDeadlineIsAfterDeparture() {
        var failure = assertThrows(BusinessException.class, () -> service.validateQuotePaymentSchedule(
                PaymentPlan.FULL, now, now, now.plus(20, ChronoUnit.MINUTES), 7));
        assertEquals(List.of(), failure.getDetails().get("eligiblePaymentPlans"));
    }

    @Test void bkDec01AllowsDepositAndFullWithinThirtyMinuteHoldWindow() {
        assertDoesNotThrow(() -> service.validateQuotePaymentSchedule(PaymentPlan.DEPOSIT, now,
                now.plus(1, ChronoUnit.DAYS), now.plus(13, ChronoUnit.DAYS), 7));
        assertDoesNotThrow(() -> service.validateQuotePaymentSchedule(PaymentPlan.FULL, now,
                now.plus(1, ChronoUnit.DAYS), now.plus(1, ChronoUnit.DAYS), 7));
    }

    @Test void bkDec02ExcludesAndRejectsStagesWhenDepositRateIncompatibleWith30Percent() {
        var failure = assertThrows(BusinessException.class, () -> service.validateQuotePaymentSchedule(
                PaymentPlan.STAGES, now, now.plus(45, ChronoUnit.DAYS), now.plus(60, ChronoUnit.DAYS),
                7, new java.math.BigDecimal("0.25")));
        assertEquals("PAYMENT_SCHEDULE_UNAVAILABLE", failure.getCode());
        assertEquals(List.of(PaymentPlan.FULL, PaymentPlan.DEPOSIT), failure.getDetails().get("eligiblePaymentPlans"));
    }

    @Test void bkDec02AllowsStagesWhenDepositRateMatches30PercentAndDeadlinesValid() {
        assertDoesNotThrow(() -> service.validateQuotePaymentSchedule(
                PaymentPlan.STAGES, now, now.plus(45, ChronoUnit.DAYS), now.plus(60, ChronoUnit.DAYS),
                7, new java.math.BigDecimal("0.30")));
    }
}
