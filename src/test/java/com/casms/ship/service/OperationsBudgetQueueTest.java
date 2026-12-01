package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.controller.CruisePreparationReviewController;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.prepost.PreAuthorize;

@ExtendWith(MockitoExtension.class)
class OperationsBudgetQueueTest {
    @Mock JdbcTemplate jdbc;
    @InjectMocks CruisePreparationService service;

    @Test void refusesNonOperationsActorWithoutQueryingFinancialData() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.OPERATIONS_MANAGER)).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.operatingBudgetReviews(actor));
        verifyNoInteractions(jdbc);
    }

    @Test void refusesOperationsActorWithoutConfirmationPermission() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.OPERATIONS_MANAGER)).thenReturn(true);
        when(actor.hasAuthority("CRUISE_PREPARATION_CONFIRM")).thenReturn(false);
        assertThrows(BusinessException.class, () -> service.operatingBudgetReviews(actor));
        verifyNoInteractions(jdbc);
    }

    @Test void queueUsesIndependentSubmittedBudgetScopeAndMakerChecker() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.OPERATIONS_MANAGER)).thenReturn(true);
        when(actor.hasAuthority("CRUISE_PREPARATION_CONFIRM")).thenReturn(true);
        doReturn(List.of()).when(jdbc).query(anyString(), any(RowMapper.class));
        assertTrue(service.operatingBudgetReviews(actor).isEmpty());
        var sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class));
        assertTrue(sql.getValue().contains("r.revision>0 AND r.submitted_by IS NOT NULL"));
        assertTrue(sql.getValue().contains("false AS can_review"));
        assertFalse(sql.getValue().contains("CruisePlanReview"));
    }

    @Test void endpointKeepsExistingOperationsAndConfirmationAuthorization() {
        var auth = CruisePreparationReviewController.class.getAnnotation(PreAuthorize.class);
        assertEquals("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_PREPARATION_CONFIRM')", auth.value());
    }

    @Test void historyReusesBudgetObjectScopeAndNeverIncludesOtherPreparationSections() {
        var actor=mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.OPERATIONS_MANAGER)).thenReturn(true);
        when(actor.hasAuthority("CRUISE_PREPARATION_CONFIRM")).thenReturn(true);
        var scoped=spy(service);
        var id=UUID.randomUUID();
        doReturn(new CruisePreparationService.OperatingBudget(1L,"10000000",false,1L,"SUBMITTED",null))
                .when(scoped).operatingBudget(id,actor);
        doReturn(List.of()).when(jdbc).query(anyString(),any(RowMapper.class),eq(id),eq("OPERATING_BUDGET"));
        assertTrue(scoped.operatingBudgetHistory(id,actor).isEmpty());
        verify(scoped).operatingBudget(id,actor);
        var sql=ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(),any(RowMapper.class),eq(id),eq("OPERATING_BUDGET"));
        assertTrue(sql.getValue().contains("p.cruise_id=? AND p.section_code=?"));
    }

    @Test void historyRefusesUnauthorizedActorWithoutReadingHistory() {
        assertThrows(BusinessException.class,()->service.operatingBudgetHistory(UUID.randomUUID(),null));
        verifyNoInteractions(jdbc);
    }
}
