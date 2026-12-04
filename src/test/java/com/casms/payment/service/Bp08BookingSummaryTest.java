package com.casms.payment.service;

import com.casms.booking.dto.response.BookingSummaryResponse;
import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.*;
import com.casms.booking.service.BookingService;
import com.casms.payment.repository.*;
import com.casms.ship.entity.Cruise;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Bp08BookingSummaryTest {
    @Test void listSummaryExposesHoldAndAuthoritativeCollectionFactsForCustomerCta() {
        var service = mock(BookingService.class, CALLS_REAL_METHODS);
        var payments = mock(PaymentRepository.class); var refunds = mock(RefundRepository.class);
        var passengers = mock(BookingPassengerRepository.class); var contracts = mock(BookingContractRepository.class);
        ReflectionTestUtils.setField(service,"paymentRepository",payments);
        ReflectionTestUtils.setField(service,"refundRepository",refunds);
        ReflectionTestUtils.setField(service,"bookingPassengerRepository",passengers);
        ReflectionTestUtils.setField(service,"bookingContractRepository",contracts);
        Booking booking = new Booking(); booking.setBookingId(UUID.randomUUID());
        booking.setCruise(new Cruise()); booking.setBookingStatus(BookingStatus.Draft);
        booking.setAgreedFareAmount(new BigDecimal("1000")); booking.setCurrency("VND");
        booking.setHoldExpiresAt(Instant.now().plusSeconds(3600));
        when(payments.findForBookingReadOnly(any())).thenReturn(List.of());
        when(refunds.findForBooking(any())).thenReturn(List.of());
        when(passengers.findByBookingBookingId(any())).thenReturn(List.of());
        when(contracts.findByBookingBookingId(any())).thenReturn(Optional.empty());
        BookingSummaryResponse summary = ReflectionTestUtils.invokeMethod(service,"mapToSummaryResponse",booking);
        assertNotNull(summary); assertEquals(booking.getHoldExpiresAt(),summary.getHoldExpiresAt());
        assertEquals(0,new BigDecimal("1000").compareTo(summary.getCollectibleOutstanding()));
        assertFalse(summary.getFullyPaid());
        booking.setBookingStatus(BookingStatus.Cancelled);
        summary = ReflectionTestUtils.invokeMethod(service,"mapToSummaryResponse",booking);
        assertEquals(0,summary.getCollectibleOutstanding().signum()); assertFalse(summary.getFullyPaid());
    }
}
