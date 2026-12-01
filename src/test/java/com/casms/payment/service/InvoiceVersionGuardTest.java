package com.casms.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.casms.booking.entity.Booking;
import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.payment.entity.Invoice;
import com.casms.payment.repository.InvoiceRepository;
import com.casms.payment.repository.InvoiceLineRepository;
import com.casms.payment.repository.OnboardAccountRepository;
import com.casms.payment.repository.ChargeRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InvoiceVersionGuardTest {
    @Test void concurrentIssuerWithOldVersionCannotCreateAnotherDocument() {
        var bookings = mock(BookingRepository.class);
        var invoices = mock(InvoiceRepository.class);
        var id = UUID.randomUUID();
        when(bookings.findByIdForUpdate(id)).thenReturn(Optional.of(new Booking()));
        var latest = new Invoice(); latest.setVersionNo(2);
        when(invoices.findFirstByBooking_BookingIdOrderByVersionNoDesc(id)).thenReturn(Optional.of(latest));
        var service = new InvoiceService(invoices, mock(InvoiceLineRepository.class), bookings,
                mock(OnboardAccountRepository.class), mock(ChargeRepository.class));
        var failure = assertThrows(BusinessException.class, () -> service.generateBookingInvoice(id, 1));
        assertEquals("INVOICE_VERSION_CHANGED", failure.getCode());
        verify(invoices, never()).save(any());
        verify(bookings).findByIdForUpdate(id);
    }
}
