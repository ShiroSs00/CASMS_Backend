package com.casms.payment.controller;

import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.payment.enums.RefundStatus;
import com.casms.payment.repository.RefundRepository;
import com.casms.payment.service.RefundReportingService;
import com.casms.security.principal.CasmsPrincipal;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RefundReportContractTest {
    private final RefundRepository refunds = mock(RefundRepository.class);
    private final AuditRepository audit = mock(AuditRepository.class);
    private final RefundReportingService service = new RefundReportingService(refunds, audit);
    private final Instant from = Instant.parse("2026-11-01T00:00:00Z");
    private final Instant until = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void keepsCurrenciesSeparateAndAuditsExport() {
        var actor = mock(CasmsPrincipal.class);
        UUID userId = UUID.randomUUID();
        when(actor.getUserId()).thenReturn(userId);
        when(actor.hasRole(Role.FINANCE_OFFICER)).thenReturn(true);
        when(actor.hasAuthority("PAYMENT_REFUND")).thenReturn(true);
        when(actor.hasAuthority("REPORT_GENERATE")).thenReturn(true);
        var rows = List.of(row("USD"), row("VND"));
        when(refunds.totalsByCurrencyAndStatus(from, until)).thenReturn(rows);
        assertEquals(List.of("USD", "VND"), service.summary(actor, from, until).stream()
                .map(RefundReportingService.Totals::currency).toList());
        var csv = service.csv(actor, from, until);
        assertTrue(csv.contains("USD,Approved,1,60,40"));
        assertTrue(csv.contains("VND,Approved,1,60,40"));
        verify(audit).saveAndFlush(argThat((AuditLog entry) ->
                userId.equals(entry.getActorUserId()) && "REFUND_REPORT_EXPORT".equals(entry.getAction())));
    }

    @Test
    void deniesOtherRolesBeforeQuerying() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.getUserId()).thenReturn(UUID.randomUUID());
        assertThrows(AccessDeniedException.class, () -> service.summary(actor, from, until));
        assertThrows(AccessDeniedException.class, () -> service.csv(actor, from, until));
        verifyNoInteractions(refunds, audit);
    }

    @Test
    void deniesExportWithoutReportGrantAndRejectsInvalidDateFilters() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.getUserId()).thenReturn(UUID.randomUUID());
        when(actor.hasRole(Role.FINANCE_OFFICER)).thenReturn(true);
        when(actor.hasAuthority("PAYMENT_REFUND")).thenReturn(true);
        assertThrows(AccessDeniedException.class, () -> service.csv(actor, from, until));
        assertEquals("REFUND_REPORT_INVALID_RANGE", assertThrows(BusinessException.class,
                () -> service.summary(actor, until, from)).getCode());
        assertEquals("REFUND_REPORT_INVALID_RANGE", assertThrows(BusinessException.class,
                () -> service.summary(actor, from, from.plus(java.time.Duration.ofDays(367)))).getCode());
        verifyNoInteractions(refunds, audit);
    }

    private static RefundRepository.ReportRow row(String currency) {
        var row = mock(RefundRepository.ReportRow.class);
        when(row.getCurrency()).thenReturn(currency);
        when(row.getStatus()).thenReturn(RefundStatus.Approved);
        when(row.getCount()).thenReturn(1L);
        when(row.getRequestedAmount()).thenReturn(new BigDecimal("60"));
        when(row.getApprovedAmount()).thenReturn(new BigDecimal("40"));
        return row;
    }
}
