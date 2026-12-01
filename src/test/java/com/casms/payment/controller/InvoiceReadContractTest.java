package com.casms.payment.controller;

import static org.mockito.Mockito.*;
import com.casms.payment.service.InvoiceService;
import com.casms.payment.service.OnboardFinancialAccess;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.identity.enums.Permission;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InvoiceReadContractTest {
    @Test void financeOpeningBookingInvoicesNeverIssuesADocument() {
        var invoices = mock(InvoiceService.class);
        var access = mock(OnboardFinancialAccess.class);
        var actor = mock(CasmsPrincipal.class);
        var id = UUID.randomUUID();
        when(access.isFinance(actor, Permission.INVOICE_GENERATE, Permission.PAYMENT_PROCESS)).thenReturn(true);
        when(invoices.readExistingBookingInvoices(id)).thenReturn(List.of());
        new InvoiceController(invoices, access).getInvoicesForBooking(id, actor);
        verify(access).requireAuthenticated(actor);
        verify(invoices).readExistingBookingInvoices(id);
        verify(invoices, never()).getInvoicesForBooking(any());
        verify(invoices, never()).generateBookingInvoice(any());
    }
}
